package com.abrenoch.wledgrabber.common.network.ps5;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Verifies, decrypts, reassembles, and FEC-recovers Takion v12 H.264 video packets
 * into complete access units for {@code MediaCodec}.
 */
public final class Ps5VideoFrameAssembler {
    private static final int PACKET_TYPE_VIDEO = 2;
    private static final int VIDEO_MAC_OFFSET = 0x0a;
    private static final int VIDEO_KEY_POS_OFFSET = 0x0e;
    private static final int UNIT_SLOTS_MAX = 512;

    public interface Listener {
        void onVideoConfig(int width, int height, byte[] codecHeader);

        void onAccessUnit(int frameIndex, byte[] data, int length);

        void onNeedIdr();
    }

    private final Ps5GkCrypt remoteCrypt;
    private final Ps5GkCrypt.KeyState keyState = new Ps5GkCrypt.KeyState();
    private final Listener listener;

    private List<TakionProto.VideoResolution> profiles = Collections.emptyList();
    private int activeProfile = -1;

    private int currentFrameIndex = -1;
    private int flushedFrameIndex = -1;
    private int unitsSourceExpected;
    private int unitsFecExpected;
    private int unitsSourceReceived;
    private int unitsFecReceived;
    private int unitSize;
    private int unitStride;
    private int[] unitSizes = new int[0];
    private byte[] frameBuf = new byte[0];
    private boolean frameFlushed = true;

    private int packetsReceivedWindow;
    private int packetsExpectedWindow;

    public Ps5VideoFrameAssembler(Ps5GkCrypt remoteCrypt, Listener listener) {
        if (remoteCrypt == null || listener == null) {
            throw new IllegalArgumentException("remoteCrypt and listener are required");
        }
        this.remoteCrypt = remoteCrypt;
        this.listener = listener;
    }

    public synchronized void setProfiles(List<TakionProto.VideoResolution> resolutions) {
        this.profiles = resolutions == null
                ? Collections.emptyList()
                : new ArrayList<>(resolutions);
        this.activeProfile = -1;
    }

    public synchronized int consumeReceivedCount() {
        int r = packetsReceivedWindow;
        packetsReceivedWindow = 0;
        return r;
    }

    public synchronized int consumeLostCount() {
        int lost = Math.max(0, packetsExpectedWindow - packetsReceivedWindow);
        packetsExpectedWindow = 0;
        return lost;
    }

    /** Processes one raw UDP Takion datagram of base type VIDEO (0x02). */
    public synchronized boolean onVideoDatagram(byte[] datagram, int length) {
        if (datagram == null || length < 0x16) {
            return false;
        }
        int baseType = datagram[0] & 0x0f;
        if (baseType != PACKET_TYPE_VIDEO) {
            return false;
        }
        boolean usesNaluInfo = ((datagram[0] >>> 4) & 1) != 0;
        int headerSize = usesNaluInfo ? 0x18 : 0x15;
        if (length <= headerSize) {
            return false;
        }

        // Verify 4-byte GMAC at offset 0x0a in-place (zero per-packet heap allocation)
        int keyPosLow = readBe32(datagram, VIDEO_KEY_POS_OFFSET);
        long keyPos = keyState.requestPos(keyPosLow, false);
        byte m0 = datagram[VIDEO_MAC_OFFSET];
        byte m1 = datagram[VIDEO_MAC_OFFSET + 1];
        byte m2 = datagram[VIDEO_MAC_OFFSET + 2];
        byte m3 = datagram[VIDEO_MAC_OFFSET + 3];
        datagram[VIDEO_MAC_OFFSET] = 0;
        datagram[VIDEO_MAC_OFFSET + 1] = 0;
        datagram[VIDEO_MAC_OFFSET + 2] = 0;
        datagram[VIDEO_MAC_OFFSET + 3] = 0;
        if (!remoteCrypt.verifyGmac(keyPos, datagram, 0, length, m0, m1, m2, m3)) {
            datagram[VIDEO_MAC_OFFSET] = m0;
            datagram[VIDEO_MAC_OFFSET + 1] = m1;
            datagram[VIDEO_MAC_OFFSET + 2] = m2;
            datagram[VIDEO_MAC_OFFSET + 3] = m3;
            return false;
        }
        keyState.commit(keyPos);

        int frameIndex = readU16(datagram, 3);
        int dword2 = readBe32(datagram, 5);
        int unitIndex = (dword2 >>> 21) & 0x7ff;
        int unitsTotal = ((dword2 >>> 10) & 0x7ff) + 1;
        int unitsFec = dword2 & 0x3ff;
        int adaptiveStreamIndex = (datagram[0x14] & 0xff) >>> 5;

        int payloadLen = length - headerSize;
        remoteCrypt.cryptInPlace(keyPos + Ps5GkCrypt.BLOCK_SIZE, datagram, headerSize, payloadLen);

        if (currentFrameIndex >= 0 && seqNum16Lt(frameIndex, currentFrameIndex)) {
            return true; // Stale packet from an already superseded frame
        }

        if (activeProfile != adaptiveStreamIndex && adaptiveStreamIndex < profiles.size()) {
            activeProfile = adaptiveStreamIndex;
            TakionProto.VideoResolution prof = profiles.get(activeProfile);
            listener.onVideoConfig(prof.width, prof.height, prof.videoHeader);
        }

        if (currentFrameIndex < 0 || seqNum16Gt(frameIndex, currentFrameIndex)) {
            if (currentFrameIndex >= 0 && !frameFlushed) {
                flushCurrentFrame();
            }
            if (!allocateFrame(frameIndex, unitIndex, unitsTotal, unitsFec, datagram, headerSize, payloadLen)) {
                return false;
            }
        }

        putUnit(unitIndex, unitsTotal, datagram, headerSize, payloadLen);
        if (!frameFlushed && (canFlush() || unitIndex == unitsTotal - 1)) {
            flushCurrentFrame();
        }
        return true;
    }

