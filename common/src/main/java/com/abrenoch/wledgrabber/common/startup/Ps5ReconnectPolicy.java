package com.abrenoch.wledgrabber.common.startup;

import com.abrenoch.wledgrabber.common.network.ps5.Ps5Status;

/**
 * Pure-Java policy and backoff schedule for background LAN PS5 auto-activation
 * and reconnection. Keeps all gating decisions and retry intervals deterministic
 * and testable without Android framework dependencies.
 */
public final class Ps5ReconnectPolicy {
    public enum ProbeDecision {
        /** PS5 is READY and eligible to activate immediately. */
        ACTIVATE_PS5,
        /** PS5 went offline after an active session ended: switch back to TV local capture. */
        FALLBACK_TO_LOCAL_TV,
        /** Keep waiting quietly (PS5 standby/unreachable, or takeover guard active while READY). */
        WAIT
    }

    public static final String ACTION_MY_PACKAGE_REPLACED =
            "android.intent.action.MY_PACKAGE_REPLACED";
    public static final long DEFAULT_PROBE_INTERVAL_MS = 5_000L;
    public static final long DEFAULT_INITIAL_BACKOFF_MS = 10_000L;
    public static final long DEFAULT_MAX_BACKOFF_MS = 30_000L;

    private final long probeIntervalMs;
    private final long initialBackoffMs;
    private final long maxBackoffMs;

    private long nextAllowedAtMs;
    private int consecutiveFailures;
    private boolean awaitingOfflineAfterShutdown;
    private boolean pendingTvFallbackOnOffline;

    public Ps5ReconnectPolicy() {
        this(DEFAULT_PROBE_INTERVAL_MS, DEFAULT_INITIAL_BACKOFF_MS, DEFAULT_MAX_BACKOFF_MS);
    }

    public Ps5ReconnectPolicy(long probeIntervalMs, long initialBackoffMs, long maxBackoffMs) {
        this.probeIntervalMs = Math.max(500L, probeIntervalMs);
        this.initialBackoffMs = Math.max(500L, initialBackoffMs);
        this.maxBackoffMs = Math.max(this.initialBackoffMs, maxBackoffMs);
    }

    /**
     * Background PS5 auto-activation requires user auto-start opt-in, completed
     * setup, startable configuration, enabled + paired PS5, stored WLED start
     * confirmations, an awake display, an idle capture service, no competing
     * output owner (e.g. test pattern or calibration), no active automatic-start
     * hold, and no manual stop recorded in this boot.
     */
    public static boolean canAutoActivatePs5(boolean bootEnabled,
                                             boolean setupComplete,
                                             boolean configurationReady,
                                             boolean ps5Enabled,
                                             boolean ps5Paired,
                                             boolean hasStartConfirmation,
                                             boolean displayAwake,
                                             boolean captureRunning,
                                             boolean outputOwnedByOther,
                                             boolean attemptHeld,
                                             boolean stoppedByUserThisBoot) {
        return bootEnabled
                && setupComplete
                && configurationReady
                && ps5Enabled
                && ps5Paired
                && hasStartConfirmation
                && displayAwake
                && !captureRunning
                && !outputOwnedByOther
                && !attemptHeld
                && !stoppedByUserThisBoot;
    }

    public static boolean shouldHandlePackageReplaced(String action, boolean displayAwake) {
        return displayAwake && ACTION_MY_PACKAGE_REPLACED.equals(action);
    }

    public synchronized boolean shouldProbeNow(long nowMs) {
        return nowMs >= nextAllowedAtMs;
    }

    public synchronized long delayUntilNextProbeMs(long nowMs) {
        return Math.max(0L, nextAllowedAtMs - nowMs);
    }

    public synchronized void recordProbeIdle(long nowMs) {
        nextAllowedAtMs = nowMs + probeIntervalMs;
    }

    public synchronized void recordActivationDispatched(long nowMs) {
        nextAllowedAtMs = nowMs + initialBackoffMs;
    }

    public synchronized void recordSessionActive() {
        consecutiveFailures = 0;
        nextAllowedAtMs = 0L;
        awaitingOfflineAfterShutdown = false;
        pendingTvFallbackOnOffline = false;
    }

    public synchronized void recordSessionEndedCleanly(long nowMs) {
        consecutiveFailures = 0;
        awaitingOfflineAfterShutdown = false;
        pendingTvFallbackOnOffline = true;
        nextAllowedAtMs = nowMs + initialBackoffMs;
    }

    /**
     * Records a PS5 "Server shutting down" disconnect: holds PS5 re-activation while
     * the console remains READY (preventing a controller takeover loop on single-account
     * setups), and triggers a one-shot TV capture fallback once the console actually goes offline.
     */
    public synchronized void recordServerShutdown(long nowMs) {
        consecutiveFailures = 0;
        awaitingOfflineAfterShutdown = true;
        pendingTvFallbackOnOffline = true;
        nextAllowedAtMs = nowMs + probeIntervalMs;
    }

    public synchronized boolean isAwaitingOfflineAfterShutdown() {
        return awaitingOfflineAfterShutdown;
    }

    public synchronized ProbeDecision onPs5ProbeResult(Ps5Status status, long nowMs) {
        if (status == Ps5Status.READY) {
            if (awaitingOfflineAfterShutdown) {
                nextAllowedAtMs = nowMs + probeIntervalMs;
                return ProbeDecision.WAIT;
            }
            pendingTvFallbackOnOffline = false;
            return ProbeDecision.ACTIVATE_PS5;
        }
        awaitingOfflineAfterShutdown = false;
        nextAllowedAtMs = nowMs + probeIntervalMs;
        if (pendingTvFallbackOnOffline) {
            pendingTvFallbackOnOffline = false;
            return ProbeDecision.FALLBACK_TO_LOCAL_TV;
        }
        return ProbeDecision.WAIT;
    }

    public synchronized void recordSessionFailed(long nowMs) {
        consecutiveFailures++;
        int shift = Math.min(consecutiveFailures - 1, 4);
        long delay = initialBackoffMs << shift;
        if (delay <= 0L || delay > maxBackoffMs) {
            delay = maxBackoffMs;
        }
        nextAllowedAtMs = nowMs + delay;
    }

    public synchronized void clearPendingTransitions() {
        awaitingOfflineAfterShutdown = false;
        pendingTvFallbackOnOffline = false;
    }

    public synchronized void resetBackoff() {
        consecutiveFailures = 0;
        nextAllowedAtMs = 0L;
        awaitingOfflineAfterShutdown = false;
        pendingTvFallbackOnOffline = false;
    }
}
