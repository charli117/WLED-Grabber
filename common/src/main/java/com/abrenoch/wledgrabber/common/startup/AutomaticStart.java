package com.abrenoch.wledgrabber.common.startup;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

/**
 * Shared Android entry for automatic capture starts outside {@code BOOT_COMPLETED}:
 * opening the TV app, waking the display and finishing setup. It reuses the same
 * user choice, setup/configuration evidence and platform grants as the boot path,
 * and leaves the one-time WLED addressing confirmation and the system consent
 * request to {@link StartCaptureActivity}. A user stop in this boot keeps all
 * automatic starts off until the next real boot.
 */
public final class AutomaticStart {
    /** Intent/Bundle key carrying the gate hold's ownership id (not a consent token). */
    public static final String EXTRA_HOLD_ID = "attempt_hold_id";
    // Covers the boot probe's worst-case retry budget (3 x 3 s deadline + 2 x 2 s
    // wait) plus Activity startup and the consent round-trip.
    private static final long ATTEMPT_HOLD_MS = 25_000L;
    private static final AttemptHold ATTEMPT_HOLD = new AttemptHold(SystemClock::elapsedRealtime);

    private AutomaticStart() {
    }

    /**
     * The boot path holds the automatic gate while {@code BootActivity} probes
     * and waits for consent. Foreground/wake triggers skip during that window
     * instead of starting a second probe/consent flow. Returns the ownership id
     * the gate activity must present to release the hold early.
     */
    public static long holdAutomaticAttempt() {
        return ATTEMPT_HOLD.hold(ATTEMPT_HOLD_MS);
    }

    /**
     * Releases an attempt hold early once its gate activity finishes. Only the
     * current owner's id clears the gate, so a stale instance finishing late
     * cannot unlock a newer attempt; 0 (a manual entry) is a no-op.
     */
    public static void releaseAutomaticAttempt(long holdId) {
        ATTEMPT_HOLD.release(holdId);
    }

    static void clearAttemptHoldForTest() {
        ATTEMPT_HOLD.clear();
    }

    static boolean isAttemptHeld() {
        return ATTEMPT_HOLD.held();
    }

    private static boolean attemptHeld() {
        return isAttemptHeld();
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
        // Hold the gate until this instance finishes (or the timeout fires) so
        // another automatic trigger cannot stack a second consent flow. The id
        // travels with the intent so the gate can release its own hold later.
        long holdId = holdAutomaticAttempt();
        Intent intent = new Intent(context, StartCaptureActivity.class)
                .putExtra(StartCaptureActivity.EXTRA_AUTO_START, true)
                .putExtra(EXTRA_HOLD_ID, holdId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            context.startActivity(intent);
            return true;
        } catch (RuntimeException denied) {
            // Vendor background-launch restrictions are not a reason to crash the caller.
            releaseAutomaticAttempt(holdId);
            return false;
        }
    }
}
