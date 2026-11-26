package com.abrenoch.wledgrabber.common.network.ps5;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Minimal zero-dependency Protobuf wire codec for Sony's {@code tkproto.TakionMessage}
 * control messages used during PS5 Remote Play streaming.
 */
public final class TakionProto {
    public static final int TYPE_BIG = 0;
    public static final int TYPE_BANG = 1;
    public static final int TYPE_HEARTBEAT = 3;
    public static final int TYPE_CORRUPTFRAME = 5;
    public static final int TYPE_DISCONNECT = 8;
    public static final int TYPE_SENKUSHA = 12;
    public static final int TYPE_STREAMINFO = 13;
    public static final int TYPE_STREAMINFOACK = 14;
    public static final int TYPE_CONTROLLERCONNECTION = 21;
    public static final int TYPE_IDRREQUEST = 25;
    public static final int TYPE_TAKIONPROTOCOLREQUEST = 31;
    public static final int TYPE_TAKIONPROTOCOLREQUESTACK = 32;

    public static final class VideoResolution {
        public final int width;
        public final int height;
        public final byte[] videoHeader;

        public VideoResolution(int width, int height, byte[] videoHeader) {
            this.width = width;
            this.height = height;
            this.videoHeader = videoHeader == null
                    ? new byte[0]
                    : Arrays.copyOf(videoHeader, videoHeader.length);
        }
    }

    public static final class DecodedMessage {
        public final int type;
        public final int serverVersion;
        public final boolean encryptedKeyAccepted;
        public final boolean versionAccepted;
        public final String sessionKey;
        public final byte[] ecdhPubKey;
        public final byte[] ecdhSig;
        public final List<VideoResolution> resolutions;
        public final String disconnectReason;

        DecodedMessage(int type, int serverVersion, boolean encryptedKeyAccepted,
                       boolean versionAccepted, String sessionKey, byte[] ecdhPubKey,
                       byte[] ecdhSig, List<VideoResolution> resolutions,
                       String disconnectReason) {
            this.type = type;
            this.serverVersion = serverVersion;
            this.encryptedKeyAccepted = encryptedKeyAccepted;
            this.versionAccepted = versionAccepted;
            this.sessionKey = sessionKey;
            this.ecdhPubKey = ecdhPubKey;
            this.ecdhSig = ecdhSig;
            this.resolutions = Collections.unmodifiableList(resolutions);
            this.disconnectReason = disconnectReason;
        }
    }

    private TakionProto() {
    }

    public static byte[] encodeBig(int clientVersion, String sessionKey, String launchSpecB64,
                                   byte[] ecdhPubKey, byte[] ecdhSig) {
        ByteArrayOutputStream big = new ByteArrayOutputStream();
        writeVarintField(big, 1, clientVersion);
        writeStringField(big, 2, sessionKey);
        writeStringField(big, 3, launchSpecB64);
        writeBytesField(big, 4, new byte[]{0, 0, 0, 0});
        if (ecdhPubKey != null) {
            writeBytesField(big, 5, ecdhPubKey);
        }
        if (ecdhSig != null) {
            writeBytesField(big, 6, ecdhSig);
        }

        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        writeVarintField(msg, 1, TYPE_BIG);
        writeBytesField(msg, 2, big.toByteArray());
        return msg.toByteArray();
    }

    public static byte[] encodeStreamInfoAck() {
        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        writeVarintField(msg, 1, TYPE_STREAMINFOACK);
        return msg.toByteArray();
    }

    public static byte[] encodeControllerConnection(boolean dualSense) {
        ByteArrayOutputStream sub = new ByteArrayOutputStream();
        writeVarintField(sub, 2, 1); // connected = true
        writeVarintField(sub, 3, dualSense ? 6 : 2); // DUALSENSE=6, DUALSHOCK4=2
        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        writeVarintField(msg, 1, TYPE_CONTROLLERCONNECTION);
        writeBytesField(msg, 22, sub.toByteArray());
        return msg.toByteArray();
    }

    /** Encodes microphone input StreamInfo (16ch/1bit layout saved by chiaki_audio_header_save). */
    public static byte[] encodeMicrophoneStreamInfo() {
        byte[] audioHeader = new byte[14];
        audioHeader[0] = 1; // bits field per chiaki_audio_header_set(16, 1, 48000, 480)
        audioHeader[1] = 16; // channels
        writeBe32(48000, audioHeader, 2);
        writeBe32(480, audioHeader, 6);
        writeBe32(1, audioHeader, 10);

        ByteArrayOutputStream sub = new ByteArrayOutputStream();
        writeBytesField(sub, 2, audioHeader);
        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        writeVarintField(msg, 1, TYPE_STREAMINFO);
        writeBytesField(msg, 15, sub.toByteArray());
        return msg.toByteArray();
    }

    public static byte[] encodeHeartbeat() {
        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        writeVarintField(msg, 1, TYPE_HEARTBEAT);
        return msg.toByteArray();
    }

    public static byte[] encodeIdrRequest() {
        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        writeVarintField(msg, 1, TYPE_IDRREQUEST);
        return msg.toByteArray();
    }

