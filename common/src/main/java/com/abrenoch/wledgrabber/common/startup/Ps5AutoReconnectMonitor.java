package com.abrenoch.wledgrabber.common.startup;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.util.Log;

import androidx.core.content.ContextCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.abrenoch.wledgrabber.common.BootActivity;
import com.abrenoch.wledgrabber.common.WledScreenService;
import com.abrenoch.wledgrabber.common.capture.CaptureSourceCoordinator;
import com.abrenoch.wledgrabber.common.capture.OutputOwner;
import com.abrenoch.wledgrabber.common.capture.OutputSessionCoordinator;
import com.abrenoch.wledgrabber.common.capture.ScreenOffReceiver;
import com.abrenoch.wledgrabber.common.led.ConfigSnapshot;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5ConsoleEndpoint;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5ConsoleResolver;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5PairingRecord;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5PairingStore;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5Status;
import com.abrenoch.wledgrabber.common.network.wled.DeviceEndpoint;
import com.abrenoch.wledgrabber.common.network.wled.DeviceReadiness;
import com.abrenoch.wledgrabber.common.network.wled.ProbeResult;
import com.abrenoch.wledgrabber.common.network.wled.ReadyDevice;
import com.abrenoch.wledgrabber.common.network.wled.StartConfirmation;
import com.abrenoch.wledgrabber.common.network.wled.WledHttpClient;
import com.abrenoch.wledgrabber.common.util.ConfigRepository;
import com.abrenoch.wledgrabber.common.util.ConfigValidator;
import com.abrenoch.wledgrabber.common.util.Preferences;
import com.abrenoch.wledgrabber.common.util.PreferencesConfigStorage;
import com.abrenoch.wledgrabber.common.util.ValidationResult;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Process-lifetime LAN PS5 availability monitor for TV hosts.
 *
 * <p>When the display is awake, capture is idle, automatic start is enabled and
 * not suppressed by a user stop, and PS5 capture is enabled and paired, this
 * monitor probes PS5 UDP 9302 on a bounded schedule. Once PS5 reports
 * {@link Ps5Status#READY}, it performs a fresh WLED {@link DeviceReadiness}
 * verification against stored {@link StartConfirmation} and starts
 * {@link WledScreenService} directly in PS5 mode without popping an Activity
 * over HDMI inputs. Pauses completely while the display is asleep.</p>
 */
public final class Ps5AutoReconnectMonitor {
    private static final String TAG = "Ps5AutoReconnect";
    private static final long INITIAL_PASSIVE_DELAY_MS = 3_000L;
    private static final long SCREEN_ON_SETTLE_DELAY_MS = 1_500L;
    private static final long REINSTALL_WLED_RETRY_DELAY_MS = 1_500L;

    private static volatile Ps5AutoReconnectMonitor instance;

    private final Context appContext;
    private final Ps5ReconnectPolicy policy = new Ps5ReconnectPolicy();
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final Object scheduleLock = new Object();
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "ps5-auto-reconnect");
        thread.setDaemon(true);
        return thread;
    });

    private ScheduledFuture<?> scheduledCheck;
    private volatile boolean serviceReportedRunning;

    private final BroadcastReceiver powerReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) {
                return;
            }
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action) || Intent.ACTION_SHUTDOWN.equals(action)) {
                policy.clearPendingTransitions();
                cancelScheduled();
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                policy.resetBackoff();
                scheduleNext(SCREEN_ON_SETTLE_DELAY_MS);
            }
        }
    };

    private final BroadcastReceiver serviceStatusReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) {
                return;
            }
            boolean running = intent.getBooleanExtra(WledScreenService.BROADCAST_TAG, false);
            String error = intent.getStringExtra(WledScreenService.BROADCAST_ERROR);
            String source = intent.getStringExtra(WledScreenService.BROADCAST_ACTIVE_SOURCE);
            boolean serverShutdown = intent.getBooleanExtra(
                    WledScreenService.BROADCAST_PS5_SERVER_SHUTDOWN, false);
            boolean wasRunning = serviceReportedRunning;
            serviceReportedRunning = running;

            if (running) {
                if (wasRunning && error == null) {
                    policy.recordSessionActive();
                }
                if (error == null && CaptureSourceCoordinator.Source.PS5.name().equals(source)) {
                    cancelScheduled();
                }
                return;
            }

            if (!ScreenOffReceiver.isAwake(appContext)
                    || new StartupAccess(appContext).automaticStartSuppressedThisBoot()) {
                policy.clearPendingTransitions();
                cancelScheduled();
                return;
            }

            long now = System.currentTimeMillis();
            if (error != null && !error.isEmpty()) {
                policy.recordSessionFailed(now);
            } else if (serverShutdown) {
                policy.recordServerShutdown(now);
                Log.i(TAG, "PS5 server ended stream; holding PS5 reconnect while console remains READY");
            } else if (wasRunning) {
                policy.recordSessionEndedCleanly(now);
            }
            scheduleNext(Math.max(500L, policy.delayUntilNextProbeMs(now)));
        }
    };

    private Ps5AutoReconnectMonitor(Context appContext) {
        this.appContext = appContext;
    }

    public static Ps5AutoReconnectMonitor get(Context context) {
        Ps5AutoReconnectMonitor current = instance;
        if (current == null) {
            synchronized (Ps5AutoReconnectMonitor.class) {
                current = instance;
                if (current == null) {
                    current = new Ps5AutoReconnectMonitor(context.getApplicationContext());
                    instance = current;
                }
            }
        }
        return current;
    }

    /** Idempotent process-lifetime activation called from {@code TvWledGrabberApp.onCreate()}. */
    public void start() {
        if (!started.compareAndSet(false, true)) {
            return;
        }
        IntentFilter powerFilter = new IntentFilter();
        powerFilter.addAction(Intent.ACTION_SCREEN_OFF);
        powerFilter.addAction(Intent.ACTION_SHUTDOWN);
        powerFilter.addAction(Intent.ACTION_SCREEN_ON);
        ContextCompat.registerReceiver(appContext, powerReceiver, powerFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED);
        LocalBroadcastManager.getInstance(appContext).registerReceiver(
                serviceStatusReceiver, new IntentFilter(WledScreenService.BROADCAST_FILTER));
        if (ScreenOffReceiver.isAwake(appContext)) {
            scheduleNext(INITIAL_PASSIVE_DELAY_MS);
        }
    }

    /**
     * Immediate activation entry triggered after an in-place APK reinstall/update
     * ({@code ACTION_MY_PACKAGE_REPLACED}). Finishes {@code pendingResult} once the
     * initial probe + dispatch completes so Android keeps the process alive long
     * enough to hand off to {@link WledScreenService}.
     */
    public void onPackageReplaced(BroadcastReceiver.PendingResult pendingResult) {
        start();
        policy.resetBackoff();
        cancelScheduled();
        executor.execute(() -> {
            try {
                checkOnce(true);
            } finally {
                finishQuietly(pendingResult);
            }
        });
    }

    /** Clears any takeover guard/backoff after pairing or PS5 config changes. */
    public void resetAfterPairingChange() {
        policy.resetBackoff();
        if (started.get() && ScreenOffReceiver.isAwake(appContext)) {
            scheduleNext(500L);
        }
    }

    private void scheduleNext(long delayMs) {
        synchronized (scheduleLock) {
            if (scheduledCheck != null) {
                scheduledCheck.cancel(false);
            }
            scheduledCheck = executor.schedule(() -> checkOnce(false),
                    Math.max(0L, delayMs), TimeUnit.MILLISECONDS);
        }
    }

    private void cancelScheduled() {
        synchronized (scheduleLock) {
            if (scheduledCheck != null) {
                scheduledCheck.cancel(false);
                scheduledCheck = null;
            }
        }
    }

    private void checkOnce(boolean packageReplacedFallback) {
        if (!ScreenOffReceiver.isAwake(appContext)) {
            cancelScheduled();
            return;
        }

        StartupAccess access = new StartupAccess(appContext);
        boolean bootEnabled = access.bootEnabled();
        boolean setupComplete = access.hasCompletedSetup();
        boolean suppressed = access.automaticStartSuppressedThisBoot();
        boolean running = access.captureServiceRunning();
        if (running) {
            serviceReportedRunning = true;
            return;
        }

        ConfigRepository repository = new ConfigRepository(
                new PreferencesConfigStorage(new Preferences(appContext)), new ConfigValidator());
        ValidationResult<ConfigSnapshot> loaded = repository.load();
        ConfigSnapshot snapshot = loaded.isValid() ? loaded.value() : null;
        boolean configReady = snapshot != null
                && new ConfigValidator().validateForStart(snapshot).isValid();

        boolean ps5Enabled = configReady && snapshot.capture().ps5Enabled();
        Ps5PairingRecord pairing = ps5Enabled
                ? Ps5ConsoleEndpoint.loadPaired(Ps5PairingStore.fromContext(appContext),
                        snapshot.capture().ps5Host())
                : null;
        StartConfirmation confirmation = new StartConfirmationStore(appContext).load();
        boolean outputOwnedByOther = OutputSessionCoordinator.get().owner() != OutputOwner.NONE;
        boolean attemptHeld = AutomaticStart.isAttemptHeld();

        if (packageReplacedFallback && (!ps5Enabled || pairing == null)) {
            // Non-PS5 TV installation updated: reuse the standard automatic-start gate.
            AutomaticStart.request(appContext);
            return;
        }

        boolean allowed = Ps5ReconnectPolicy.canAutoActivatePs5(
                bootEnabled, setupComplete, configReady, ps5Enabled, pairing != null,
                confirmation != null, true, false, outputOwnedByOther, attemptHeld, suppressed);
        if (!allowed) {
            // If only temporarily blocked by an active attempt hold or test pattern,
            // keep checking while the display stays awake.
            if (!suppressed && bootEnabled && setupComplete && configReady
                    && ps5Enabled && pairing != null && confirmation != null
                    && (outputOwnedByOther || attemptHeld)) {
                scheduleNext(Ps5ReconnectPolicy.DEFAULT_PROBE_INTERVAL_MS);
            }
            return;
        }

        long now = System.currentTimeMillis();
        if (!packageReplacedFallback && !policy.shouldProbeNow(now)) {
            scheduleNext(policy.delayUntilNextProbeMs(now));
            return;
        }

        Ps5ConsoleResolver.Resolution endpoint = Ps5ConsoleEndpoint.resolveEndpoint(
                pairing, snapshot.capture().ps5Host());
        Ps5Status status = endpoint.status();
        Ps5ReconnectPolicy.ProbeDecision decision =
                policy.onPs5ProbeResult(status, System.currentTimeMillis());
        if (decision == Ps5ReconnectPolicy.ProbeDecision.FALLBACK_TO_LOCAL_TV) {
            Log.i(TAG, "PS5 offline (" + status
                    + ") after session end — switching back to TV screen capture");
            AutomaticStart.request(appContext);
            scheduleNext(policy.delayUntilNextProbeMs(System.currentTimeMillis()));
            return;
        }
        if (decision == Ps5ReconnectPolicy.ProbeDecision.WAIT) {
            if (packageReplacedFallback && status != Ps5Status.READY) {
                // PS5 is asleep/unreachable right after update; allow local TV capture
                // to auto-resume (which also probes PS5 every 5s and upgrades when ready).
                AutomaticStart.request(appContext);
            }
            scheduleNext(policy.delayUntilNextProbeMs(System.currentTimeMillis()));
            return;
        }

        long holdId = AutomaticStart.holdAutomaticAttempt();
        boolean startedService = false;
        try {
            ReadyDevice ready = verifyWledReadiness(
                    snapshot.device(), confirmation, packageReplacedFallback ? 2 : 1);
            if (ready == null) {
                Log.w(TAG, "PS5 is READY but WLED verification failed; retrying after backoff");
                policy.recordSessionFailed(System.currentTimeMillis());
            } else if (!ScreenOffReceiver.isAwake(appContext)
                    || access.captureServiceRunning()
                    || access.automaticStartSuppressedThisBoot()
                    || OutputSessionCoordinator.get().owner() != OutputOwner.NONE) {
                return;
            } else {
                policy.recordActivationDispatched(System.currentTimeMillis());
                Log.i(TAG, "PS5 READY at " + endpoint.host()
                        + " — auto-activating WledScreenService in PS5 mode");
                BootActivity.startPs5Recorder(appContext, ready.observed());
                startedService = true;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Background PS5 activation failed: " + e.getMessage());
            policy.recordSessionFailed(System.currentTimeMillis());
        } finally {
            AutomaticStart.releaseAutomaticAttempt(holdId);
        }

        if (!startedService && packageReplacedFallback) {
            AutomaticStart.request(appContext);
        }
        if (ScreenOffReceiver.isAwake(appContext)) {
            scheduleNext(Math.max(Ps5ReconnectPolicy.DEFAULT_PROBE_INTERVAL_MS,
                    policy.delayUntilNextProbeMs(System.currentTimeMillis())));
        }
    }

    private ReadyDevice verifyWledReadiness(DeviceEndpoint endpoint,
                                            StartConfirmation confirmation,
                                            int attempts) {
        try (WledHttpClient client = new WledHttpClient()) {
            ProbeResult probe = BootProbeRetry.probe(
                    () -> client.probe(endpoint.host(), endpoint.httpPort()),
                    attempts,
                    attempt -> Thread.sleep(REINSTALL_WLED_RETRY_DELAY_MS));
            if (probe == null || !probe.isSuccess()) {
                return null;
            }
            ValidationResult<ReadyDevice> evaluation = new DeviceReadiness()
                    .evaluate(endpoint, probe.device(), confirmation);
            return evaluation.isValid() ? evaluation.value() : null;
        } catch (RuntimeException e) {
            Log.w(TAG, "WLED readiness probe error: " + e.getMessage());
            return null;
        }
    }

    private static void finishQuietly(BroadcastReceiver.PendingResult pendingResult) {
        if (pendingResult != null) {
            try {
                pendingResult.finish();
            } catch (RuntimeException ignored) {
            }
        }
    }
}
