package com.abrenoch.wledgrabber.common.startup;

/**
 * Ownership-tracked hold for the process-wide automatic-start gate. Each hold
 * returns a distinct id; only the current owner's release clears the gate, so a
 * stale gate instance finishing late cannot unlock a newer attempt, and a gate
 * that owns nothing (a manual entry) cannot release anyone else's hold. The
 * clock is injectable so tests exercise the expiry boundary without waiting.
 */
final class AttemptHold {
    interface Clock {
        long elapsedRealtime();
    }

    private final Clock clock;
    private long holdUntil;
    private long owner;
    private long nextId = 1L;

    AttemptHold(Clock clock) {
        this.clock = clock;
    }

    /** Takes the gate for {@code durationMs} and returns the new owner's id. */
    synchronized long hold(long durationMs) {
        owner = nextId++;
        holdUntil = clock.elapsedRealtime() + durationMs;
        return owner;
    }

    /** Clears the gate only when {@code id} still owns it; 0/unknown is a no-op. */
    synchronized void release(long id) {
        if (id != 0L && id == owner) {
            owner = 0L;
            holdUntil = 0L;
        }
    }

    synchronized boolean held() {
        return clock.elapsedRealtime() < holdUntil;
    }

    synchronized void clear() {
        owner = 0L;
        holdUntil = 0L;
    }
}
