package com.abrenoch.wledgrabber.common.performance;

/**
 * Process CPU usage as a percentage of total device capacity, matching the
 * Android Studio profiler convention: CPU-time delta over wall-clock delta,
 * normalized by core count. Invalid deltas (no elapsed time, counter reset,
 * unknown cores) yield {@link Float#NaN} rather than a fabricated number.
 */
public final class PerformanceMath {
    private PerformanceMath() {
    }

    public static float cpuPercent(long prevCpuMs, long cpuMs,
                                   long prevElapsedMs, long elapsedMs, int cores) {
        long wallDelta = elapsedMs - prevElapsedMs;
        long cpuDelta = cpuMs - prevCpuMs;
        if (wallDelta <= 0 || cpuDelta < 0 || cores <= 0) {
            return Float.NaN;
        }
        float percent = cpuDelta * 100f / (wallDelta * cores);
        return Math.min(100f, Math.max(0f, percent));
    }
}