    public static byte[] encodeCorruptFrame(int startFrame, int endFrame) {
        ByteArrayOutputStream sub = new ByteArrayOutputStream();
        writeVarintField(sub, 1, startFrame & 0xffff);
        writeVarintField(sub, 2, endFrame & 0xffff);
        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        writeVarintField(msg, 1, TYPE_CORRUPTFRAME);
        writeBytesField(msg, 6, sub.toByteArray());
        return msg.toByteArray();
    }

    public static byte[] encodeDisconnect(String reason) {
        ByteArrayOutputStream sub = new ByteArrayOutputStream();
        writeStringField(sub, 1, reason == null ? "Client Disconnecting" : reason);
        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        writeVarintField(msg, 1, TYPE_DISCONNECT);
        writeBytesField(msg, 10, sub.toByteArray());
        return msg.toByteArray();
    }

    public static byte[] encodeSenkushaVersionRequest() {
        ByteArrayOutputStream sub = new ByteArrayOutputStream();
        writeVarintField(sub, 1, 9);
        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        writeVarintField(msg, 1, TYPE_TAKIONPROTOCOLREQUEST);
        writeBytesField(msg, 31, sub.toByteArray());
        return msg.toByteArray();
    }

    public static byte[] encodeSenkushaBig() {
        ByteArrayOutputStream big = new ByteArrayOutputStream();
        writeVarintField(big, 1, 9);
        writeStringField(big, 2, "");
        writeStringField(big, 3, "");
        writeBytesField(big, 4, new byte[0]);
        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        writeVarintField(msg, 1, TYPE_BIG);
        writeBytesField(msg, 2, big.toByteArray());
        return msg.toByteArray();
    }

    static byte[] encodeBangForTest(int serverVersion, boolean keyAccepted, boolean verAccepted,
                                    String sessionKey, byte[] pubKey, byte[] sig) {
        ByteArrayOutputStream bang = new ByteArrayOutputStream();
        writeVarintField(bang, 1, serverVersion);
        writeVarintField(bang, 2, 1);
        writeVarintField(bang, 3, keyAccepted ? 1 : 0);
        writeVarintField(bang, 4, verAccepted ? 1 : 0);
        writeStringField(bang, 5, sessionKey);
        if (pubKey != null) {
            writeBytesField(bang, 8, pubKey);
        }
        if (sig != null) {
            writeBytesField(bang, 9, sig);
        }
        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        writeVarintField(msg, 1, TYPE_BANG);
        writeBytesField(msg, 3, bang.toByteArray());
        return msg.toByteArray();
    }

    static byte[] encodeStreamInfoForTest(int width, int height, byte[] videoHeader) {
        ByteArrayOutputStream res = new ByteArrayOutputStream();
        writeVarintField(res, 1, width);
        writeVarintField(res, 2, height);
        writeBytesField(res, 3, videoHeader);

        ByteArrayOutputStream si = new ByteArrayOutputStream();
        writeBytesField(si, 1, res.toByteArray());
        writeBytesField(si, 2, new byte[14]);

        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        writeVarintField(msg, 1, TYPE_STREAMINFO);
        writeBytesField(msg, 15, si.toByteArray());
        return msg.toByteArray();
    }

    public static DecodedMessage decode(byte[] buf, int offset, int length) {
        Reader r = new Reader(buf, offset, offset + length);
        int type = -1;
        int serverVersion = 0;
        boolean keyAccepted = false;
        boolean verAccepted = false;
        String sessionKey = "";
        byte[] pubKey = null;
        byte[] sig = null;
        List<VideoResolution> resolutions = new ArrayList<>();
        String disconnectReason = "";

        while (r.hasRemaining()) {
            long tag = r.readVarint();
            if (tag < 0) {
                return null;
            }
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (field == 1 && wire == 0) {
                type = (int) r.readVarint();
            } else if (field == 3 && wire == 2) { // BangPayload
                byte[] sub = r.readBytes();
                if (sub == null) {
                    return null;
                }
                Reader br = new Reader(sub, 0, sub.length);
                while (br.hasRemaining()) {
                    long bTag = br.readVarint();
                    if (bTag < 0) {
                        return null;
                    }
                    int bf = (int) (bTag >>> 3);
                    int bw = (int) (bTag & 7);
                    if (bf == 1 && bw == 0) {
                        serverVersion = (int) br.readVarint();
                    } else if (bf == 3 && bw == 0) {
                        keyAccepted = br.readVarint() != 0;
                    } else if (bf == 4 && bw == 0) {
                        verAccepted = br.readVarint() != 0;
                    } else if (bf == 5 && bw == 2) {
                        byte[] s = br.readBytes();
                        sessionKey = s == null ? "" : new String(s, StandardCharsets.UTF_8);
                    } else if (bf == 8 && bw == 2) {
                        pubKey = br.readBytes();
                    } else if (bf == 9 && bw == 2) {
                        sig = br.readBytes();
                    } else if (!br.skip(bw)) {
                        return null;
                    }
                }
            } else if (field == 15 && wire == 2) { // StreamInfoPayload
                byte[] sub = r.readBytes();
                if (sub == null) {
                    return null;
                }
                Reader sr = new Reader(sub, 0, sub.length);
                while (sr.hasRemaining()) {
                    long sTag = sr.readVarint();
                    if (sTag < 0) {
                        return null;
                    }
                    int sf = (int) (sTag >>> 3);
                    int sw = (int) (sTag & 7);
                    if (sf == 1 && sw == 2) {
                        byte[] resBytes = sr.readBytes();
                        VideoResolution parsed = decodeResolution(resBytes);
                        if (parsed != null) {
                            resolutions.add(parsed);
                        }
                    } else if (!sr.skip(sw)) {
                        return null;
                    }
                }
            } else if (field == 10 && wire == 2) { // DisconnectPayload
                byte[] sub = r.readBytes();
                if (sub == null) {
                    return null;
                }
                Reader dr = new Reader(sub, 0, sub.length);
                while (dr.hasRemaining()) {
                    long dTag = dr.readVarint();
                    if (dTag < 0) {
                        return null;
                    }
                    int df = (int) (dTag >>> 3);
                    int dw = (int) (dTag & 7);
                    if (df == 1 && dw == 2) {
                        byte[] s = dr.readBytes();
                        disconnectReason = s == null ? "" : new String(s, StandardCharsets.UTF_8);
                    } else if (!dr.skip(dw)) {
                        return null;
                    }
                }
            } else if (!r.skip(wire)) {
                return null;
            }
        }
        if (type < 0) {
            return null;
        }
        return new DecodedMessage(type, serverVersion, keyAccepted, verAccepted,
                sessionKey, pubKey, sig, resolutions, disconnectReason);
    }

