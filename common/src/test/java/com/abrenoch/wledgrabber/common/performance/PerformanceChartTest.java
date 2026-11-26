package com.abrenoch.wledgrabber.common.performance;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PerformanceChartTest {
    private static final long NOW = 1_700_000_000_000L;
    private static final long MINUTE = 60 * 1000L;

    private static int mb(int megabytes) {
        return megabytes * 1024;
    }

    @Test
    public void contiguousSamplesStayInOneMemoryLine() {
        List<List<PerformanceSample>> segments = PerformanceChart.memorySegments(Arrays.asList(
                new PerformanceSample(NOW, Float.NaN, mb(200)),
                new PerformanceSample(NOW + MINUTE, 10f, mb(210)),
                new PerformanceSample(NOW + 2 * MINUTE, 12f, mb(220))));
        assertEquals(1, segments.size());
        assertEquals(3, segments.get(0).size());
    }

    @Test
    public void processDeathGapBreaksTheMemoryLine() {
        List<List<PerformanceSample>> segments = PerformanceChart.memorySegments(Arrays.asList(
                new PerformanceSample(NOW, 10f, mb(200)),
                new PerformanceSample(NOW + MINUTE, 10f, mb(200)),
                new PerformanceSample(NOW + 11 * MINUTE, 10f, mb(200)),
                new PerformanceSample(NOW + 12 * MINUTE, 10f, mb(200))));
        assertEquals(2, segments.size());
        assertEquals(2, segments.get(0).size());
        assertEquals(2, segments.get(1).size());
    }

    @Test
    public void unknownCpuStartsNoLineAndUnknownMiddleSplitsIt() {
        List<List<PerformanceSample>> leading = PerformanceChart.cpuSegments(Arrays.asList(
                new PerformanceSample(NOW, Float.NaN, mb(200)),
                new PerformanceSample(NOW + MINUTE, 10f, mb(200)),
                new PerformanceSample(NOW + 2 * MINUTE, 12f, mb(200))));
        assertEquals(1, leading.size());
        assertEquals(2, leading.get(0).size());
        assertEquals(NOW + MINUTE, leading.get(0).get(0).wallClockMs());

        List<List<PerformanceSample>> middle = PerformanceChart.cpuSegments(Arrays.asList(
                new PerformanceSample(NOW, 10f, mb(200)),
                new PerformanceSample(NOW + MINUTE, Float.NaN, mb(200)),
                new PerformanceSample(NOW + 2 * MINUTE, 12f, mb(200))));
        assertEquals(2, middle.size());
        assertEquals(1, middle.get(0).size());
        assertEquals(1, middle.get(1).size());
    }

    @Test
    public void memoryAxisRoundsUpToWholeHundredMegabytesWithAFloor() {
        assertEquals(mb(300), PerformanceChart.memoryAxisMaxKb(Collections.singletonList(
                new PerformanceSample(NOW, 10f, mb(245)))));
        assertEquals(mb(200), PerformanceChart.memoryAxisMaxKb(Collections.singletonList(
                new PerformanceSample(NOW, 10f, mb(200)))));
        assertEquals(mb(100), PerformanceChart.memoryAxisMaxKb(Collections.singletonList(
                new PerformanceSample(NOW, 10f, mb(50)))));
        assertEquals(mb(100), PerformanceChart.memoryAxisMaxKb(Collections.emptyList()));
    }

    @Test
    public void emptyHistoryProducesNoSegments() {
        assertTrue(PerformanceChart.memorySegments(Collections.emptyList()).isEmpty());
        assertTrue(PerformanceChart.cpuSegments(Collections.emptyList()).isEmpty());
    }

    @Test
    public void downsampleAveragesDenseSamplesIntoTimeBuckets() {
        // 2-minute buckets over the 24h window: pairs of 60s samples collapse.
        List<PerformanceSample> dense = Arrays.asList(
                new PerformanceSample(NOW, 10f, mb(100)),
                new PerformanceSample(NOW + MINUTE, 20f, mb(200)),
                new PerformanceSample(NOW + 2 * MINUTE, 30f, mb(300)),
                new PerformanceSample(NOW + 3 * MINUTE, 40f, mb(400)));
        List<PerformanceSample> reduced = PerformanceChart.downsample(dense, 720);
        assertEquals(2, reduced.size());
        assertEquals(NOW, reduced.get(0).wallClockMs());
        assertEquals(15f, reduced.get(0).cpuPercent(), 0.001f);
        assertEquals(mb(150), reduced.get(0).memoryKb());
        assertEquals(NOW + 2 * MINUTE, reduced.get(1).wallClockMs());
        assertEquals(35f, reduced.get(1).cpuPercent(), 0.001f);
        assertEquals(mb(350), reduced.get(1).memoryKb());
    }

    @Test
    public void downsampleAlignsSparseSamplesToBucketStarts() {
        List<PerformanceSample> sparse = Arrays.asList(
                new PerformanceSample(NOW, 10f, mb(100)),
                new PerformanceSample(NOW + 10 * MINUTE, 20f, mb(200)),
                new PerformanceSample(NOW + 20 * MINUTE, 30f, mb(300)));
        List<PerformanceSample> reduced = PerformanceChart.downsample(sparse, 720);
        assertEquals(3, reduced.size());
        assertEquals(NOW + 10 * MINUTE, reduced.get(1).wallClockMs());
        assertEquals(mb(200), reduced.get(1).memoryKb());
        // Off-boundary samples snap back to their bucket start relative to the
        // segment's first sample (at most one bucket earlier); values preserved.
        List<PerformanceSample> offBoundary = PerformanceChart.downsample(Arrays.asList(
                new PerformanceSample(NOW, 10f, mb(100)),
                new PerformanceSample(NOW + 11 * MINUTE, 20f, mb(200))), 720);
        assertEquals(NOW + 10 * MINUTE, offBoundary.get(1).wallClockMs());
        assertEquals(mb(200), offBoundary.get(1).memoryKb());
    }

    @Test
    public void downsampleClampsNonPositiveMaxPointsToOneBucket() {
        List<PerformanceSample> dense = Arrays.asList(
                new PerformanceSample(NOW, 10f, mb(100)),
                new PerformanceSample(NOW + MINUTE, 20f, mb(200)));
        List<PerformanceSample> reduced = PerformanceChart.downsample(dense, 0);
        assertEquals(1, reduced.size());
        assertEquals(15f, reduced.get(0).cpuPercent(), 0.001f);
        assertEquals(mb(150), reduced.get(0).memoryKb());
    }

    @Test
    public void downsampleBucketWithOnlyUnknownCpuStaysUnknown() {
        List<PerformanceSample> mixed = Arrays.asList(
                new PerformanceSample(NOW, Float.NaN, mb(100)),
                new PerformanceSample(NOW + MINUTE, Float.NaN, mb(120)),
                new PerformanceSample(NOW + 2 * MINUTE, 10f, mb(140)));
        List<PerformanceSample> reduced = PerformanceChart.downsample(mixed, 720);
        assertEquals(2, reduced.size());
        assertTrue(Float.isNaN(reduced.get(0).cpuPercent()));
        assertEquals(mb(110), reduced.get(0).memoryKb());
        assertEquals(10f, reduced.get(1).cpuPercent(), 0.001f);
    }
}