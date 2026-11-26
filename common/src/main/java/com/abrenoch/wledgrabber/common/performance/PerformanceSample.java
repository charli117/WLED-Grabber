package com.abrenoch.wledgrabber.common.performance;

/**
 * One observation of the app process. {@code cpuPercent} is {@link Float#NaN}
 * when no prior CPU counter exists (first sample after process start), so the
 * chart breaks the line instead of drawing a fake zero.
 */
public final class PerformanceSample {
    private final long wallClockMs;
    private final float cpuPercent;
    private final int memoryKb;

    public PerformanceSample(long wallClockMs, float cpuPercent, int memoryKb) {
        this.wallClockMs = wallClockMs;
        this.cpuPercent = cpuPercent;
        this.memoryKb = memoryKb;
    }

    public long wallClockMs() {
        return wallClockMs;
    }

    public float cpuPercent() {
        return cpuPercent;
    }

    public int memoryKb() {
        return memoryKb;
    }
}