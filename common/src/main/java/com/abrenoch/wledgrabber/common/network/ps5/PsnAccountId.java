package com.abrenoch.wledgrabber.common.network.ps5;

import java.math.BigInteger;
import java.util.Arrays;

/**
 * Validated 8-byte PlayStation Network Account ID required for PS5 Remote Play pairing.
 * Accepts Base64 (8 decoded bytes), 16-char hex, or unsigned 64-bit decimal (encoded
 * little-endian per Sony Remote Play registration format).
 */
public final class PsnAccountId {
    public static final int BYTE_LENGTH = 8;
    private static final BigInteger MAX_UINT64 =
            BigInteger.ONE.shiftLeft(64).subtract(BigInteger.ONE);

    private final byte[] bytes;

    public PsnAccountId(byte[] bytes) {
        if (bytes == null || bytes.length != BYTE_LENGTH) {
            throw new IllegalArgumentException("accountId must be 8 bytes");
        }
        this.bytes = Arrays.copyOf(bytes, BYTE_LENGTH);
    }

    public static PsnAccountId parse(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.startsWith("0x") || trimmed.startsWith("0X")) {
            String hex = trimmed.substring(2);
            if (hex.length() == 16 && Ps5Codec.isHex(hex)) {
                return new PsnAccountId(Ps5Codec.decodeHex(hex));
            }
            return null;
        }
        if (isCanonicalDecimal(trimmed)) {
            try {
                BigInteger value = new BigInteger(trimmed, 10);
                if (value.signum() >= 0 && value.compareTo(MAX_UINT64) <= 0) {
                    byte[] le = new byte[BYTE_LENGTH];
                    for (int i = 0; i < BYTE_LENGTH; i++) {
                        le[i] = value.shiftRight(i * 8).byteValue();
                    }
                    return new PsnAccountId(le);
                }
            } catch (NumberFormatException ignored) {
                // Fall through to hex/base64 checks.
            }
        }
        if (trimmed.length() == 16 && Ps5Codec.isHex(trimmed)) {
            byte[] decoded = Ps5Codec.decodeHex(trimmed);
            if (decoded != null && decoded.length == BYTE_LENGTH) {
                return new PsnAccountId(decoded);
            }
        }
        byte[] decoded = Ps5Codec.decodeBase64(trimmed);
        if (decoded != null && decoded.length == BYTE_LENGTH) {
            return new PsnAccountId(decoded);
        }
        return null;
    }

    public byte[] bytes() {
        return Arrays.copyOf(bytes, BYTE_LENGTH);
    }

    public String toBase64() {
        return Ps5Codec.encodeBase64(bytes);
    }

    private static boolean isCanonicalDecimal(String value) {
        if (value.length() > 1 && value.charAt(0) == '0') {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }
}
