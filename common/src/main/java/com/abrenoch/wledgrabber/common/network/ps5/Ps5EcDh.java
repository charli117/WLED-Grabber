package com.abrenoch.wledgrabber.common.network.ps5;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Pure-Java secp256k1 ECDH + HMAC-SHA256 key agreement for PS5 Takion BIG/BANG
 * handshake, avoiding Android KeyStore / Conscrypt curve availability differences.
 */
public final class Ps5EcDh {
    public static final int PRIVATE_KEY_SIZE = 32;
    public static final int PUBLIC_KEY_UNCOMPRESSED_SIZE = 65;
    public static final int SECRET_SIZE = 32;
    public static final int SIG_SIZE = 32;

    private static final BigInteger P = new BigInteger(
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2F", 16);
    private static final BigInteger N = new BigInteger(
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141", 16);
    private static final BigInteger B = BigInteger.valueOf(7);
    private static final BigInteger GX = new BigInteger(
            "79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798", 16);
    private static final BigInteger GY = new BigInteger(
            "483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8", 16);
    private static final BigInteger TWO = BigInteger.valueOf(2);
    private static final BigInteger THREE = BigInteger.valueOf(3);

    private final BigInteger privateScalar;
    private final byte[] publicKeyUncompressed;

    private Ps5EcDh(BigInteger privateScalar, BigInteger pubX, BigInteger pubY) {
        this.privateScalar = privateScalar;
        byte[] pub = new byte[PUBLIC_KEY_UNCOMPRESSED_SIZE];
        pub[0] = 0x04;
        writeFixed32(pubX, pub, 1);
        writeFixed32(pubY, pub, 33);
        this.publicKeyUncompressed = pub;
    }

    public static Ps5EcDh generate() {
        SecureRandom rng = new SecureRandom();
        byte[] raw = new byte[PRIVATE_KEY_SIZE];
        while (true) {
            rng.nextBytes(raw);
            BigInteger d = new BigInteger(1, raw);
            if (d.signum() > 0 && d.compareTo(N) < 0) {
                BigInteger[] q = scalarMultiply(d, GX, GY);
                return new Ps5EcDh(d, q[0], q[1]);
            }
        }
    }

    public static Ps5EcDh fromPrivateKey(byte[] privateKey32) {
        if (privateKey32 == null || privateKey32.length != PRIVATE_KEY_SIZE) {
            throw new IllegalArgumentException("privateKey must be 32 bytes");
        }
        BigInteger d = new BigInteger(1, privateKey32);
        if (d.signum() <= 0 || d.compareTo(N) >= 0) {
            throw new IllegalArgumentException("privateKey scalar out of secp256k1 range");
        }
        BigInteger[] q = scalarMultiply(d, GX, GY);
        return new Ps5EcDh(d, q[0], q[1]);
    }

    public byte[] publicKeyUncompressed() {
        return Arrays.copyOf(publicKeyUncompressed, PUBLIC_KEY_UNCOMPRESSED_SIZE);
    }

    public byte[] signPublicKey(byte[] handshakeKey16) {
        return hmacSha256(handshakeKey16, publicKeyUncompressed);
    }

    /**
     * Verifies {@code remoteSig} against {@code remotePubKey} using {@code handshakeKey16}
     * and returns the 32-byte ECDH shared X coordinate, or {@code null} on failure.
     */
    public byte[] deriveSecret(byte[] remotePubKey, byte[] handshakeKey16, byte[] remoteSig) {
        if (remotePubKey == null || handshakeKey16 == null || remoteSig == null
                || remoteSig.length != SIG_SIZE) {
            return null;
        }
        byte[] expectedSig = hmacSha256(handshakeKey16, remotePubKey);
        if (!MessageDigest.isEqual(expectedSig, remoteSig)) {
            return null;
        }
        BigInteger[] remotePoint = decodePoint(remotePubKey);
        if (remotePoint == null) {
            return null;
        }
        BigInteger[] shared = scalarMultiply(privateScalar, remotePoint[0], remotePoint[1]);
        if (shared == null) {
            return null;
        }
        byte[] out = new byte[SECRET_SIZE];
        writeFixed32(shared[0], out, 0);
        return out;
    }

    private static BigInteger[] decodePoint(byte[] encoded) {
        BigInteger x;
        BigInteger y;
        if (encoded.length == 65 && encoded[0] == 0x04) {
            x = new BigInteger(1, Arrays.copyOfRange(encoded, 1, 33));
            y = new BigInteger(1, Arrays.copyOfRange(encoded, 33, 65));
        } else if (encoded.length == 33 && (encoded[0] == 0x02 || encoded[0] == 0x03)) {
            x = new BigInteger(1, Arrays.copyOfRange(encoded, 1, 33));
            if (x.compareTo(P) >= 0) {
                return null;
            }
            BigInteger rhs = x.modPow(THREE, P).add(B).mod(P);
            // p % 4 == 3 for secp256k1
            y = rhs.modPow(P.add(BigInteger.ONE).shiftRight(2), P);
            if (!y.multiply(y).mod(P).equals(rhs)) {
                return null;
            }
            boolean odd = y.testBit(0);
            boolean wantOdd = (encoded[0] == 0x03);
            if (odd != wantOdd) {
                y = P.subtract(y);
            }
        } else {
            return null;
        }
        if (x.signum() < 0 || x.compareTo(P) >= 0 || y.signum() < 0 || y.compareTo(P) >= 0) {
            return null;
        }
        BigInteger lhs = y.multiply(y).mod(P);
        BigInteger rhs = x.modPow(THREE, P).add(B).mod(P);
        if (!lhs.equals(rhs)) {
            return null;
        }
        return new BigInteger[]{x, y};
    }

    /** Jacobian coordinates scalar multiplication on y^2 = x^3 + 7 (a = 0). */
    private static BigInteger[] scalarMultiply(BigInteger k, BigInteger px, BigInteger py) {
        BigInteger rx = BigInteger.ZERO;
        BigInteger ry = BigInteger.ONE;
        BigInteger rz = BigInteger.ZERO;

        int bits = k.bitLength();
        for (int i = bits - 1; i >= 0; i--) {
            if (rz.signum() != 0) {
                BigInteger[] doubled = jacobianDouble(rx, ry, rz);
                rx = doubled[0];
                ry = doubled[1];
                rz = doubled[2];
            }
            if (k.testBit(i)) {
                BigInteger[] added = jacobianAddAffine(rx, ry, rz, px, py);
                rx = added[0];
                ry = added[1];
                rz = added[2];
            }
        }
        if (rz.signum() == 0) {
            return null;
        }
        BigInteger zInv = rz.modInverse(P);
        BigInteger zInv2 = zInv.multiply(zInv).mod(P);
        BigInteger zInv3 = zInv2.multiply(zInv).mod(P);
        return new BigInteger[]{
                rx.multiply(zInv2).mod(P),
                ry.multiply(zInv3).mod(P)
        };
    }

    private static BigInteger[] jacobianDouble(BigInteger x1, BigInteger y1, BigInteger z1) {
        if (y1.signum() == 0 || z1.signum() == 0) {
            return new BigInteger[]{BigInteger.ZERO, BigInteger.ONE, BigInteger.ZERO};
        }
        BigInteger y1Sq = y1.multiply(y1).mod(P);
        BigInteger s = x1.multiply(y1Sq).shiftLeft(2).mod(P);
        BigInteger m = THREE.multiply(x1.multiply(x1).mod(P)).mod(P);
        BigInteger x3 = m.multiply(m).subtract(s.shiftLeft(1)).mod(P);
        BigInteger y1Fourth = y1Sq.multiply(y1Sq).mod(P);
        BigInteger y3 = m.multiply(s.subtract(x3)).subtract(y1Fourth.shiftLeft(3)).mod(P);
        BigInteger z3 = TWO.multiply(y1).multiply(z1).mod(P);
        return new BigInteger[]{x3, y3, z3};
    }

    private static BigInteger[] jacobianAddAffine(BigInteger x1, BigInteger y1, BigInteger z1,
                                                  BigInteger x2, BigInteger y2) {
        if (z1.signum() == 0) {
            return new BigInteger[]{x2, y2, BigInteger.ONE};
        }
        BigInteger z1Sq = z1.multiply(z1).mod(P);
        BigInteger u2 = x2.multiply(z1Sq).mod(P);
        BigInteger s2 = y2.multiply(z1Sq).multiply(z1).mod(P);
        if (x1.equals(u2)) {
            if (y1.equals(s2)) {
                return jacobianDouble(x1, y1, z1);
            }
            return new BigInteger[]{BigInteger.ZERO, BigInteger.ONE, BigInteger.ZERO};
        }
        BigInteger h = u2.subtract(x1).mod(P);
        BigInteger r = s2.subtract(y1).mod(P);
        BigInteger h2 = h.multiply(h).mod(P);
        BigInteger h3 = h2.multiply(h).mod(P);
        BigInteger x1h2 = x1.multiply(h2).mod(P);
        BigInteger x3 = r.multiply(r).subtract(h3).subtract(x1h2.shiftLeft(1)).mod(P);
        BigInteger y3 = r.multiply(x1h2.subtract(x3)).subtract(y1.multiply(h3)).mod(P);
        BigInteger z3 = z1.multiply(h).mod(P);
        return new BigInteger[]{x3, y3, z3};
    }

    private static void writeFixed32(BigInteger value, byte[] dest, int offset) {
        byte[] raw = value.toByteArray();
        Arrays.fill(dest, offset, offset + 32, (byte) 0);
        int srcPos = Math.max(0, raw.length - 32);
        int copyLen = Math.min(32, raw.length - srcPos);
        System.arraycopy(raw, srcPos, dest, offset + (32 - copyLen), copyLen);
    }

    private static byte[] hmacSha256(byte[] key, byte[] message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(message);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }
}
