package com.abrenoch.wledgrabber.common.startup;

import com.abrenoch.wledgrabber.common.network.wled.ProbeError;
import com.abrenoch.wledgrabber.common.network.wled.ProbeResult;
import com.abrenoch.wledgrabber.common.network.wled.WledDevice;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BootProbeRetryTest {
    @After
    public void clearInterrupt() {
        Thread.interrupted();
    }

    @Test
    public void firstSuccessDoesNotWaitOrRetry() {
        List<Integer> pauses = new ArrayList<>();
        int[] calls = {0};

        ProbeResult result = BootProbeRetry.probe(() -> {
            calls[0]++;
            return success();
        }, 3, attempt -> pauses.add(attempt));

        assertTrue(result.isSuccess());
        assertEquals(1, calls[0]);
        assertTrue(pauses.isEmpty());
    }

    @Test
    public void transientFailureIsRetriedUntilSuccess() {
        List<Integer> pauses = new ArrayList<>();
        int[] calls = {0};

        ProbeResult result = BootProbeRetry.probe(
                () -> ++calls[0] < 3 ? failure("attempt " + calls[0]) : success(),
                3, attempt -> pauses.add(attempt));

        assertTrue(result.isSuccess());
        assertEquals(3, calls[0]);
        assertEquals(Arrays.asList(2, 3), pauses);
    }

    @Test
    public void exhaustedAttemptsReturnTheLastFailure() {
        List<Integer> pauses = new ArrayList<>();
        int[] calls = {0};

        ProbeResult result = BootProbeRetry.probe(() -> {
            calls[0]++;
            return failure("attempt " + calls[0]);
        }, 3, attempt -> pauses.add(attempt));

        assertFalse(result.isSuccess());
        assertEquals("attempt 3", result.error());
        assertEquals(3, calls[0]);
        assertEquals(Arrays.asList(2, 3), pauses);
    }

    @Test
    public void singleAttemptNeverWaits() {
        List<Integer> pauses = new ArrayList<>();
        int[] calls = {0};

        ProbeResult result = BootProbeRetry.probe(() -> {
            calls[0]++;
            return failure("only");
        }, 1, attempt -> pauses.add(attempt));

        assertFalse(result.isSuccess());
        assertEquals("only", result.error());
        assertEquals(1, calls[0]);
        assertTrue(pauses.isEmpty());
    }

    @Test
    public void interruptedWaitStopsRetryingAndPreservesTheInterrupt() {
        int[] calls = {0};

        ProbeResult result = BootProbeRetry.probe(() -> {
            calls[0]++;
            return failure("first");
        }, 3, attempt -> {
            throw new InterruptedException("stop");
        });

        assertFalse(result.isSuccess());
        assertEquals("first", result.error());
        assertEquals(1, calls[0]);
        assertTrue(Thread.currentThread().isInterrupted());
    }

    private static ProbeResult success() {
        return ProbeResult.success(new WledDevice("10.0.0.1", null));
    }

    private static ProbeResult failure(String detail) {
        return ProbeResult.failure(ProbeError.CONNECT_FAILURE, detail, 0L);
    }
}
