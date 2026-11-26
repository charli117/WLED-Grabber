package com.abrenoch.wledgrabber.common.performance;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure presentation logic for the 24-hour charts: split samples into polyline
 * segments (a time gap longer than three sampling intervals means the process
 * was not alive, so the line must break instead of interpolating), and round
 * the memory axis to whole hundred-megabyte steps. The Android view only maps
 * these results to pixels.
 */
public final class PerformanceChart {
    public static final long GAP_MS = 3 * 60 * 1000L;
    private static final int AXIS_STEP_KB = 100 * 1024;

    private PerformanceChart() {
    }

    public static List<List<PerformanceSample>> memorySegments(List<PerformanceSample> samples) {
        return split(samples, false);
    }

    /** CPU lines additionally break at unknown (NaN) samples instead of bridging them. */
    public static List<List<PerformanceSample>> cpuSegments(List<PerformanceSample> samples) {
        return split(samples, true);
    }

    private static List<List<PerformanceSample>> split(List<PerformanceSample> samples,
                                                       boolean breakOnUnknownCpu) {
        List<List<PerformanceSample>> segments = new ArrayList<>();
        List<PerformanceSample> current = new ArrayList<>();
        long prevTs = 0;
        boolean hasPrev = false;
        for (PerformanceSample sample : samples) {
            if (breakOnUnknownCpu && Float.isNaN(sample.cpuPercent())) {
                if (!current.isEmpty()) {
                    segments.add(current);
                    current = new ArrayList<>();
                }
                hasPrev = false;
                continue;
            }
            if (hasPrev && sample.wallClockMs() - prevTs > GAP_MS && !current.isEmpty()) {
                segments.add(current);
                current = new ArrayList<>();
            }
            current.add(sample);
            prevTs = sample.wallClockMs();
            hasPrev = true;
        }
        if (!current.isEmpty()) {
            segments.add(current);
        }
        return segments;
    }

    /** Axis ceiling in KB: next whole 100 MB above the window maximum, at least 100 MB. */
    public static int memoryAxisMaxKb(List<PerformanceSample> samples) {
        int max = 0;
        for (PerformanceSample sample : samples) {
            max = Math.max(max, sample.memoryKb());
        }
        int steps = Math.max(1, (max + AXIS_STEP_KB - 1) / AXIS_STEP_KB);
        return steps * AXIS_STEP_KB;
    }

    /**
     * Averages one contiguous segment into fixed time buckets (retention window
     * divided by maxPoints) so a 24-hour line stays smooth at screen resolution.
     * Bucket timestamps are bucket starts relative to the segment's first
     * sample: the first point keeps its exact time and gaps between segments
     * can only widen, never bridge. A bucket with no known CPU stays unknown.
     */
    public static List<PerformanceSample> downsample(List<PerformanceSample> segment,
                                                     int maxPoints) {
        List<PerformanceSample> reduced = new ArrayList<>();
        if (segment.isEmpty()) {
            return reduced;
        }
        long bucketMs = Math.max(1, PerformanceHistory.RETENTION_MS / Math.max(1, maxPoints));
        long start = segment.get(0).wallClockMs();
        int bucket = -1;
        int count = 0;
        int cpuCount = 0;
        long memorySum = 0;
        float cpuSum = 0;
        for (PerformanceSample sample : segment) {
            int index = (int) ((sample.wallClockMs() - start) / bucketMs);
            if (index != bucket) {
                if (count > 0) {
                    reduced.add(averaged(start + bucket * bucketMs, memorySum, count,
                            cpuSum, cpuCount));
                }
                bucket = index;
                count = 0;
                cpuCount = 0;
                memorySum = 0;
                cpuSum = 0;
            }
            memorySum += sample.memoryKb();
            count++;
            if (!Float.isNaN(sample.cpuPercent())) {
                cpuSum += sample.cpuPercent();
                cpuCount++;
            }
        }
        if (count > 0) {
            reduced.add(averaged(start + bucket * bucketMs, memorySum, count, cpuSum, cpuCount));
        }
        return reduced;
    }

    private static PerformanceSample averaged(long timestamp, long memorySum, int count,
                                              float cpuSum, int cpuCount) {
        return new PerformanceSample(timestamp,
                cpuCount > 0 ? cpuSum / cpuCount : Float.NaN, (int) (memorySum / count));
    }
}