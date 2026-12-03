package com.abrenoch.wledgrabber.common.network.ps5;

import java.util.Arrays;

/**
 * Immutable PS5 Remote Play registration credentials persisted after a one-time PIN pairing.
 */
public final class Ps5PairingRecord {
    public static final int KEY_SIZE = 16;

    private final String hostId;
    private final String hostName;
    private final String host;
    private final String serverMacHex;
    private final byte[] registKey;
    private final byte[] morning;

    public Ps5PairingRecord(String hostId, String hostName, String host, String serverMacHex,
                            byte[] registKey, byte[] morning) {
        if (registKey == null || registKey.length != KEY_SIZE) {
            throw new IllegalArgumentException("registKey must be 16 bytes");
        }
        if (morning == null || morning.length != KEY_SIZE) {
            throw new IllegalArgumentException("morning must be 16 bytes");
        }
        this.hostId = hostId == null ? "" : hostId.trim();
        this.hostName = hostName == null ? "" : hostName.trim();
        this.host = host == null ? "" : host.trim();
        this.serverMacHex = serverMacHex == null ? "" : serverMacHex.trim();
        this.registKey = Arrays.copyOf(registKey, KEY_SIZE);
        this.morning = Arrays.copyOf(morning, KEY_SIZE);
    }

    public String hostId() {
        return hostId;
    }

    public String hostName() {
        return hostName;
    }

    public String host() {
        return host;
    }

    public String serverMacHex() {
        return serverMacHex;
    }

    /** Same console and credentials at a different LAN address. */
    public Ps5PairingRecord withHost(String newHost) {
        return new Ps5PairingRecord(hostId, hostName, newHost, serverMacHex, registKey, morning);
    }

    public byte[] registKey() {
        return Arrays.copyOf(registKey, KEY_SIZE);
    }

    public byte[] morning() {
        return Arrays.copyOf(morning, KEY_SIZE);
    }

    /**
     * Formats the non-zero prefix of {@code registKey} as lowercase hex for the
     * {@code RP-Registkey} HTTP header in {@code /sie/ps5/rp/sess/init}.
     */
    public String registKeyNonZeroHex() {
        int len = registKey.length;
        for (int i = 0; i < registKey.length; i++) {
            if (registKey[i] == 0) {
                len = i;
                break;
            }
        }
        return Ps5Codec.encodeHex(registKey, len);
    }

    String registKeyFullHex() {
        return Ps5Codec.encodeHex(registKey, KEY_SIZE);
    }

    String morningFullHex() {
        return Ps5Codec.encodeHex(morning, KEY_SIZE);
    }
}
