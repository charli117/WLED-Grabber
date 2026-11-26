package com.abrenoch.wledgrabber.common.capture;

import com.abrenoch.wledgrabber.common.network.ps5.Ps5Status;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CaptureSourceCoordinatorTest {

    @Test
    public void startupChoosesPs5WheneverEnabledPairedAndReady() {
        assertEquals(CaptureSourceCoordinator.Source.PS5,
                CaptureSourceCoordinator.chooseStartupSource(
                        true, true, Ps5Status.READY, true));
        assertEquals(CaptureSourceCoordinator.Source.PS5,
                CaptureSourceCoordinator.chooseStartupSource(
                        true, true, Ps5Status.READY, false));
    }

    @Test
    public void startupFallsBackToLocalProjectionWhenPs5DisabledUnpairedOrStandby() {
        assertEquals(CaptureSourceCoordinator.Source.LOCAL_PROJECTION,
                CaptureSourceCoordinator.chooseStartupSource(
                        false, true, Ps5Status.READY, true));
        assertEquals(CaptureSourceCoordinator.Source.LOCAL_PROJECTION,
                CaptureSourceCoordinator.chooseStartupSource(
                        true, false, Ps5Status.READY, true));
        assertEquals(CaptureSourceCoordinator.Source.LOCAL_PROJECTION,
                CaptureSourceCoordinator.chooseStartupSource(
                        true, true, Ps5Status.STANDBY, true));
        assertEquals(CaptureSourceCoordinator.Source.LOCAL_PROJECTION,
                CaptureSourceCoordinator.chooseStartupSource(
                        true, true, Ps5Status.UNREACHABLE, true));
        assertEquals(CaptureSourceCoordinator.Source.NONE,
                CaptureSourceCoordinator.chooseStartupSource(
                        true, true, Ps5Status.STANDBY, false));
    }

    @Test
    public void localProjectionAutoUpgradesToPs5WhenPs5BecomesReadyAndSuppressesLocalFrames() {
        CaptureSourceCoordinator coordinator = new CaptureSourceCoordinator(true, true, 10_000L);
        coordinator.activateInitialLocalProjection();

        assertEquals(CaptureSourceCoordinator.Source.LOCAL_PROJECTION, coordinator.activeSource());
        assertTrue(coordinator.allowLocalProjectionFrame());
        assertTrue(coordinator.shouldProbePs5(1_000L));

        assertEquals(CaptureSourceCoordinator.Action.NO_CHANGE,
                coordinator.onPs5ProbeResult(Ps5Status.STANDBY, 1_000L));
        assertEquals(CaptureSourceCoordinator.Action.ACTIVATE_PS5,
                coordinator.onPs5ProbeResult(Ps5Status.READY, 6_000L));

        coordinator.onPs5ActivationResult(true, 6_000L);
        assertEquals(CaptureSourceCoordinator.Source.PS5, coordinator.activeSource());
        assertFalse(coordinator.allowLocalProjectionFrame());
        assertFalse(coordinator.shouldProbePs5(7_000L));
    }

    @Test
    public void ps5StreamDisconnectFallsBackToLocalProjectionWithCooldownOrStopsWhenPs5Only() {
        CaptureSourceCoordinator hybrid = new CaptureSourceCoordinator(true, true, 10_000L);
        hybrid.activateInitialLocalProjection();
        hybrid.onPs5ActivationResult(true, 1_000L);
        assertEquals(CaptureSourceCoordinator.Source.PS5, hybrid.activeSource());

        assertEquals(CaptureSourceCoordinator.Action.FALLBACK_TO_LOCAL_PROJECTION,
                hybrid.onPs5StreamEnded(5_000L));
        assertEquals(CaptureSourceCoordinator.Source.LOCAL_PROJECTION, hybrid.activeSource());
        assertTrue(hybrid.allowLocalProjectionFrame());

        // Cooldown prevents thrashing immediately after disconnect
        assertFalse(hybrid.shouldProbePs5(10_000L));
        assertEquals(CaptureSourceCoordinator.Action.NO_CHANGE,
                hybrid.onPs5ProbeResult(Ps5Status.READY, 10_000L));

        // Once cooldown expires, PS5 is automatically re-activated when ready again
        assertTrue(hybrid.shouldProbePs5(15_000L));
        assertEquals(CaptureSourceCoordinator.Action.ACTIVATE_PS5,
                hybrid.onPs5ProbeResult(Ps5Status.READY, 15_000L));

        // PS5-only mode (no MediaProjection token) stops session cleanly on PS5 disconnect
        CaptureSourceCoordinator ps5Only = new CaptureSourceCoordinator(true, false, 10_000L);
        ps5Only.activateInitialPs5(1_000L);
        assertEquals(CaptureSourceCoordinator.Source.PS5, ps5Only.activeSource());
        assertEquals(CaptureSourceCoordinator.Action.STOP_SESSION,
                ps5Only.onPs5StreamEnded(5_000L));
        assertEquals(CaptureSourceCoordinator.Source.NONE, ps5Only.activeSource());
    }

    @Test
    public void captureSessionSupportsExternalSourceActivationInStartingState() {
        CaptureSession session = new CaptureSession();
        assertTrue(session.beginStart());
        assertTrue(session.validationPassed());
        assertTrue(session.onConsentResult(true));
        assertTrue(session.onServiceForegrounded());
        assertTrue(session.activateExternalSource(true));
        assertEquals(CaptureSession.State.CAPTURING, session.state());
        assertTrue(session.beginStop());
        assertTrue(session.stopCompleted());
        assertEquals(CaptureSession.State.RELEASED, session.state());
    }

    @Test
    public void hybridServerShutdownWaitsForPs5ToGoOfflineBeforeReActivating() {
        CaptureSourceCoordinator hybrid = new CaptureSourceCoordinator(true, true, 5_000L);
        hybrid.activateInitialLocalProjection();
        hybrid.onPs5ActivationResult(true, 1_000L);
        assertEquals(CaptureSourceCoordinator.Source.PS5, hybrid.activeSource());

        // PS5 kicks Remote Play with "Server shutting down" -> immediately falls back to TV
        assertEquals(CaptureSourceCoordinator.Action.FALLBACK_TO_LOCAL_PROJECTION,
                hybrid.onPs5StreamEnded(2_000L, true));
        assertEquals(CaptureSourceCoordinator.Source.LOCAL_PROJECTION, hybrid.activeSource());
        assertTrue(hybrid.allowLocalProjectionFrame());

        // While PS5 remains READY (controller takeover), do NOT re-activate PS5
        assertTrue(hybrid.shouldProbePs5(7_000L));
        assertEquals(CaptureSourceCoordinator.Action.NO_CHANGE,
                hybrid.onPs5ProbeResult(Ps5Status.READY, 7_000L));
        assertEquals(CaptureSourceCoordinator.Source.LOCAL_PROJECTION, hybrid.activeSource());

        // Once PS5 actually enters standby, guard clears so next wake re-activates PS5
        assertEquals(CaptureSourceCoordinator.Action.NO_CHANGE,
                hybrid.onPs5ProbeResult(Ps5Status.STANDBY, 12_000L));
        assertEquals(CaptureSourceCoordinator.Action.ACTIVATE_PS5,
                hybrid.onPs5ProbeResult(Ps5Status.READY, 17_000L));
    }
}
