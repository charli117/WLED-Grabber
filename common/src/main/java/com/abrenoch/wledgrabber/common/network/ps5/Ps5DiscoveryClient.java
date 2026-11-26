package com.abrenoch.wledgrabber.common.network.ps5;

import com.abrenoch.wledgrabber.common.network.LanEndpointValidator;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * UDP 9302 Sony Device Discovery Protocol (DDP v00030010) client for PS5 readiness
 * probing and one-click LAN console discovery.
 */
public final class Ps5DiscoveryClient {
    public static final int DEFAULT_PORT = 9302;
    public static final int DEFAULT_TIMEOUT_MS = 800;
    private static final String SEARCH_PACKET =
            "SRCH * HTTP/1.1\n"
                    + "device-discovery-protocol-version:00030010\n\n";

    private final boolean allowLoopback;
    private final int port;
    private final int timeoutMs;

    public Ps5DiscoveryClient() {
        this(false, DEFAULT_PORT, DEFAULT_TIMEOUT_MS);
    }

    public Ps5DiscoveryClient(boolean allowLoopback, int port, int timeoutMs) {
        this.allowLoopback = allowLoopback;
        this.port = port;
        this.timeoutMs = Math.max(100, timeoutMs);
    }

    /** Probes a single configured LAN PS5 host and reports {@link Ps5Status}. */
    public Ps5DiscoveredConsole probe(String host) {
        if (!LanEndpointValidator.isValidHostInput(host) || port < 1 || port > 65535) {
            return Ps5DiscoveredConsole.unreachable(host);
        }
        InetAddress target;
        try {
            target = InetAddress.getByName(host);
        } catch (IOException e) {
            return Ps5DiscoveredConsole.unreachable(host);
        }
        if (!LanEndpointValidator.isLanAddress(target, allowLoopback)) {
            return Ps5DiscoveredConsole.unreachable(host);
        }

        byte[] req = SEARCH_PACKET.getBytes(StandardCharsets.US_ASCII);
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(timeoutMs);
            socket.send(new DatagramPacket(req, req.length, target, port));
            byte[] buf = new byte[1024];
            DatagramPacket resp = new DatagramPacket(buf, buf.length);
            socket.receive(resp);
            String payload = new String(resp.getData(), resp.getOffset(),
                    resp.getLength(), StandardCharsets.UTF_8);
            Ps5DiscoveredConsole parsed = parseResponse(payload, host);
            return parsed != null ? parsed : Ps5DiscoveredConsole.unreachable(host);
        } catch (IOException e) {
            return Ps5DiscoveredConsole.unreachable(host);
        }
    }

    /** Broadcasts DDP search across active IPv4 LAN interfaces and returns discovered PS5s. */
    public List<Ps5DiscoveredConsole> discoverLan() {
        if (port < 1 || port > 65535) {
            return Collections.emptyList();
        }
        byte[] req = SEARCH_PACKET.getBytes(StandardCharsets.US_ASCII);
        Map<String, Ps5DiscoveredConsole> found = new LinkedHashMap<>();
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            socket.setSoTimeout(250);
            for (InetAddress bcast : collectBroadcastTargets()) {
                try {
                    socket.send(new DatagramPacket(req, req.length, bcast, port));
                } catch (IOException ignored) {
                }
            }
            long deadline = System.currentTimeMillis() + timeoutMs;
            byte[] buf = new byte[1024];
            while (System.currentTimeMillis() < deadline) {
                try {
                    DatagramPacket resp = new DatagramPacket(buf, buf.length);
                    socket.receive(resp);
                    InetAddress sender = resp.getAddress();
                    if (!LanEndpointValidator.isLanAddress(sender, allowLoopback)) {
                        continue;
                    }
                    String senderHost = sender.getHostAddress();
                    String payload = new String(resp.getData(), resp.getOffset(),
                            resp.getLength(), StandardCharsets.UTF_8);
                    Ps5DiscoveredConsole console = parseResponse(payload, senderHost);
                    if (console != null) {
                        String key = console.hostId().isEmpty() ? senderHost : console.hostId();
                        found.put(key, console);
                    }
                } catch (IOException ignored) {
                    // Timeout slice elapsed; keep listening until deadline.
                }
            }
        } catch (IOException ignored) {
            return Collections.emptyList();
        }
        return new ArrayList<>(found.values());
    }

    public static Ps5DiscoveredConsole parseResponse(String raw, String sourceHost) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        String[] lines = raw.replace("\r\n", "\n").split("\n");
        if (lines.length == 0 || !lines[0].startsWith("HTTP/1.1 ")) {
            return null;
        }
        String[] statusParts = lines[0].trim().split("\\s+", 3);
        if (statusParts.length < 2) {
            return null;
        }
        int code;
        try {
            code = Integer.parseInt(statusParts[1]);
        } catch (NumberFormatException e) {
            return null;
        }
        Ps5Status status;
        if (code == 200) {
            status = Ps5Status.READY;
        } else if (code == 620) {
            status = Ps5Status.STANDBY;
        } else {
            return null;
        }

        String hostId = "";
        String hostName = "";
        String hostType = "";
        String systemVersion = "";
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = line.substring(0, colon).trim().toLowerCase(Locale.US);
            String value = line.substring(colon + 1).trim();
            switch (key) {
                case "host-id":
                    hostId = value;
                    break;
                case "host-name":
                    hostName = value;
                    break;
                case "host-type":
                    hostType = value;
                    break;
                case "system-version":
                    systemVersion = value;
                    break;
                default:
                    break;
            }
        }
        if (!"PS5".equalsIgnoreCase(hostType)) {
            return null;
        }
        return new Ps5DiscoveredConsole(status, sourceHost, hostId, hostName, hostType, systemVersion);
    }

    private static Set<InetAddress> collectBroadcastTargets() {
        Set<InetAddress> targets = new LinkedHashSet<>();
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) {
                    continue;
                }
                for (InterfaceAddress ia : nif.getInterfaceAddresses()) {
                    InetAddress bcast = ia.getBroadcast();
                    if (bcast != null) {
                        targets.add(bcast);
                    }
                }
            }
        } catch (IOException ignored) {
        }
        try {
            targets.add(InetAddress.getByName("255.255.255.255"));
        } catch (IOException ignored) {
        }
        return targets;
    }
}
