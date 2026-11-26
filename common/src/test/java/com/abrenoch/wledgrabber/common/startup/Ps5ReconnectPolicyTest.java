package com.abrenoch.wledgrabber.common.startup;

import com.abrenoch.wledgrabber.common.network.ps5.Ps5Status;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5StreamSession;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class Ps5ReconnectPolicyTest {

    @Test
    public void canAutoActivateRequiresEveryUserRuntimeAndSafetyGate() {
        assertTrue(Ps5ReconnectPolicy.canAutoActivatePs5(
                true, true, true, true, true, true, true,
                false, false, false, false));

        assertFalse("boot disabled", Ps5ReconnectPolicy.canAutoActivatePs5(
                false, true, true, true, true, true, true,
                false, false, false, false));
        assertFalse("setup incomplete", Ps5ReconnectPolicy.canAutoActivatePs5(
                true, false, true, true, true, true, true,
                false, false, false, false));
        assertFalse("config not ready", Ps5ReconnectPolicy.canAutoActivatePs5(
                true, true, false, true, true, true, true,
                false, false, false, false));
        assertFalse("ps5 disabled", Ps5ReconnectPolicy.canAutoActivatePs5(
                true, true, true, false, true, true, true,
                false, false, false, false));
        assertFalse("ps5 unpaired", Ps5ReconnectPolicy.canAutoActivatePs5(
                true, true, true, true, false, true, true,
                false, false, false, false));
        assertFalse("missing WLED start confirmation", Ps5ReconnectPolicy.canAutoActivatePs5(
                true, true, true, true, true, false, true,
                false, false, false, false));
        assertFalse("display asleep", Ps5ReconnectPolicy.canAutoActivatePs5(
                true, true, true, true, true, true, false,
                false, false, false, false));
        assertFalse("capture already running", Ps5ReconnectPolicy.canAutoActivatePs5(
                true, true, true, true, true, true, true,
                true, false, false, false));
        assertFalse("output owned by test pattern/calibration", Ps5ReconnectPolicy.canAutoActivatePs5(
                true, true, true, true, true, true, true,
                false, true, false, false));
        assertFalse("automatic start attempt held", Ps5ReconnectPolicy.canAutoActivatePs5(
                true, true, true, true, true, true, true,
                false, false, true, false));
        assertFalse("user manually stopped capture this boot", Ps5ReconnectPolicy.canAutoActivatePs5(
                true, true, true, true, true, true, true,
                false, false, false, true));
    }

    @Test
    public void packageReplacedTriggerOnlyFiresForOwnReplaceActionWhileDisplayAwake() {
        assertTrue(Ps5ReconnectPolicy.shouldHandlePackageReplaced(
                "android.intent.action.MY_PACKAGE_REPLACED", true));
        assertFalse(Ps5ReconnectPolicy.shouldHandlePackageReplaced(
                "android.intent.action.MY_PACKAGE_REPLACED", false));
        assertFalse(Ps5ReconnectPolicy.shouldHandlePackageReplaced(
                "android.intent.action.BOOT_COMPLETED", true));
        assertFalse(Ps5ReconnectPolicy.shouldHandlePackageReplaced(null, true));
    }

    @Test
    public void idleProbesUseFixedCadenceAndFailuresBackOffExponentiallyWithCap() {
        Ps5ReconnectPolicy policy = new Ps5ReconnectPolicy(5_000L, 10_000L, 30_000L);

        assertTrue(policy.shouldProbeNow(1_000L));
        assertEquals(0L, policy.delayUntilNextProbeMs(1_000L));

        // Idle probe (PS5 standby/unreachable) schedules steady 5s interval
        policy.recordProbeIdle(1_000L);
        assertFalse(policy.shouldProbeNow(5_999L));
        assertEquals(1L, policy.delayUntilNextProbeMs(5_999L));
        assertTrue(policy.shouldProbeNow(6_000L));

        // Failure 1 -> 10s backoff
        policy.recordSessionFailed(10_000L);
        assertEquals(10_000L, policy.delayUntilNextProbeMs(10_000L));
        assertFalse(policy.shouldProbeNow(19_999L));
        assertTrue(policy.shouldProbeNow(20_000L));

        // Failure 2 -> 20s backoff
        policy.recordSessionFailed(20_000L);
        assertEquals(20_000L, policy.delayUntilNextProbeMs(20_000L));
        assertFalse(policy.shouldProbeNow(39_999L));
        assertTrue(policy.shouldProbeNow(40_000L));

        // Failure 3 -> capped at 30s
        policy.recordSessionFailed(40_000L);
        assertEquals(30_000L, policy.delayUntilNextProbeMs(40_000L));
        assertFalse(policy.shouldProbeNow(69_999L));
        assertTrue(policy.shouldProbeNow(70_000L));

        // Clean disconnect resets failure escalation to a single initial cooldown
        policy.recordSessionEndedCleanly(70_000L);
        assertEquals(10_000L, policy.delayUntilNextProbeMs(70_000L));
        assertTrue(policy.shouldProbeNow(80_000L));

        // Explicit wake / package replace resets backoff immediately
        policy.recordSessionFailed(80_000L);
        policy.resetBackoff();
        assertTrue(policy.shouldProbeNow(80_001L));
        assertEquals(0L, policy.delayUntilNextProbeMs(80_001L));
    }

    @Test
    public void activationDispatchAppliesCooldownAndActiveSessionClearsFailures() {
        Ps5ReconnectPolicy policy = new Ps5ReconnectPolicy(5_000L, 10_000L, 30_000L);
        policy.recordSessionFailed(1_000L);
        policy.recordSessionFailed(11_000L);
        policy.recordSessionActive();

        // After active session, dispatch applies initial cooldown and next failure restarts from 10s
        policy.recordActivationDispatched(20_000L);
        assertEquals(10_000L, policy.delayUntilNextProbeMs(20_000L));
        policy.recordSessionFailed(30_000L);
        assertEquals(10_000L, policy.delayUntilNextProbeMs(30_000L));
    }

    @Test
    public void serverShutdownWhilePs5StaysReadyPausesReconnectToAvoidKickingController() {
        assertTrue(Ps5StreamSession.isServerShutdownReason(
                "PS5 disconnected: Server shutting down"));
        assertFalse(Ps5StreamSession.isServerShutdownReason("PS5 closed control channel"));
        assertFalse(Ps5StreamSession.isServerShutdownReason(null));

        Ps5ReconnectPolicy policy = new Ps5ReconnectPolicy(5_000L, 10_000L, 30_000L);
        policy.recordServerShutdown(1_000L);
        assertTrue(policy.isAwaitingOfflineAfterShutdown());

        // PS5 stays READY (local DualSense took over same account): never steal controller back
        assertEquals(Ps5ReconnectPolicy.ProbeDecision.WAIT,
                policy.onPs5ProbeResult(Ps5Status.READY, 6_000L));
        assertTrue(policy.isAwaitingOfflineAfterShutdown());
        assertEquals(Ps5ReconnectPolicy.ProbeDecision.WAIT,
                policy.onPs5ProbeResult(Ps5Status.READY, 11_000L));
        assertTrue(policy.isAwaitingOfflineAfterShutdown());
    }

    @Test
    public void takeoverGuardClearsAfterRealPs5OfflineAndReenablesAutoReconnect() {
        Ps5ReconnectPolicy policy = new Ps5ReconnectPolicy(5_000L, 10_000L, 30_000L);
        policy.recordServerShutdown(1_000L);

        // PS5 actually enters standby / turns off
        assertEquals(Ps5ReconnectPolicy.ProbeDecision.FALLBACK_TO_LOCAL_TV,
                policy.onPs5ProbeResult(Ps5Status.STANDBY, 6_000L));
        assertFalse(policy.isAwaitingOfflineAfterShutdown());

        // While PS5 remains standby, stay quiet (don't keep re-triggering fallback)
        assertEquals(Ps5ReconnectPolicy.ProbeDecision.WAIT,
                policy.onPs5ProbeResult(Ps5Status.STANDBY, 11_000L));

        // When PS5 boots back up to READY, auto-reconnect resumes normally
        assertEquals(Ps5ReconnectPolicy.ProbeDecision.ACTIVATE_PS5,
                policy.onPs5ProbeResult(Ps5Status.READY, 16_000L));
    }

    @Test
    public void nonShutdownDisconnectStillAutoReconnectsWhenPs5IsReadyAndFallsBackWhenOffline() {
        Ps5ReconnectPolicy blip = new Ps5ReconnectPolicy(5_000L, 10_000L, 30_000L);
        blip.recordSessionEndedCleanly(1_000L);
        assertFalse(blip.isAwaitingOfflineAfterShutdown());
        assertEquals(Ps5ReconnectPolicy.ProbeDecision.ACTIVATE_PS5,
                blip.onPs5ProbeResult(Ps5Status.READY, 11_000L));

        // Abrupt power loss (non-shutdown error, then PS5 unreachable) falls back to TV once
        Ps5ReconnectPolicy powerCut = new Ps5ReconnectPolicy(5_000L, 10_000L, 30_000L);
        powerCut.recordSessionEndedCleanly(1_000L);
        assertEquals(Ps5ReconnectPolicy.ProbeDecision.FALLBACK_TO_LOCAL_TV,
                powerCut.onPs5ProbeResult(Ps5Status.UNREACHABLE, 11_000L));
        assertEquals(Ps5ReconnectPolicy.ProbeDecision.WAIT,
                powerCut.onPs5ProbeResult(Ps5Status.UNREACHABLE, 16_000L));
    }

    @Test
    public void delayedPs5PowerOffFallsBackToTvOnceOfflineAndHonorsManualOrSleepStop() {
        Ps5ReconnectPolicy policy = new Ps5ReconnectPolicy(5_000L, 10_000L, 30_000L);
        policy.recordServerShutdown(1_000L);

        // First probe while PS5 is still shutting down sees READY -> stays quiet
        assertEquals(Ps5ReconnectPolicy.ProbeDecision.WAIT,
                policy.onPs5ProbeResult(Ps5Status.READY, 6_000L));
        // Second probe sees UNREACHABLE -> PS5 finished powering off -> switch to TV capture
        assertEquals(Ps5ReconnectPolicy.ProbeDecision.FALLBACK_TO_LOCAL_TV,
                policy.onPs5ProbeResult(Ps5Status.UNREACHABLE, 11_000L));
        // Only triggers TV fallback once while PS5 stays off
        assertEquals(Ps5ReconnectPolicy.ProbeDecision.WAIT,
                policy.onPs5ProbeResult(Ps5Status.UNREACHABLE, 16_000L));

        // If user or display sleep stopped the session, policy never triggers TV fallback
        policy.recordServerShutdown(20_000L);
        policy.clearPendingTransitions();
        assertFalse(policy.isAwaitingOfflineAfterShutdown());
        assertEquals(Ps5ReconnectPolicy.ProbeDecision.WAIT,
                policy.onPs5ProbeResult(Ps5Status.STANDBY, 25_000L));
    }
}
