package com.abrenoch.wledgrabber.common.startup;

import android.content.Context;
import android.content.Intent;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.AndroidJUnit4;

import com.abrenoch.wledgrabber.common.WledScreenService;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * Public service boundary: an idle stop request must not be treated as a user
 * stop that suppresses automatic starts. The running-stop and successful-start
 * branches need a real projection session and remain device-verification gaps.
 */
@RunWith(AndroidJUnit4.class)
public class ServiceSuppressionInstrumentedTest {
    private Context context;
    private StartupAccess access;

    @Before
    public void isolateTestApplication() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.abrenoch.wledgrabber.common.test", context.getPackageName());
        context.stopService(new Intent(context, WledScreenService.class));
        access = new StartupAccess(context);
        access.clearAutomaticStartSuppression();
    }

    @After
    public void clearSuppression() {
        access.clearAutomaticStartSuppression();
    }

    @Test
    public void idleStopDoesNotSuppressAutomaticStarts() {
        Intent stop = new Intent(context, WledScreenService.class);
        stop.setAction(WledScreenService.ACTION_EXIT);
        context.startService(stop);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();

        assertFalse(new StartupAccess(context).automaticStartSuppressedThisBoot());
    }
}
