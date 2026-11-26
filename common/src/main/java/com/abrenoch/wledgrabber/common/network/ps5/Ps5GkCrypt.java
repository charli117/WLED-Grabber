package com.abrenoch.wledgrabber.common.network.ps5;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Takion stream cipher &amp; 4-byte AES-128-GMAC authenticator (16-byte little-endian
 * counter IV + periodic GMAC key refresh every 45,000 key_pos bytes).
 *
 * <p>Optimized for low-latency ARMv7 TV CPUs: batched single-call AES-ECB CTR keystream
 * generation and cached-subkey 4-bit Shoup GHASH tables with zero per-packet allocations.</p>
 */
public final class Ps5GkCrypt {
    public static final int BLOCK_SIZE = 16;
    public static final int GMAC_SIZE = 4;
    private static final long GMAC_KEY_REFRESH_KEY_POS = 45_000L;
    private static final long GMAC_KEY_REFRESH_IV_OFFSET = 44_910L;

    /** 4-bit GF(2^128) reduction table for x^128 + x^7 + x^2 + x + 1 (MSB-first). */
    private static final long[] GHASH_REDUCE_4 = new long[16];

    static {
        for (int rem = 0; rem < 16; rem++) {
            long hi = 0L;
            long lo = rem;
            for (int bit = 0; bit < 4; bit++) {
                long lsb = lo & 1L;
                lo = (lo >>> 1) | (hi << 63);
                hi = hi >>> 1;
                if (lsb != 0) {
                    hi ^= 0xe100000000000000L;
                }
            }
            GHASH_REDUCE_4[rem] = hi;
        }
    }

    /** Cached AES-ECB cipher + 16-entry 4-bit Shoup GHASH table for one GMAC key epoch. */
    private static final class GmacKeyContext {
        final long keyIndex;
        final Cipher aesEcb;
        final long[] tblHi = new long[16];
        final long[] tblLo = new long[16];

