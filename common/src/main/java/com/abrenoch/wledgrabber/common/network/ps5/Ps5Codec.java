package com.abrenoch.wledgrabber.common.network.ps5;

import java.util.Arrays;

/**
 * Pure-Java hex and RFC 4648 Base64 utilities compatible with both minSdk 21
 * (avoiding {@code java.util.Base64} API 26 lint violations) and host JVM unit tests
 * (avoiding unmocked {@code android.util.Base64}).
 */
public final class Ps5Codec {
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final char[] B64 =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
    private static final int[] B64_INV = new int[128];

    static {
        Arrays.fill(B64_INV, -1);
        for (int i = 0; i < B64.length; i++) {
            B64_INV[B64[i]] = i;
        }
    }

    private Ps5Codec() {
    }

    public static boolean isHex(String value) {
        if (value == null || value.isEmpty() || (value.length() & 1) != 0) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            if (Character.digit(value.charAt(i), 16) < 0) {
                return false;
            }
        }
        return true;
    }

    public static byte[] decodeHex(String hex) {
        if (hex == null || (hex.length() & 1) != 0) {
            return null;
        }
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                return null;
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    public static String encodeHex(byte[] data, int length) {
        char[] out = new char[length * 2];
        for (int i = 0; i < length; i++) {
            int v = data[i] & 0xff;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0f];
        }
        return new String(out);
    }

    public static String encodeHex(byte[] data) {
        return encodeHex(data, data.length);
    }

    public static String encodeBase64(byte[] data) {
        return encodeBase64(data, 0, data.length);
    }

    public static String encodeBase64(byte[] data, int offset, int length) {
        if (length == 0) {
            return "";
        }
        int outLen = ((length + 2) / 3) * 4;
        char[] out = new char[outLen];
        int i = 0;
        int o = 0;
        while (i + 3 <= length) {
            int n = ((data[offset + i] & 0xff) << 16)
                    | ((data[offset + i + 1] & 0xff) << 8)
                    | (data[offset + i + 2] & 0xff);
            out[o++] = B64[(n >>> 18) & 0x3f];
            out[o++] = B64[(n >>> 12) & 0x3f];
            out[o++] = B64[(n >>> 6) & 0x3f];
            out[o++] = B64[n & 0x3f];
            i += 3;
        }
        int rem = length - i;
        if (rem == 1) {
            int n = (data[offset + i] & 0xff) << 16;
            out[o++] = B64[(n >>> 18) & 0x3f];
            out[o++] = B64[(n >>> 12) & 0x3f];
            out[o++] = '=';
            out[o] = '=';
        } else if (rem == 2) {
            int n = ((data[offset + i] & 0xff) << 16) | ((data[offset + i + 1] & 0xff) << 8);
            out[o++] = B64[(n >>> 18) & 0x3f];
            out[o++] = B64[(n >>> 12) & 0x3f];
            out[o++] = B64[(n >>> 6) & 0x3f];
            out[o] = '=';
        }
        return new String(out);
    }

    public static byte[] decodeBase64(String input) {
        if (input == null) {
            return null;
        }
        String s = input.trim();
        if (s.isEmpty()) {
            return new byte[0];
        }
        if ((s.length() & 3) != 0) {
            return null;
        }
        int pad = 0;
        if (s.endsWith("==")) {
            pad = 2;
        } else if (s.endsWith("=")) {
            pad = 1;
        }
        int outLen = (s.length() / 4) * 3 - pad;
        byte[] out = new byte[outLen];
        int o = 0;
        for (int i = 0; i < s.length(); i += 4) {
            int c0 = sextet(s.charAt(i));
            int c1 = sextet(s.charAt(i + 1));
            boolean pad2 = (i + 2 == s.length() - 2 && pad == 2);
            boolean pad3 = (i + 3 == s.length() - 1 && pad >= 1);
            int c2 = pad2 ? 0 : sextet(s.charAt(i + 2));
            int c3 = pad3 ? 0 : sextet(s.charAt(i + 3));
            if (c0 < 0 || c1 < 0 || c2 < 0 || c3 < 0) {
                return null;
            }
            int n = (c0 << 18) | (c1 << 12) | (c2 << 6) | c3;
            out[o++] = (byte) (n >>> 16);
            if (o < outLen) {
                out[o++] = (byte) (n >>> 8);
            }
            if (o < outLen) {
                out[o++] = (byte) n;
            }
        }
        return out;
    }

    private static int sextet(char c) {
        return c < B64_INV.length ? B64_INV[c] : -1;
    }
}