    private boolean allocateFrame(int frameIndex, int unitIndex, int unitsTotal, int unitsFec,
                                  byte[] work, int dataOff, int dataLen) {
        if (unitsTotal < unitsFec || dataLen <= 0) {
            return false;
        }
        int srcExpected = unitsTotal - unitsFec;
        int fecExpected = Math.max(1, unitsFec);
        if (srcExpected <= 0 || srcExpected + fecExpected > UNIT_SLOTS_MAX) {
            return false;
        }
        int computedUnitSize = dataLen;
        if (unitIndex < srcExpected) {
            if (dataLen < 2) {
                return false;
            }
            computedUnitSize += readU16(work, dataOff);
        }
        int stride = ((computedUnitSize + 15) / 16) * 16;

        currentFrameIndex = frameIndex;
        frameFlushed = false;
        unitsSourceExpected = srcExpected;
        unitsFecExpected = fecExpected;
        unitsSourceReceived = 0;
        unitsFecReceived = 0;
        unitSize = computedUnitSize;
        unitStride = stride;

        int slots = srcExpected + fecExpected;
        if (unitSizes.length < slots) {
            unitSizes = new int[slots];
        } else {
            Arrays.fill(unitSizes, 0, slots, 0);
        }
        int neededBytes = slots * stride;
        if (frameBuf.length < neededBytes) {
            frameBuf = new byte[neededBytes];
        } else {
            Arrays.fill(frameBuf, 0, neededBytes, (byte) 0);
        }
        return true;
    }

    private void putUnit(int unitIndex, int unitsTotal, byte[] work, int dataOff, int dataLen) {
        int slots = unitsSourceExpected + unitsFecExpected;
        if (unitIndex < 0 || unitIndex >= unitsTotal || unitIndex >= slots
                || dataLen <= 0 || dataLen > unitSize || unitSizes[unitIndex] != 0) {
            return;
        }
        unitSizes[unitIndex] = dataLen;
        if (!frameFlushed) {
            System.arraycopy(work, dataOff, frameBuf, unitIndex * unitStride, dataLen);
        }
        if (unitIndex < unitsSourceExpected) {
            unitsSourceReceived++;
        } else {
            unitsFecReceived++;
        }
        packetsReceivedWindow++;
    }

    private boolean canFlush() {
        return unitsSourceReceived + unitsFecReceived >= unitsSourceExpected;
    }

