package com.abrenoch.wledgrabber.common.performance;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PerformanceMathTest {
    @Test
    public void halfACoreBusyForOneSecondOnFourCoresIsTwelveAndAHalfPercent() {
        // 500 ms of process CPU over 1000 ms wall on 4 cores = 12.5% of capacity.
        assertEquals(12.5f, PerformanceMath.cpuPercent(1000, 1500, 10_000, 11_000, 4), 0.001f);
    }

    @Test
    public void oneFullyBusyCoreOnFourCoresIsTwentyFivePercent() {
        assertEquals(25f, PerformanceMath.cpuPercent(0, 1000, 0, 1000, 4), 0.001f);
    }

    @Test
    public void idleProcessIsZeroPercent() {
        assertEquals(0f, PerformanceMath.cpuPercent(500, 500, 0, 1000, 4), 0.001f);
    }

    @Test
    public void counterQuirksCannotExceedOneHundredPercent() {
        assertEquals(100f, PerformanceMath.cpuPercent(0, 5000, 0, 1000, 4), 0.001f);
    }

    @Test
    public void zeroWallDeltaIsUnknownInsteadOfDividingByZero() {
        assertTrue(Float.isNaN(PerformanceMath.cpuPercent(0, 100, 5000, 5000, 4)));
    }

    @Test
    public void negativeCpuDeltaFromCounterResetIsUnknown() {
        assertTrue(Float.isNaN(PerformanceMath.cpuPercent(9000, 100, 0, 1000, 4)));
    }

    @Test
    public void nonPositiveCoreCountIsUnknown() {
        assertTrue(Float.isNaN(PerformanceMath.cpuPercent(0, 100, 0, 1000, 0)));
    }
}