package com.abrenoch.wledgrabber.common.capture;

import com.abrenoch.wledgrabber.common.network.ps5.Ps5Status;

/**
 * Coordinates capture source priority between a paired LAN PS5 Remote Play stream
 * and local {@code MediaProjection} screen capture.
 *
 * <p>Policy: whenever PS5 capture is enabled, paired, and {@link Ps5Status#READY},
 * PS5 takes priority and activates automatically; when PS5 disconnects or enters
 * standby, capture falls back to local {@code MediaProjection} if held, or stops
 * the session cleanly if started in PS5-only mode.</p>
 */
public final class CaptureSourceCoordinator {

    public enum Source {
        NONE,
        PS5,
        LOCAL_PROJECTION
    }

    public enum Action {
        NO_CHANGE,
        ACTIVATE_PS5,
        FALLBACK_TO_LOCAL_PROJECTION,
        STOP_SESSION
    }

    public static final long DEFAULT_RETRY_COOLDOWN_MS = 10_000L;

    private final boolean ps5Eligible;
    private final long retryCooldownMs;
    private boolean hasLocalProjection;
    private Source activeSource = Source.NONE;
    private boolean ps5Connecting;
    private long nextRetryAtMs;
    private boolean awaitingOfflineAfterShutdown;

    public CaptureSourceCoordinator(boolean ps5Eligible, boolean hasLocalProjection,
                                    long retryCooldownMs) {
        this.ps5Eligible = ps5Eligible;
        this.hasLocalProjection = hasLocalProjection;
        this.retryCooldownMs = Math.max(0L, retryCooldownMs);
    }

    public static Source chooseStartupSource(boolean ps5Enabled, boolean hasPs5Pairing,
                                             Ps5Status ps5Status, boolean canRequestLocalProjection) {
        if (ps5Enabled && hasPs5Pairing && ps5Status == Ps5Status.READY) {
            return Source.PS5;
        }
        return canRequestLocalProjection ? Source.LOCAL_PROJECTION : Source.NONE;
    }

    public synchronized void activateInitialPs5(long nowMs) {
        this.activeSource = Source.PS5;
        this.ps5Connecting = false;
        this.nextRetryAtMs = nowMs;
    }

    public synchronized void activateInitialLocalProjection() {
        this.hasLocalProjection = true;
        this.activeSource = Source.LOCAL_PROJECTION;
    }

    public synchronized Source activeSource() {
        return activeSource;
    }

    public synchronized boolean allowLocalProjectionFrame() {
        return activeSource == Source.LOCAL_PROJECTION;
    }

    public synchronized boolean shouldProbePs5(long nowMs) {
        return ps5Eligible && activeSource != Source.PS5 && !ps5Connecting && nowMs >= nextRetryAtMs;
    }

    public synchronized Action onPs5ProbeResult(Ps5Status status, long nowMs) {
        if (!shouldProbePs5(nowMs)) {
            return Action.NO_CHANGE;
        }
        if (awaitingOfflineAfterShutdown) {
            if (status != Ps5Status.READY) {
                awaitingOfflineAfterShutdown = false;
            }
            return Action.NO_CHANGE;
        }
        if (status == Ps5Status.READY) {
            ps5Connecting = true;
            return Action.ACTIVATE_PS5;
        }
        return Action.NO_CHANGE;
    }

    public synchronized boolean beginPs5Connect() {
        if (!ps5Eligible || ps5Connecting) {
            return false;
        }
        ps5Connecting = true;
        return true;
    }

    public synchronized Action onPs5ActivationResult(boolean started, long nowMs) {
        ps5Connecting = false;
        if (started) {
            activeSource = Source.PS5;
            return Action.NO_CHANGE;
        }
        nextRetryAtMs = nowMs + retryCooldownMs;
        if (hasLocalProjection) {
            activeSource = Source.LOCAL_PROJECTION;
            return Action.FALLBACK_TO_LOCAL_PROJECTION;
        }
        activeSource = Source.NONE;
        return Action.STOP_SESSION;
    }

    public synchronized Action onPs5StreamEnded(long nowMs) {
        return onPs5StreamEnded(nowMs, false);
    }

    public synchronized Action onPs5StreamEnded(long nowMs, boolean serverShutdown) {
        ps5Connecting = false;
        nextRetryAtMs = nowMs + retryCooldownMs;
        if (serverShutdown) {
            awaitingOfflineAfterShutdown = true;
        }
        if (hasLocalProjection) {
            activeSource = Source.LOCAL_PROJECTION;
            return Action.FALLBACK_TO_LOCAL_PROJECTION;
        }
        activeSource = Source.NONE;
        return Action.STOP_SESSION;
    }

    public synchronized Action onLocalProjectionRevoked() {
        hasLocalProjection = false;
        if (activeSource == Source.PS5) {
            return Action.NO_CHANGE;
        }
        activeSource = Source.NONE;
        return Action.STOP_SESSION;
    }
}
