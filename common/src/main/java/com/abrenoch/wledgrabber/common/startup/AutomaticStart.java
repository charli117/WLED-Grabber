package com.abrenoch.wledgrabber.common.startup;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Shared Android entry for automatic capture starts outside {@code BOOT_COMPLETED}:
 * opening the TV app, waking the display and finishing setup. It reuses the same
 * user choice, setup/configuration evidence and platform grants as the boot path,
 * and leaves the one-time WLED addressing confirmation and the system consent
 * request to {@link StartCaptureActivity}. A user stop in this boot keeps all
 * automatic starts off until the next real boot.
 */
public final class AutomaticStart {
    // Covers the boot probe's worst-case retry budget (3 x 3 s deadline + 2 x 2 s
    // wait) plus Activity startup and the consent round-trip.
    private static final long ATTEMPT_HOLD_MS = 25_000L;
    private static final AtomicLong attemptHoldUntil = new AtomicLong(0);

    private AutomaticStart() {
    }

    /**
     * The boot path holds the automatic gate while {@code BootActivity} probes
     * and waits for consent. Foreground/wake triggers skip during that window
     * instead of starting a second probe/consent flow.
     */
    public static void holdAutomaticAttempt() {
        attemptHoldUntil.set(SystemClock.elapsedRealtime() + ATTEMPT_HOLD_MS);
    }

    /** Releases an attempt hold early once its gate activity finishes. */
    public static void releaseAutomaticAttempt() {
        attemptHoldUntil.set(0);
    }

    static void clearAttemptHoldForTest() {
        attemptHoldUntil.set(0);
    }

    private static boolean attemptHeld() {
        return SystemClock.elapsedRealtime() < attemptHoldUntil.get();
    }

    /** Reads live state and requests an automatic start when every condition holds. */
    public static boolean request(Context context) {
        if (context == null) {
            return false;
        }
        StartupAccess access = new StartupAccess(context);
        return request(context, access.status(), access.bootEnabled(), access.hasCompletedSetup(),
                access.configurationReady(), access.captureServiceRunning(),
                access.automaticStartSuppressedThisBoot());
    }

    /** Explicit-state boundary used by instrumentation tests and by {@link #request(Context)}. */
    static boolean request(Context context, StartupPolicy policy, boolean enabled,
                           boolean setupComplete, boolean configurationReady,
                           boolean captureRunning, boolean stoppedByUserThisBoot) {
        if (policy == null || attemptHeld() || !policy.automaticStartAllowed(enabled,
                setupComplete, configurationReady, captureRunning, stoppedByUserThisBoot)) {
            return false;
        }
        Intent intent = new Intent(context, StartCaptureActivity.class)
                .putExtra(StartCaptureActivity.EXTRA_AUTO_START, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            context.startActivity(intent);
            // Hold the gate until this instance finishes (or the timeout fires) so
            // another automatic trigger cannot stack a second consent flow.
            holdAutomaticAttempt();
            return true;
        } catch (RuntimeException denied) {
            // Vendor background-launch restrictions are not a reason to crash the caller.
            return false;
        }
    }
}