    private void flushCurrentFrame() {
        if (frameFlushed || unitsSourceExpected <= 0) {
            return;
        }
        frameFlushed = true;
        packetsExpectedWindow += unitsSourceExpected + unitsFecExpected;

        if (unitsSourceReceived < unitsSourceExpected) {
            int totalSlots = unitsSourceExpected + unitsFecExpected;
            int erasuresCount = totalSlots - (unitsSourceReceived + unitsFecReceived);
            int[] erasures = new int[erasuresCount];
            int idx = 0;
            for (int i = 0; i < totalSlots; i++) {
                if (unitSizes[i] == 0 && idx < erasuresCount) {
                    erasures[idx++] = i;
                }
            }
            if (!Ps5FecDecoder.decode(frameBuf, unitSize, unitStride,
                    unitsSourceExpected, unitsFecExpected, erasures)) {
                flushedFrameIndex = currentFrameIndex;
                listener.onNeedIdr();
                return;
            }
            for (int i = 0; i < unitsSourceExpected; i++) {
                int pad = readU16(frameBuf, i * unitStride);
                if (pad < unitSize) {
                    unitSizes[i] = unitSize - pad;
                }
            }
        }

        int outLen = 0;
        for (int i = 0; i < unitsSourceExpected; i++) {
            int sz = unitSizes[i];
            if (sz < 2) {
                flushedFrameIndex = currentFrameIndex;
                listener.onNeedIdr();
                return;
            }
            int part = sz - 2;
            System.arraycopy(frameBuf, i * unitStride + 2, frameBuf, outLen, part);
            outLen += part;
        }
        flushedFrameIndex = currentFrameIndex;
        if (outLen > 0) {
            listener.onAccessUnit(currentFrameIndex, frameBuf, outLen);
        }
    }

    static byte[] buildSignedVideoPacketForTest(Ps5GkCrypt crypt, int packetIndex, int frameIndex,
                                                int unitIndex, int unitsTotal, int unitsFec,
                                                int streamIndex, int keyPos, byte[] unitPlain) {
        byte[] pkt = new byte[0x15 + unitPlain.length];
        pkt[0] = PACKET_TYPE_VIDEO;
        writeBe16(packetIndex, pkt, 1);
        writeBe16(frameIndex, pkt, 3);
        int dword2 = (unitsFec & 0x3ff)
                | (((unitsTotal - 1) & 0x7ff) << 10)
                | ((unitIndex & 0x7ff) << 21);
        writeBe32(dword2, pkt, 5);
        pkt[9] = 0x04; // AVC
        writeBe32(keyPos, pkt, VIDEO_KEY_POS_OFFSET);
        pkt[0x14] = (byte) ((streamIndex & 0x07) << 5);
        System.arraycopy(unitPlain, 0, pkt, 0x15, unitPlain.length);
        crypt.cryptInPlace(keyPos + Ps5GkCrypt.BLOCK_SIZE, pkt, 0x15, unitPlain.length);
        byte[] mac = crypt.gmac(keyPos, pkt, 0, pkt.length);
        System.arraycopy(mac, 0, pkt, VIDEO_MAC_OFFSET, 4);
        return pkt;
    }

    private static boolean seqNum16Gt(int a, int b) {
        int diff = (a - b) & 0xffff;
        return diff != 0 && diff < 0x8000;
    }

    private static boolean seqNum16Lt(int a, int b) {
        int diff = (a - b) & 0xffff;
        return diff > 0x8000;
    }

    private static int readU16(byte[] b, int off) {
        return ((b[off] & 0xff) << 8) | (b[off + 1] & 0xff);
    }

    private static int readBe32(byte[] b, int off) {
        return ((b[off] & 0xff) << 24)
                | ((b[off + 1] & 0xff) << 16)
                | ((b[off + 2] & 0xff) << 8)
                | (b[off + 3] & 0xff);
    }

    private static void writeBe16(int v, byte[] b, int off) {
        b[off] = (byte) (v >>> 8);
        b[off + 1] = (byte) v;
    }

    private static void writeBe32(int v, byte[] b, int off) {
        b[off] = (byte) (v >>> 24);
        b[off + 1] = (byte) (v >>> 16);
        b[off + 2] = (byte) (v >>> 8);
        b[off + 3] = (byte) v;
    }
}
