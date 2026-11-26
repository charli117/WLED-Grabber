package com.abrenoch.wledgrabber.common.performance;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PerformanceHistoryTest {
    private static final long HOUR = 60 * 60 * 1000L;
    private static final long NOW = 1_700_000_000_000L;

    @Test
    public void keepsSamplesInsideThe24HourWindowInOrder() {
        PerformanceHistory history = new PerformanceHistory();
        history.append(new PerformanceSample(NOW - 23 * HOUR, 10f, 100_000));
        history.append(new PerformanceSample(NOW - HOUR, 20f, 110_000));
        history.append(new PerformanceSample(NOW, 30f, 120_000));
        List<PerformanceSample> samples = history.snapshot();
        assertEquals(3, samples.size());
        assertEquals(NOW - 23 * HOUR, samples.get(0).wallClockMs());
        assertEquals(NOW, samples.get(2).wallClockMs());
    }

    @Test
    public void prunesSamplesOlderThan24HoursButKeepsTheBoundary() {
        PerformanceHistory history = new PerformanceHistory();
        history.append(new PerformanceSample(NOW - 24 * HOUR - 1, 1f, 1));
        history.append(new PerformanceSample(NOW - 24 * HOUR, 2f, 2));
        history.append(new PerformanceSample(NOW, 3f, 3));
        List<PerformanceSample> samples = history.snapshot();
        assertEquals(2, samples.size());
        assertEquals(NOW - 24 * HOUR, samples.get(0).wallClockMs());
    }

    @Test
    public void dropsBackwardClockSamplesInsteadOfRewritingHistory() {
        PerformanceHistory history = new PerformanceHistory();
        history.append(new PerformanceSample(NOW, 10f, 100_000));
        history.append(new PerformanceSample(NOW - 5 * 60 * 1000L, 99f, 999_999));
        List<PerformanceSample> samples = history.snapshot();
        assertEquals(1, samples.size());
        assertEquals(NOW, samples.get(0).wallClockMs());
    }

    @Test
    public void versionAdvancesOnlyWhenASampleIsAccepted() {
        PerformanceHistory history = new PerformanceHistory();
        int start = history.version();
        history.append(new PerformanceSample(NOW, 10f, 100_000));
        assertEquals(start + 1, history.version());
        history.append(new PerformanceSample(NOW - 1000, 10f, 100_000));
        assertEquals(start + 1, history.version());
    }

    @Test
    public void pruneThatRemovesSamplesAdvancesTheVersion() {
        PerformanceHistory history = new PerformanceHistory();
        history.append(new PerformanceSample(NOW - 25 * HOUR, 1f, 1));
        int before = history.version();
        history.prune(NOW);
        assertTrue(history.snapshot().isEmpty());
        assertTrue(history.version() > before);
    }

    @Test
    public void snapshotDoesNotExposeTheInternalBuffer() {
        PerformanceHistory history = new PerformanceHistory();
        history.append(new PerformanceSample(NOW, 10f, 100_000));
        history.snapshot().clear();
        assertEquals(1, history.snapshot().size());
    }
}