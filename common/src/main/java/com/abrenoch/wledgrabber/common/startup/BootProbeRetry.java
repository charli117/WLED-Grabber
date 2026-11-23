package com.abrenoch.wledgrabber.common.startup;

import com.abrenoch.wledgrabber.common.network.wled.ProbeResult;

/**
 * Bounded retry for the one boot-time WLED probe. Boot coincides with ARP,
 * LAN-bridge and radio warm-up; a single one-second connect timeout can fail
 * once even though the same endpoint answers moments later. The loop stops at
 * the first success and returns the last failure after the budget is spent.
 * The wait is injectable so tests never sleep.
 */
public final class BootProbeRetry {
    public static final int DEFAULT_ATTEMPTS = 3;
    public static final long RETRY_DELAY_MS = 2_000L;

    public interface Probe {
        ProbeResult probe();
    }

    public interface Pause {
        void beforeRetry(int attempt) throws InterruptedException;
    }

    private BootProbeRetry() {
    }

    public static ProbeResult probe(Probe probe, int attempts, Pause pause) {
        if (probe == null || pause == null) {
            throw new IllegalArgumentException("probe and pause are required");
        }
        if (attempts < 1) {
            throw new IllegalArgumentException("attempts must be positive");
        }
        ProbeResult last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            if (attempt > 1) {
                try {
                    pause.beforeRetry(attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return last;
                }
            }
            last = probe.probe();
            if (last != null && last.isSuccess()) {
                return last;
            }
        }
        return last;
    }
}
