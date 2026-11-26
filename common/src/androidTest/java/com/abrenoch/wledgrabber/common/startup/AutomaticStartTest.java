package com.abrenoch.wledgrabber.common.startup;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.AndroidJUnit4;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Public launch boundary for the automatic triggers outside BOOT_COMPLETED.
 * Explicit state drives the decision; no system grant, consent dialog or real
 * background-launch policy is replaced by this test.
 */
@RunWith(AndroidJUnit4.class)
public class AutomaticStartTest {
    private final List<Intent> launches = new ArrayList<>();
    private Context context;
    private StartupPolicy allGrants;

    @Before
    public void isolateLaunchBoundary() {
        AutomaticStart.clearAttemptHoldForTest();
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.abrenoch.wledgrabber.common.test", target.getPackageName());
        context = new ContextWrapper(target) {
            @Override public void startActivity(Intent intent) {
                launches.add(intent);
            }
        };
        allGrants = new StartupPolicy(29, true, true, true, true);
    }

    @Test
    public void everyConditionHoldingLaunchesTheSharedCaptureGate() {
        assertTrue(AutomaticStart.request(context, allGrants, true, true, true, false, false));

        assertEquals(1, launches.size());
        Intent launch = launches.get(0);
        assertEquals(StartCaptureActivity.class.getName(), launch.getComponent().getClassName());
        assertTrue(launch.getBooleanExtra(StartCaptureActivity.EXTRA_AUTO_START, false));
        assertTrue((launch.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
        assertTrue((launch.getFlags() & Intent.FLAG_ACTIVITY_SINGLE_TOP) != 0);
        assertFalse("a launched gate holds the next automatic trigger",
                AutomaticStart.request(context, allGrants, true, true, true, false, false));

        AutomaticStart.releaseAutomaticAttempt(launch.getLongExtra(AutomaticStart.EXTRA_HOLD_ID, 0L));
        assertTrue(AutomaticStart.request(context, allGrants, true, true, true, false, false));
    }

    @Test
    public void staleReleaseDoesNotClearANewerHold() {
        long first = AutomaticStart.holdAutomaticAttempt();
        AutomaticStart.clearAttemptHoldForTest();
        long second = AutomaticStart.holdAutomaticAttempt();

        AutomaticStart.releaseAutomaticAttempt(first);
        assertFalse("a stale gate finish must not unlock the newer attempt",
                AutomaticStart.request(context, allGrants, true, true, true, false, false));
        assertTrue(launches.isEmpty());

        AutomaticStart.releaseAutomaticAttempt(second);
        assertTrue(AutomaticStart.request(context, allGrants, true, true, true, false, false));
    }

    @Test
    public void anyMissingConditionNeverLaunches() {
        assertFalse(AutomaticStart.request(context, allGrants, false, true, true, false, false));
        assertFalse(AutomaticStart.request(context, allGrants, true, false, true, false, false));
        assertFalse(AutomaticStart.request(context, allGrants, true, true, false, false, false));
        assertFalse(AutomaticStart.request(context, allGrants, true, true, true, true, false));
        assertFalse(AutomaticStart.request(context, allGrants, true, true, true, false, true));
        assertFalse(AutomaticStart.request(context,
                new StartupPolicy(33, true, true, true, true),
                true, true, true, false, false));
        assertTrue(launches.isEmpty());
    }

    @Test
    public void refusedBackgroundLaunchIsReportedWithoutCrashing() {
        Context refusing = new ContextWrapper(context) {
            @Override public void startActivity(Intent intent) {
                throw new SecurityException("vendor restriction");
            }
        };
        assertFalse(AutomaticStart.request(refusing, allGrants, true, true, true, false, false));
    }

    @Test
    public void bootAttemptHoldBlocksOtherAutomaticTriggers() {
        AutomaticStart.holdAutomaticAttempt();
        assertFalse(AutomaticStart.request(context, allGrants, true, true, true, false, false));
        assertTrue(launches.isEmpty());

        AutomaticStart.clearAttemptHoldForTest();
        assertTrue(AutomaticStart.request(context, allGrants, true, true, true, false, false));
    }

    @Test
    public void screenOnRequestsAnAutomaticStartAndOtherSignalsDoNot() {
        final int[] requests = {0};
        ScreenOnAutoStartReceiver receiver = new ScreenOnAutoStartReceiver(context -> {
            requests[0]++;
            return true;
        });

        receiver.onReceive(context, new Intent(Intent.ACTION_SCREEN_ON));
        receiver.onReceive(context, new Intent(Intent.ACTION_SCREEN_OFF));
        receiver.onReceive(context, new Intent(Intent.ACTION_BOOT_COMPLETED));
        receiver.onReceive(context, null);

        assertEquals(1, requests[0]);
    }
}
