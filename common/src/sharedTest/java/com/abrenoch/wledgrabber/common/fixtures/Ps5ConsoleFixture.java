package com.abrenoch.wledgrabber.common.fixtures;

import com.abrenoch.wledgrabber.common.network.ps5.Ps5DiscoveredConsole;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5DiscoveryClient;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5PairingRecord;

/**
 * Shared living-room console identity: the DDP payload observed on the wire and the
 * pairing record it was registered with. The address is supplied per call because the
 * console's DHCP lease is exactly what these tests vary.
 */
public final class Ps5ConsoleFixture {
    public static final String HOST_ID = "BC33296DB6A9";
    public static final String HOST_NAME = "PS5-Charlie";
    public static final String SERVER_MAC = "bc33296db6a9";
    public static final String STRANGER_HOST_ID = "AABBCCDDEEFF";

    private static final String READY_PAYLOAD =
            "HTTP/1.1 200 Ok\n"
                    + "host-id:" + HOST_ID + "\n"
                    + "host-type:PS5\n"
                    + "host-name:" + HOST_NAME + "\n"
                    + "host-request-port:997\n"
                    + "device-discovery-protocol-version:00030010\n"
                    + "system-version:14230000\n\n";

    private static final byte[] REGIST_KEY =
            new byte[]{'3', '1', '3', '2', '3', '3', '3', '4', 0, 0, 0, 0, 0, 0, 0, 0};
    private static final byte[] MORNING =
            new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};

    private Ps5ConsoleFixture() {
    }

    public static Ps5DiscoveredConsole readyConsoleAt(String host) {
        return Ps5DiscoveryClient.parseResponse(READY_PAYLOAD, host);
    }

    /** A different PS5 that answers on the same LAN — never the paired console. */
    public static Ps5DiscoveredConsole strangerConsoleAt(String host) {
        return Ps5DiscoveryClient.parseResponse(
                READY_PAYLOAD.replace(HOST_ID, STRANGER_HOST_ID), host);
    }

    public static Ps5PairingRecord pairedAt(String host) {
        return paired(HOST_ID, host);
    }

    public static Ps5PairingRecord paired(String hostId, String host) {
        return new Ps5PairingRecord(hostId, HOST_NAME, host, SERVER_MAC, REGIST_KEY, MORNING);
    }

    public static byte[] registKey() {
        return REGIST_KEY.clone();
    }

    public static byte[] morning() {
        return MORNING.clone();
    }
}