        GmacKeyContext(long keyIndex, byte[] gmacKey) throws GeneralSecurityException {
            this.keyIndex = keyIndex;
            this.aesEcb = Cipher.getInstance("AES/ECB/NoPadding");
            this.aesEcb.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(gmacKey, "AES"));
            byte[] h = this.aesEcb.doFinal(new byte[BLOCK_SIZE]);
            tblHi[8] = readBe64(h, 0);
            tblLo[8] = readBe64(h, 8);
            for (int i = 4; i >= 1; i >>>= 1) {
                long pHi = tblHi[i << 1];
                long pLo = tblLo[i << 1];
                long lsb = pLo & 1L;
                tblLo[i] = (pLo >>> 1) | (pHi << 63);
                tblHi[i] = (pHi >>> 1) ^ (lsb != 0 ? 0xe100000000000000L : 0L);
            }
            for (int i = 2; i <= 8; i <<= 1) {
                for (int j = 1; j < i; j++) {
                    tblHi[i + j] = tblHi[i] ^ tblHi[j];
                    tblLo[i + j] = tblLo[i] ^ tblLo[j];
                }
            }
        }
    }

    /** Tracks 32-bit wire key_pos values across 2^32 wraparounds (RFC 1982). */
    public static final class KeyState {
        private long prev;

        public synchronized long requestPos(int low32, boolean commit) {
            int prevLow = (int) prev;
            long high = prev >>> 32;
            if (seqNum32Gt(low32, prevLow) && Integer.compareUnsigned(low32, prevLow) < 0) {
                high++;
            } else if (seqNum32Lt(low32, prevLow)
                    && Integer.compareUnsigned(low32, prevLow) > 0
                    && high > 0) {
                high--;
            }
            long res = (high << 32) | (low32 & 0xffffffffL);
            if (commit) {
                prev = res;
            }
            return res;
        }

        public synchronized void commit(long pos) {
            this.prev = pos;
        }

        private static boolean seqNum32Gt(int a, int b) {
            return a != b && (a - b) > 0;
        }

        private static boolean seqNum32Lt(int a, int b) {
            return a != b && (a - b) < 0;
        }
    }

    private final byte[] keyBase;
    private final byte[] iv;
    private final byte[] gmacBaseKey;
    private final Cipher keystreamEcb;
    private final GmacKeyContext gmacBaseCtx;
    private GmacKeyContext currentGmacCtx;
    private GmacKeyContext previousGmacCtx;

    // Reusable per-instance scratch buffers (guarded by synchronized methods)
    private byte[] ctrIn = new byte[2048];
    private byte[] ctrOut = new byte[2048];
    private final byte[] pktIvScratch = new byte[BLOCK_SIZE];
    private final byte[] j0Scratch = new byte[BLOCK_SIZE];
    private final byte[] encJ0Scratch = new byte[BLOCK_SIZE];
    private final byte[] tailScratch = new byte[BLOCK_SIZE];
    private final byte[] tagScratch = new byte[GMAC_SIZE];
    private final long[] ghashAcc = new long[2];

    public Ps5GkCrypt(int index, byte[] handshakeKey16, byte[] ecdhSecret32) {
        if (handshakeKey16 == null || handshakeKey16.length != BLOCK_SIZE
                || ecdhSecret32 == null || ecdhSecret32.length != 32) {
            throw new IllegalArgumentException("invalid GKCrypt key sizes");
        }
        byte[] data = new byte[3 + BLOCK_SIZE + 2];
        data[0] = 1;
        data[1] = (byte) index;
        data[2] = 0;
        System.arraycopy(handshakeKey16, 0, data, 3, BLOCK_SIZE);
        data[19] = 1;
        data[20] = 0;

        try {
            Mac hmac = Mac.getInstance("HmacSHA256");
            hmac.init(new SecretKeySpec(ecdhSecret32, "HmacSHA256"));
            byte[] digest = hmac.doFinal(data);
            this.keyBase = Arrays.copyOfRange(digest, 0, BLOCK_SIZE);
            this.iv = Arrays.copyOfRange(digest, BLOCK_SIZE, BLOCK_SIZE * 2);
            this.gmacBaseKey = deriveGmacKey(0, keyBase, iv);
            this.gmacBaseCtx = new GmacKeyContext(0, gmacBaseKey);
            this.currentGmacCtx = this.gmacBaseCtx;
            this.previousGmacCtx = this.gmacBaseCtx;
            this.keystreamEcb = Cipher.getInstance("AES/ECB/NoPadding");
            this.keystreamEcb.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBase, "AES"));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("GKCrypt init failed", e);
        }
    }

    public byte[] keyBase() {
        return Arrays.copyOf(keyBase, BLOCK_SIZE);
    }

    public byte[] iv() {
        return Arrays.copyOf(iv, BLOCK_SIZE);
    }

    public byte[] gmacBaseKey() {
        return Arrays.copyOf(gmacBaseKey, BLOCK_SIZE);
    }

    /** Encrypts or decrypts {@code buf[offset .. offset+length]} in place at {@code keyPos}. */
    public synchronized void cryptInPlace(long keyPos, byte[] buf, int offset, int length) {
        if (length <= 0) {
            return;
        }
        int padPre = (int) Long.remainderUnsigned(keyPos, BLOCK_SIZE);
        long alignedPos = keyPos - padPre;
        long blockCounter = Long.divideUnsigned(alignedPos, BLOCK_SIZE);
        int totalBlocks = (padPre + length + BLOCK_SIZE - 1) / BLOCK_SIZE;
        int totalBytes = totalBlocks * BLOCK_SIZE;

        if (ctrIn.length < totalBytes) {
            ctrIn = new byte[totalBytes];
            ctrOut = new byte[totalBytes];
        }
        for (int b = 0; b < totalBlocks; b++) {
            counterAdd(ctrIn, b * BLOCK_SIZE, iv, blockCounter + b);
        }
        try {
            keystreamEcb.doFinal(ctrIn, 0, totalBytes, ctrOut, 0);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("GKCrypt keystream failed", e);
        }
        for (int i = 0; i < length; i++) {
            buf[offset + i] ^= ctrOut[padPre + i];
        }
    }

    /** Computes the 4-byte AES-128-GMAC tag using a 16-byte counter-derived IV. */
    public synchronized byte[] gmac(long keyPos, byte[] aad, int offset, int length) {
        computeGmacIntoScratch(keyPos, aad, offset, length);
        return Arrays.copyOf(tagScratch, GMAC_SIZE);
    }

    /** Zero-allocation constant-time 4-byte GMAC verification for hot UDP packet paths. */
    public synchronized boolean verifyGmac(long keyPos, byte[] aad, int offset, int length,
                                           byte m0, byte m1, byte m2, byte m3) {
        computeGmacIntoScratch(keyPos, aad, offset, length);
        int diff = (tagScratch[0] ^ m0)
                | (tagScratch[1] ^ m1)
                | (tagScratch[2] ^ m2)
                | (tagScratch[3] ^ m3);
        return (diff & 0xff) == 0;
    }

    private void computeGmacIntoScratch(long keyPos, byte[] aad, int offset, int length) {
        counterAdd(pktIvScratch, 0, iv, Long.divideUnsigned(keyPos, BLOCK_SIZE));

        long keyIndex = Long.divideUnsigned(keyPos > 0 ? keyPos - 1 : 0, GMAC_KEY_REFRESH_KEY_POS);
        GmacKeyContext ctx = resolveGmacContext(keyIndex);

        try {
            // NIST SP 800-38D §7.1: for 128-bit IV (len != 96), J0 = GHASH_H(IV || 0^64 || [128]_64)
            ghashAcc[0] = 0L;
            ghashAcc[1] = 0L;
            ghashUpdateBlock(ghashAcc, readBe64(pktIvScratch, 0), readBe64(pktIvScratch, 8), ctx);
            ghashUpdateBlock(ghashAcc, 0L, 128L, ctx);

            writeBe64(ghashAcc[0], j0Scratch, 0);
            writeBe64(ghashAcc[1], j0Scratch, 8);
            ctx.aesEcb.doFinal(j0Scratch, 0, BLOCK_SIZE, encJ0Scratch, 0);

            // S = GHASH_H(AAD || pad || [len(AAD)*8]_64 || [0]_64)
            ghashAcc[0] = 0L;
            ghashAcc[1] = 0L;
            int pos = 0;
            while (pos + BLOCK_SIZE <= length) {
                ghashUpdateBlock(ghashAcc,
                        readBe64(aad, offset + pos),
                        readBe64(aad, offset + pos + 8),
                        ctx);
                pos += BLOCK_SIZE;
            }
            if (pos < length) {
                Arrays.fill(tailScratch, (byte) 0);
                System.arraycopy(aad, offset + pos, tailScratch, 0, length - pos);
                ghashUpdateBlock(ghashAcc, readBe64(tailScratch, 0), readBe64(tailScratch, 8), ctx);
            }
            ghashUpdateBlock(ghashAcc, ((long) length) * 8L, 0L, ctx);

            long sHi = ghashAcc[0];
            tagScratch[0] = (byte) (encJ0Scratch[0] ^ (byte) (sHi >>> 56));
            tagScratch[1] = (byte) (encJ0Scratch[1] ^ (byte) (sHi >>> 48));
            tagScratch[2] = (byte) (encJ0Scratch[2] ^ (byte) (sHi >>> 40));
            tagScratch[3] = (byte) (encJ0Scratch[3] ^ (byte) (sHi >>> 32));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("GMAC calculation failed", e);
        }
    }

    private GmacKeyContext resolveGmacContext(long keyIndex) {
        if (keyIndex == currentGmacCtx.keyIndex) {
            return currentGmacCtx;
        }
        if (keyIndex == 0) {
            return gmacBaseCtx;
        }
        if (previousGmacCtx != null && keyIndex == previousGmacCtx.keyIndex) {
            return previousGmacCtx;
        }
        try {
            byte[] derived = deriveGmacKey(keyIndex, gmacBaseKey, iv);
            GmacKeyContext next = new GmacKeyContext(keyIndex, derived);
            if (keyIndex > currentGmacCtx.keyIndex) {
                previousGmacCtx = currentGmacCtx;
                currentGmacCtx = next;
            }
            return next;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("GMAC key refresh failed", e);
        }
    }

    static void counterAdd(byte[] out, byte[] base, long v) {
        counterAdd(out, 0, base, v);
    }

    private static void counterAdd(byte[] out, int outOff, byte[] base, long v) {
        int i = 0;
        long carry = v;
        do {
            long sum = (base[i] & 0xffL) + (carry & 0xffL);
            out[outOff + i] = (byte) (sum & 0xffL);
            carry = (carry >>> 8) + (sum >>> 8);
            i++;
        } while (i < BLOCK_SIZE && carry != 0);
        if (i < BLOCK_SIZE) {
            System.arraycopy(base, i, out, outOff + i, BLOCK_SIZE - i);
        }
    }

    private static byte[] deriveGmacKey(long index, byte[] base16, byte[] iv16) {
        byte[] data = new byte[32];
        System.arraycopy(base16, 0, data, 0, BLOCK_SIZE);
        counterAdd(data, BLOCK_SIZE, iv16, index * GMAC_KEY_REFRESH_IV_OFFSET);
        try {
            byte[] md = MessageDigest.getInstance("SHA-256").digest(data);
            byte[] out = new byte[BLOCK_SIZE];
            for (int i = 0; i < BLOCK_SIZE; i++) {
                out[i] = (byte) (md[i] ^ md[BLOCK_SIZE + i]);
            }
            return out;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** 4-bit Shoup GF(2^128) multiply-accumulate (32 lookups per block, zero branches). */
    private static void ghashUpdateBlock(long[] acc, long bHi, long bLo, GmacKeyContext ctx) {
        long xHi = acc[0] ^ bHi;
        long xLo = acc[1] ^ bLo;
        long[] tHi = ctx.tblHi;
        long[] tLo = ctx.tblLo;
        long zHi = 0L;
        long zLo = 0L;

        for (int shift = 0; shift < 64; shift += 4) {
            int rem = (int) (zLo & 0xfL);
            zLo = (zLo >>> 4) | (zHi << 60);
            zHi = (zHi >>> 4) ^ GHASH_REDUCE_4[rem];
            int nib = (int) ((xLo >>> shift) & 0xfL);
            zHi ^= tHi[nib];
            zLo ^= tLo[nib];
        }
        for (int shift = 0; shift < 64; shift += 4) {
            int rem = (int) (zLo & 0xfL);
            zLo = (zLo >>> 4) | (zHi << 60);
            zHi = (zHi >>> 4) ^ GHASH_REDUCE_4[rem];
            int nib = (int) ((xHi >>> shift) & 0xfL);
            zHi ^= tHi[nib];
            zLo ^= tLo[nib];
        }
        acc[0] = zHi;
        acc[1] = zLo;
    }

    private static long readBe64(byte[] b, int off) {
        return ((b[off] & 0xffL) << 56)
                | ((b[off + 1] & 0xffL) << 48)
                | ((b[off + 2] & 0xffL) << 40)
                | ((b[off + 3] & 0xffL) << 32)
                | ((b[off + 4] & 0xffL) << 24)
                | ((b[off + 5] & 0xffL) << 16)
                | ((b[off + 6] & 0xffL) << 8)
                | (b[off + 7] & 0xffL);
    }

    private static void writeBe64(long v, byte[] b, int off) {
        b[off] = (byte) (v >>> 56);
        b[off + 1] = (byte) (v >>> 48);
        b[off + 2] = (byte) (v >>> 40);
        b[off + 3] = (byte) (v >>> 32);
        b[off + 4] = (byte) (v >>> 24);
        b[off + 5] = (byte) (v >>> 16);
        b[off + 6] = (byte) (v >>> 8);
        b[off + 7] = (byte) v;
    }
}
