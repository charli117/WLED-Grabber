package com.abrenoch.wledgrabber.common.network.ps5;

import java.util.List;

/**
 * Resolves the LAN endpoint of an already paired PS5 by its stable {@code host-id}
 * rather than by the IP literal stored at pairing time, so a DHCP lease change no
 * longer strands capture on a dead address.
 */
public final class Ps5ConsoleResolver {

    /** Single-host readiness probe, as performed by {@link Ps5DiscoveryClient#probe(String)}. */
    public interface Probe {
        Ps5DiscoveredConsole probe(String host);
    }

    /** LAN-wide console sweep, as performed by {@link Ps5DiscoveryClient#discoverLan()}. */
    public interface LanSweep {
        List<Ps5DiscoveredConsole> discoverLan();
    }

    /** Where the paired console actually lives right now. */
    public static final class Resolution {
        private final Ps5Status status;
        private final String host;
        private final boolean relocated;

        Resolution(Ps5Status status, String host, boolean relocated) {
            this.status = status;
            this.host = host;
            this.relocated = relocated;
        }

        public Ps5Status status() {
            return status;
        }

        public String host() {
            return host;
        }

        /** True when {@link #host()} differs from the address held in the pairing record. */
        public boolean relocated() {
            return relocated;
        }
    }

    private final Probe probe;
    private final LanSweep sweep;

    public Ps5ConsoleResolver(Probe probe, LanSweep sweep) {
        if (probe == null || sweep == null) {
            throw new IllegalArgumentException("probe and sweep are required");
        }
        this.probe = probe;
        this.sweep = sweep;
    }

    /** Production wiring: both routes come from the same DDP discovery client. */
    public static Ps5ConsoleResolver usingClient(Ps5DiscoveryClient client) {
        return new Ps5ConsoleResolver(client::probe, client::discoverLan);
    }

    public Resolution resolve(Ps5PairingRecord record, String configuredHost) {
        if (record == null) {
            return new Resolution(Ps5Status.UNREACHABLE, "", false);
        }
        String host = configuredHost == null || configuredHost.trim().isEmpty()
                ? record.host() : configuredHost.trim();
        Ps5DiscoveredConsole direct = probe.probe(host);
        if (direct.status() != Ps5Status.UNREACHABLE && identifies(record, direct)) {
            return at(record, host, direct);
        }
        for (Ps5DiscoveredConsole console : sweep.discoverLan()) {
            if (identifies(record, console)) {
                return at(record, host, console);
            }
        }
        return new Resolution(Ps5Status.UNREACHABLE, record.host(), false);
    }

    /** Relocation means either stored address is stale, not just the pairing record's. */
    private static Resolution at(Ps5PairingRecord record, String configuredHost,
                                 Ps5DiscoveredConsole console) {
        boolean moved = !console.host().equals(record.host())
                || !console.host().equals(configuredHost);
        return new Resolution(console.status(), console.host(), moved);
    }

    /** A console is the paired one only when its stable host-id matches the record. */
    private static boolean identifies(Ps5PairingRecord record, Ps5DiscoveredConsole console) {
        if (record == null || console == null) {
            return false;
        }
        if (record.hostId().isEmpty()) {
            // Pairing recorded no host-id: the recorded address is the only identity available.
            return !record.host().isEmpty() && record.host().equalsIgnoreCase(console.host());
        }
        return record.hostId().equalsIgnoreCase(console.hostId());
    }
}