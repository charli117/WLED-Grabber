package com.abrenoch.wledgrabber.common.performance;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Bounded 24-hour sample buffer. Append prunes against the new sample's wall
 * clock; a sample older than the newest one (wall-clock step backward) is
 * dropped rather than rewriting history. The version counter lets the UI
 * redraw only when the history actually changed.
 */
public final class PerformanceHistory {
    public static final long RETENTION_MS = 24 * 60 * 60 * 1000L;

    private final ArrayDeque<PerformanceSample> samples = new ArrayDeque<>();
    private int version;

    public synchronized void append(PerformanceSample sample) {
        PerformanceSample newest = samples.peekLast();
        if (newest != null && sample.wallClockMs() < newest.wallClockMs()) {
            return;
        }
        samples.addLast(sample);
        prune(sample.wallClockMs());
        version++;
    }

    /** Drops samples older than {@code nowMs - RETENTION_MS}; the boundary is kept. */
    public synchronized void prune(long nowMs) {
        long cutoff = nowMs - RETENTION_MS;
        boolean removed = false;
        while (!samples.isEmpty() && samples.peekFirst().wallClockMs() < cutoff) {
            samples.removeFirst();
            removed = true;
        }
        if (removed) {
            version++;
        }
    }

    public synchronized List<PerformanceSample> snapshot() {
        return new ArrayList<>(samples);
    }

    public synchronized int version() {
        return version;
    }
}