    private static VideoResolution decodeResolution(byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        Reader r = new Reader(bytes, 0, bytes.length);
        int width = 0;
        int height = 0;
        byte[] header = new byte[0];
        while (r.hasRemaining()) {
            long tag = r.readVarint();
            if (tag < 0) {
                return null;
            }
            int f = (int) (tag >>> 3);
            int w = (int) (tag & 7);
            if (f == 1 && w == 0) {
                width = (int) r.readVarint();
            } else if (f == 2 && w == 0) {
                height = (int) r.readVarint();
            } else if (f == 3 && w == 2) {
                header = r.readBytes();
            } else if (!r.skip(w)) {
                return null;
            }
        }
        return new VideoResolution(width, height, header);
    }

    private static void writeVarintField(ByteArrayOutputStream out, int field, long value) {
        writeRawVarint(out, ((long) field << 3));
        writeRawVarint(out, value);
    }

    private static void writeStringField(ByteArrayOutputStream out, int field, String value) {
        writeBytesField(out, field, (value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
    }

    private static void writeBytesField(ByteArrayOutputStream out, int field, byte[] bytes) {
        writeRawVarint(out, ((long) field << 3) | 2L);
        writeRawVarint(out, bytes.length);
        out.write(bytes, 0, bytes.length);
    }

    private static void writeRawVarint(ByteArrayOutputStream out, long value) {
        long v = value;
        while ((v & ~0x7fL) != 0) {
            out.write((int) ((v & 0x7fL) | 0x80L));
            v >>>= 7;
        }
        out.write((int) v);
    }

    private static void writeBe32(int v, byte[] b, int off) {
        b[off] = (byte) (v >>> 24);
        b[off + 1] = (byte) (v >>> 16);
        b[off + 2] = (byte) (v >>> 8);
        b[off + 3] = (byte) v;
    }

    private static final class Reader {
        private final byte[] buf;
        private int pos;
        private final int limit;

        Reader(byte[] buf, int pos, int limit) {
            this.buf = buf;
            this.pos = pos;
            this.limit = limit;
        }

        boolean hasRemaining() {
            return pos < limit;
        }

        long readVarint() {
            long result = 0;
            int shift = 0;
            while (pos < limit && shift < 64) {
                int b = buf[pos++] & 0xff;
                result |= (long) (b & 0x7f) << shift;
                if ((b & 0x80) == 0) {
                    return result;
                }
                shift += 7;
            }
            return -1;
        }

        byte[] readBytes() {
            long len = readVarint();
            if (len < 0 || pos + len > limit || len > Integer.MAX_VALUE) {
                return null;
            }
            int l = (int) len;
            byte[] out = Arrays.copyOfRange(buf, pos, pos + l);
            pos += l;
            return out;
        }

        boolean skip(int wire) {
            switch (wire) {
                case 0:
                    return readVarint() >= 0;
                case 1:
                    if (pos + 8 > limit) {
                        return false;
                    }
                    pos += 8;
                    return true;
                case 2:
                    long len = readVarint();
                    if (len < 0 || pos + len > limit) {
                        return false;
                    }
                    pos += (int) len;
                    return true;
                case 5:
                    if (pos + 4 > limit) {
                        return false;
                    }
                    pos += 4;
                    return true;
                default:
                    return false;
            }
        }
    }
}
