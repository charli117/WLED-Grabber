package com.abrenoch.wledgrabber.common;

import android.app.Activity;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.WindowManager;

import androidx.core.app.ServiceCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.abrenoch.wledgrabber.common.scene.SceneSelectionStore;
import com.abrenoch.wledgrabber.common.led.ViewingScene;
import com.abrenoch.wledgrabber.common.led.QualitySettings;
import com.abrenoch.wledgrabber.common.capture.CaptureSession;
import com.abrenoch.wledgrabber.common.capture.CaptureSourceCoordinator;
import com.abrenoch.wledgrabber.common.capture.FrameLease;
import com.abrenoch.wledgrabber.common.capture.FramePool;
import com.abrenoch.wledgrabber.common.capture.FrameTimingStats;
import com.abrenoch.wledgrabber.common.capture.ImagePlaneView;
import com.abrenoch.wledgrabber.common.capture.LedStreamer;
import com.abrenoch.wledgrabber.common.capture.Ps5MediaCodecFrameSource;
import com.abrenoch.wledgrabber.common.capture.ScreenOffReceiver;
import com.abrenoch.wledgrabber.common.capture.OutputOwner;
import com.abrenoch.wledgrabber.common.capture.OutputSessionCoordinator;
import com.abrenoch.wledgrabber.common.led.CaptureConfig;
import com.abrenoch.wledgrabber.common.led.CaptureSizing;
import com.abrenoch.wledgrabber.common.led.ClassicLedLayout;
import com.abrenoch.wledgrabber.common.led.CompiledLayout;
import com.abrenoch.wledgrabber.common.led.ConfigSnapshot;
import com.abrenoch.wledgrabber.common.led.LedColorSampler;
import com.abrenoch.wledgrabber.common.led.LedLayoutConfig;
import com.abrenoch.wledgrabber.common.led.PlaneView;
import com.abrenoch.wledgrabber.common.led.Protocol;
import com.abrenoch.wledgrabber.common.led.RgbwMode;
import com.abrenoch.wledgrabber.common.led.WhiteMode;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5ConsoleEndpoint;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5ConsoleResolver;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5PairingRecord;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5PairingStore;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5Status;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5StreamSession;
import com.abrenoch.wledgrabber.common.network.wled.DeviceReadiness;
import com.abrenoch.wledgrabber.common.network.wled.ReadyDevice;
import com.abrenoch.wledgrabber.common.network.wled.StartConfirmation;
import com.abrenoch.wledgrabber.common.network.wled.UdpDatagramSink;
import com.abrenoch.wledgrabber.common.network.wled.WledDevice;
import com.abrenoch.wledgrabber.common.network.wled.WledHttpClient;
import com.abrenoch.wledgrabber.common.network.wled.WledSession;
import com.abrenoch.wledgrabber.common.startup.StartupAccess;
import com.abrenoch.wledgrabber.common.network.wled.WledFrameSink;
import com.abrenoch.wledgrabber.common.startup.StartConfirmationStore;
import com.abrenoch.wledgrabber.common.util.ConfigRepository;
import com.abrenoch.wledgrabber.common.util.ConfigValidator;
import com.abrenoch.wledgrabber.common.util.Preferences;
import com.abrenoch.wledgrabber.common.util.PreferencesConfigStorage;
import com.abrenoch.wledgrabber.common.util.ValidationResult;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * WLED direct capture service: captures the screen, samples the four-side layout, and streams colors to a single WLED controller.
 */
public class WledScreenService extends Service {
    public static final String BROADCAST_ERROR = "SERVICE_ERROR";
    public static final String BROADCAST_TAG = "SERVICE_STATUS";
    public static final String BROADCAST_RELEASE_KNOWN = "SERVICE_RELEASE_KNOWN";
    public static final String BROADCAST_RELEASE_CONFIRMED = "SERVICE_RELEASE_CONFIRMED";
    public static final String BROADCAST_OBSERVATION_STALE = "SERVICE_OBSERVATION_STALE";
    public static final String BROADCAST_OBSERVED_AT = "SERVICE_OBSERVED_AT";
    public static final String BROADCAST_FILTER = "SERVICE_FILTER";
    public static final String BROADCAST_SCENE_EPOCH = "scene_epoch";
    public static final String BROADCAST_SCENE_APPLIED = "scene_applied_revision";
    public static final String BROADCAST_SCENE_SEQUENCE = "scene_status_sequence";
    public static final String BROADCAST_ACTIVE_SOURCE = "SERVICE_ACTIVE_SOURCE";
    public static final String BROADCAST_PS5_SERVER_SHUTDOWN = "SERVICE_PS5_SERVER_SHUTDOWN";
    private static final java.util.concurrent.atomic.AtomicLong STATUS_SEQUENCE = new java.util.concurrent.atomic.AtomicLong();
    private final SceneFrameState sceneFrames = new SceneFrameState();
    private SceneSelectionStore sceneStore;
    private SceneSelectionStore.Listener sceneListener;
    private static final String BASE = "com.abrenoch.wledgrabber.service.";
    public static final String ACTION_START = BASE + "ACTION_START";
    public static final String ACTION_STOP = BASE + "ACTION_STOP";
    public static final String ACTION_EXIT = BASE + "ACTION_EXIT";
    public static final String GET_STATUS = BASE + "ACTION_STATUS";
    public static final String EXTRA_RESULT_CODE = BASE + "EXTRA_RESULT_CODE";
    public static final String EXTRA_CAPTURE_SOURCE_PS5 = BASE + "EXTRA_CAPTURE_SOURCE_PS5";
    private static final int NOTIFICATION_ID = 1;
    private static final int NOTIFICATION_EXIT_INTENT_ID = 2;
    private static final long KEEP_ALIVE_MS = 1000L;
    private static final String TAG = "WledScreenService";
    private static final String OUTPUT_OWNER_ID = "wled-screen-service";

    private final OutputSessionCoordinator outputCoordinator = OutputSessionCoordinator.get();
    private final CaptureSession captureSession = new CaptureSession();
    private LedColorSampler sampler;
    private final Object lock = new Object();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private MediaProjectionManager projectionManager;
    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader reader;
    private HandlerThread captureThread;
    private Handler captureHandler;
    private LedStreamer streamer;
    private FramePool framePool;
    private UdpDatagramSink sink;
    private WledHttpClient httpClient;
    private byte[] scratch;
    private byte[] lastFrame;
    private boolean hasSample;
    private final FrameTimingStats samplingMicros = new FrameTimingStats(600);
    private final FrameTimingStats captureAgeMicros = new FrameTimingStats(600);
    private final FrameTimingStats sendIntervalMicros = new FrameTimingStats(600);
    private long lastSentAtMicros;
    private CompiledLayout layout;
    private LedLayoutConfig layoutConfig;
    private int captureWidth;
    private int captureHeight;
    private int captureDensityDpi;
    private int captureMaxDimension = 640;
    private int captureGeneration;
    private DisplayManager displayManager;
    private DisplayManager.DisplayListener displayListener;
    private RgbwMode rgbwMode;
    private WhiteMode whiteMode;
    private int physicalCount;
    private int channels;
    private int frameRate;
    private boolean averageColor;
    private volatile QualitySettings quality = QualitySettings.OFF;
    private QualitySettings baseQuality = QualitySettings.OFF;
    private volatile boolean hdrCompensation;
    private boolean running;
    private boolean stopping;
    private volatile boolean releaseKnown;
    private volatile boolean releaseConfirmed;
    private volatile boolean observationStale;
    private volatile long lastObservedAt;
    private WledSession session;
    private ScheduledExecutorService healthExecutor;
    private ScheduledFuture<?> healthTask;
    private long epoch;
    private long outputEpoch;
    private long lastFrameAt;
    private String startError;
    private CaptureSourceCoordinator sourceCoordinator;
    private Ps5PairingRecord ps5Pairing;
    private String ps5ConfiguredHost = "";
    /** Authenticated address whose commit failed; retried by the health loop. Never a raw discovery result. */
    private String ps5PendingHost = "";
    private Ps5MediaCodecFrameSource ps5FrameSource;
    private Ps5MediaCodecFrameSource connectingPs5Source;
    private volatile boolean ps5EndedByServerShutdown;
    private final java.util.concurrent.atomic.AtomicBoolean ps5FrameInFlight =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private final ScreenOffReceiver powerReceiver = new ScreenOffReceiver(() -> stopIfDisplayAsleep(false));

    private final MediaProjection.Callback projectionCallback = new MediaProjection.Callback() {
        @Override
        public void onStop() {
            synchronized (lock) {
                if (running && !stopping && sourceCoordinator != null
                        && sourceCoordinator.onLocalProjectionRevoked()
                        == CaptureSourceCoordinator.Action.NO_CHANGE) {
                    if (virtualDisplay != null) {
                        virtualDisplay.release();
                        virtualDisplay = null;
                    }
                    if (reader != null) {
                        reader.setOnImageAvailableListener(null, null);
                        reader.close();
                        reader = null;
                    }
                    projection = null;
                    return;
                }
            }
            captureSession.onProjectionRevoked();
            stopCapture("projection revoked");
        }

        @Override
        public void onCapturedContentResize(int width, int height) {
            // API 34+: single-app window or rotation changed the captured content.
            postResize(width, height, captureDensityDpi);
        }
    };

    /**
     * MediaProjection only emits frames when the screen changes; without a heartbeat
     * WLED leaves realtime mode after its 2 s UDP timeout and the strip falls back to
     * its own effect. Resends the last payload through the same single writer.
     */
    private final Runnable keepAlive = new Runnable() {
        @Override
        public void run() {
            long now = System.currentTimeMillis();
            synchronized (lock) {
                if (!running || stopping || lastFrame == null) {
                    return;
                }
                if (hasSample && now - lastFrameAt >= KEEP_ALIVE_MS) {
                    lastFrameAt = now;
                    offerCurrentFrame(now);
                }
            }
            Handler handler = captureHandler;
            if (handler != null) {
                handler.postDelayed(this, KEEP_ALIVE_MS);
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        projectionManager = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        powerReceiver.register(this);
    }

    private boolean stopIfDisplayAsleep(boolean awake) {
        if (captureSession.onDisplayPowerChanged(awake)) {
            stopCapture("display asleep");
            return true;
        }
        return false;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        switch (intent.getAction()) {
            case ACTION_START:
                boolean awake = ScreenOffReceiver.isAwake(this);
                boolean stopped = stopIfDisplayAsleep(awake);
                if (!awake) {
                    if (!stopped) {
                        // An idle service launched via startForegroundService still owes the deadline.
                        boolean promoted = startForegroundSafely(false);
                        failStart(promoted ? "display asleep" : startError);
                    }
                } else if (beginStartSession(intent)) {
                    startCapture(intent);
                }
                break;
            case ACTION_STOP:
            case ACTION_EXIT:
                if (running) {
                    // A user stop also opts out of automatic starts until the next boot.
                    new StartupAccess(this).suppressAutomaticStartUntilNextBoot();
                }
                stopCapture("user stop");
                break;
            case GET_STATUS:
                notifyActivity();
                break;
            default:
                break;
        }
        return START_NOT_STICKY;
    }

    /**
     * Drives the CAP-1 state machine up to a foregrounded STARTING session. The
     * foreground transition always happens before any capture work, so the
     * startForegroundService() deadline can never expire.
     */
    private boolean beginStartSession(Intent intent) {
        if (!captureSession.beginStart() || !captureSession.validationPassed()) {
            return false;
        }
        releaseKnown = false;
        releaseConfirmed = false;
        ps5EndedByServerShutdown = false;
        boolean projectionGranted = intent.getIntExtra(EXTRA_RESULT_CODE, 0) == Activity.RESULT_OK;
        boolean ps5DirectRequested = intent.getBooleanExtra(EXTRA_CAPTURE_SOURCE_PS5, false);
        boolean granted = projectionGranted || ps5DirectRequested;
        if (!captureSession.onConsentResult(granted)) {
            // Started via startForegroundService(): satisfy the contract before bailing out.
            if (startForegroundSafely(false)) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
            }
            return false;
        }
        if (!startForegroundSafely(projectionGranted)) {
            captureSession.resetToIdle();
            return false;
        }
        return captureSession.onServiceForegrounded();
    }

    private void startCapture(Intent intent) {
        synchronized (lock) {
            if (running || stopping) {
                return;
            }
            startError = null;
            ConfigRepository repository = new ConfigRepository(
                    new PreferencesConfigStorage(new Preferences(this)),
                    new ConfigValidator());
            ValidationResult<ConfigSnapshot> loaded = repository.load();
            ConfigSnapshot snapshot = repository.committedSnapshot();
            if (!loaded.isValid() || snapshot == null
                    || !new ConfigValidator().validateForStart(snapshot).isValid()) {
                captureSession.rejectStart();
                failStart("WLED configuration is incomplete");
                return;
            }
            WledDevice observed = BootActivity.observedFrom(intent);
            StartConfirmation confirmation = new StartConfirmationStore(this).load();
            if (observed == null || confirmation == null) {
                captureSession.rejectStart();
                failStart("device verification required");
                return;
            }
            ValidationResult<ReadyDevice> readiness = new DeviceReadiness()
                    .evaluate(snapshot.device(), observed, confirmation);
            if (!readiness.isValid()) {
                captureSession.rejectStart();
                failStart("device not ready: " + readiness.errors().get(0).code().name());
                return;
            }
            if (!outputCoordinator.acquire(OutputOwner.CAPTURE, OUTPUT_OWNER_ID)) {
                captureSession.rejectStart();
                failStart("output already owned by another session");
                return;
            }
            outputEpoch = outputCoordinator.epoch();

            DisplayMetrics metrics = new DisplayMetrics();
            WindowManager windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
            if (windowManager == null) {
                failStarted("window service unavailable");
                return;
            }
            windowManager.getDefaultDisplay().getRealMetrics(metrics);
            CaptureConfig capture = snapshot.capture();
            boolean projectionGranted = intent.getIntExtra(EXTRA_RESULT_CODE, 0) == Activity.RESULT_OK;
            boolean ps5DirectRequested = intent.getBooleanExtra(EXTRA_CAPTURE_SOURCE_PS5, false);
            ps5ConfiguredHost = capture.ps5Host();
            ps5Pairing = capture.ps5Enabled()
                    ? Ps5ConsoleEndpoint.loadPaired(
                            Ps5PairingStore.fromContext(this), capture.ps5Host())
                    : null;
            boolean ps5Eligible = capture.ps5Enabled() && ps5Pairing != null;
            if (!projectionGranted && (!ps5DirectRequested || !ps5Eligible)) {
                failStarted("PS5 pairing required");
                return;
            }
            CaptureSizing.Size size = CaptureSizing.fit(metrics.widthPixels,
                    metrics.heightPixels, capture.maxDimension());
            physicalCount = snapshot.device().physicalLedCount();
            ValidationResult<CompiledLayout> compiled = new ClassicLedLayout().compile(
                    snapshot.layout(), physicalCount, size.width(), size.height());
            if (!compiled.isValid()) {
                failStarted("layout: " + compiled.errors().get(0));
                return;
            }
            layout = compiled.value();
            layoutConfig = snapshot.layout();
            captureWidth = size.width();
            captureHeight = size.height();
            captureDensityDpi = metrics.densityDpi;
            captureMaxDimension = capture.maxDimension();
            captureGeneration = 0;
            displayManager = (DisplayManager) getSystemService(DISPLAY_SERVICE);
            displayListener = new DisplayManager.DisplayListener() {
                @Override
                public void onDisplayAdded(int displayId) {
                }

                @Override
                public void onDisplayRemoved(int displayId) {
                    if (displayId == Display.DEFAULT_DISPLAY) {
                        stopIfDisplayAsleep(false);
                    }
                }

                @Override
                public void onDisplayChanged(int displayId) {
                    if (displayId != Display.DEFAULT_DISPLAY) {
                        return;
                    }
                    if (stopIfDisplayAsleep(ScreenOffReceiver.isAwake(WledScreenService.this))) {
                        return;
                    }
                    Display display = displayManager == null ? null
                            : displayManager.getDisplay(Display.DEFAULT_DISPLAY);
                    if (display != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        refreshHdrCompensation(display);
                    }
                    DisplayMetrics current = new DisplayMetrics();
                    WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
                    if (wm == null) {
                        return;
                    }
                    wm.getDefaultDisplay().getRealMetrics(current);
                    postResize(current.widthPixels, current.heightPixels, current.densityDpi);
                }
            };
            rgbwMode = snapshot.device().rgbwMode();
            whiteMode = snapshot.device().whiteMode();
            channels = rgbwMode == RgbwMode.RGBW ? 4 : 3;
            frameRate = Math.max(1, capture.frameRate());
            averageColor = capture.useAverageColor();
            baseQuality = capture.quality();
            hdrCompensation = false;
            quality = baseQuality;
            sampler = new LedColorSampler();
            scratch = new byte[physicalCount * channels];
            lastFrame = new byte[physicalCount * channels];
            hasSample = false;
            framePool = new FramePool(physicalCount * channels);

            int port = channels == 4 || snapshot.device().protocol() == Protocol.DDP
                    ? snapshot.device().ddpPort() : snapshot.device().udpPort();
            try {
                sink = new UdpDatagramSink(snapshot.device().host(), port);
            } catch (Exception e) {
                failStarted("UDP endpoint: " + e.getMessage());
                return;
            }
            httpClient = new WledHttpClient();
            WledFrameSink frameSink = new WledFrameSink(snapshot.device(), httpClient, sink);
            final WledSession activeSession = WledSession.forCaptureWriter(httpClient, System::currentTimeMillis);
            activeSession.start(readiness.value());
            session = activeSession;
            final WledHttpClient control = httpClient;
            final UdpDatagramSink udp = sink;
            streamer = new LedStreamer(framePool, frameSink, outputCoordinator.releaseWhenDone(
                    OutputOwner.CAPTURE, OUTPUT_OWNER_ID, outputEpoch, reason -> {
                        try (control; udp) {
                            return activeSession.release(reason).status() == WledSession.ReleaseStatus.CONFIRMED;
                        }
                    }), WledSession.RELEASE_BUDGET_MS);

            ps5FrameInFlight.set(false);
            captureThread = new HandlerThread("wled-capture");
            captureThread.start();
            captureHandler = new Handler(captureThread.getLooper());

            if (projectionGranted) {
                if (!captureSession.requestProjection()) {
                    failStarted("projection already requested");
                    return;
                }
                try {
                    projection = projectionManager.getMediaProjection(
                            intent.getIntExtra(EXTRA_RESULT_CODE, 0),
                            intent);
                } catch (Exception e) {
                    captureSession.onProjectionCreated(false);
                    failStarted("projection consent: " + e.getMessage());
                    return;
                }
                if (projection == null) {
                    captureSession.onProjectionCreated(false);
                    failStarted("projection unavailable");
                    return;
                }
                captureSession.onProjectionCreated(true);
                projection.registerCallback(projectionCallback, new Handler(getMainLooper()));

                reader = ImageReader.newInstance(size.width(), size.height(),
                        PixelFormat.RGBA_8888, 3);
                final int initialGeneration = captureGeneration;
                reader.setOnImageAvailableListener(
                        source -> onImageAvailable(source, initialGeneration), captureHandler);
                virtualDisplay = projection.createVirtualDisplay("wled-capture",
                        size.width(), size.height(), metrics.densityDpi,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                        reader.getSurface(), null, captureHandler);
                if (virtualDisplay == null) {
                    captureSession.createDisplay(false);
                    failStarted("virtual display unavailable");
                    return;
                }
                captureSession.createDisplay(true);
                sourceCoordinator = new CaptureSourceCoordinator(
                        ps5Eligible, true, CaptureSourceCoordinator.DEFAULT_RETRY_COOLDOWN_MS);
                sourceCoordinator.activateInitialLocalProjection();
            } else {
                if (!captureSession.activateExternalSource(true)) {
                    failStarted("external capture source state invalid");
                    return;
                }
                sourceCoordinator = new CaptureSourceCoordinator(
                        true, false, CaptureSourceCoordinator.DEFAULT_RETRY_COOLDOWN_MS);
                sourceCoordinator.activateInitialPs5(System.currentTimeMillis());
            }

            if (stopIfDisplayAsleep(ScreenOffReceiver.isAwake(this))) {
                return;
            }
            if (displayManager != null) {
                displayManager.registerDisplayListener(displayListener, mainHandler);
            }
            epoch = outputEpoch;
            streamer.start(epoch, OutputOwner.CAPTURE, physicalCount, channels);
            running = true;
            stopping = false;
            // A successful start (manual or automatic) restores automatic starts
            // and invalidates any boot reminder still on screen.
            new StartupAccess(this).clearAutomaticStartSuppression();
            WledBootReceiver.dismissReminder(this);
            attachSceneSelection();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && displayManager != null) {
                Display defaultDisplay = displayManager.getDisplay(Display.DEFAULT_DISPLAY);
                if (defaultDisplay != null) {
                    refreshHdrCompensation(defaultDisplay);
                }
            }
            startHealthLoop();
            if (!projectionGranted && healthExecutor != null) {
                healthExecutor.execute(this::connectPs5SourceOnWorker);
            } else if (projectionGranted && ps5Eligible && healthExecutor != null) {
                healthExecutor.schedule(this::probeAndAutoActivatePs5, 500, TimeUnit.MILLISECONDS);
            }
            if (captureHandler != null) {
                captureHandler.postDelayed(keepAlive, KEEP_ALIVE_MS);
            }
            notifyActivity();
        }
    }

    /**
     * WLED observation is a background HTTP readback at most once per 5 s. An
     * observation older than 10 s is reported as stale; a changed device identity
     * stops capture instead of silently sending to a different controller.
     */
    /**
     * HDR/Dolby Vision content is tone-mapped into the SDR virtual display, which
     * flattens contrast and chroma. Detect the active HDR mode and add a modest
     * compensation while it lasts; SDR output stays byte-identical.
     */
    private void refreshHdrCompensation(Display display) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || display == null) {
            hdrCompensation = false;
            quality = baseQuality;
            return;
        }
        boolean hdr = display.isHdr();
        boolean dolbyVision = false;
        for (int type : display.getHdrCapabilities().getSupportedHdrTypes()) {
            if (type == Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION) {
                dolbyVision = true;
                break;
            }
        }
        boolean changed = hdr != hdrCompensation;
        hdrCompensation = hdr;
        if (changed) {
            Handler handler = captureHandler;
            if (handler != null) handler.post(() -> {
                synchronized (lock) {
                    if (!running || stopping || handler != captureHandler) return;
                    quality = baseQuality.withHdrCompensation(hdr);
                    if (sceneListener == null) return;
                }
                renderFrame(null, null, captureGeneration, System.currentTimeMillis());
            });
            Log.i(TAG, "hdr active=" + hdr + " dolbyVisionSupported=" + dolbyVision
                    + " compensation=" + hdr);
        }
    }

    private void attachSceneSelection() {
        long sessionId = epoch;
        sceneFrames.start(sessionId);
        if (!getResources().getBoolean(R.bool.viewing_scenes_enabled)) return;
        Handler handler = captureHandler;
        sceneStore = SceneSelectionStore.get(this);
        SceneSelectionStore.Selection initial = sceneStore.current();
        sceneFrames.choose(sessionId, initial.revision, initial.scene);
        sceneListener = selected -> handler.post(() -> {
            synchronized (lock) {
                if (!running || stopping || !sceneFrames.choose(sessionId, selected.revision, selected.scene)) return;
            }
            renderFrame(null, null, captureGeneration, System.currentTimeMillis());
        });
        sceneStore.observe(sceneListener);
    }

    /** Capture handler only. Stop can close admission during either kind of render, without waiting for sampling. */
    private boolean renderFrame(PlaneView plane, ImageReader source, int generation, long now) {
        final long sessionId, revision;
        final CompiledLayout activeLayout;
        final LedColorSampler activeSampler;
        final byte[] output;
        final RgbwMode mode;
        final WhiteMode white;
        final QualitySettings settings;
        final ViewingScene scene;
        final boolean average;
        synchronized (lock) {
            if (!running || stopping || generation != captureGeneration) return false;
            if (plane == null) {
                if (!hasSample) return false;
            } else if (source != null) {
                if (source != reader
                        || (sourceCoordinator != null && !sourceCoordinator.allowLocalProjectionFrame())) {
                    return false;
                }
            } else if (sourceCoordinator == null
                    || sourceCoordinator.activeSource() != CaptureSourceCoordinator.Source.PS5) {
                return false;
            }
            sessionId = epoch; revision = sceneFrames.revision(); scene = sceneFrames.scene();
            activeLayout = layout; activeSampler = sampler; output = scratch;
            mode = rgbwMode; white = whiteMode; settings = quality; average = averageColor;
        }
        boolean rendered = plane == null
                ? activeSampler.renderCached(activeLayout, mode, white, output, settings, scene)
                : activeSampler.samplePhysical(plane, activeLayout, average, mode, white, output, settings, scene);
        synchronized (lock) {
            if (!rendered || !running || stopping || !sceneFrames.canPublish(sessionId, generation, revision)) return false;
            scratch = lastFrame;
            lastFrame = output;
            hasSample = true;
            return offerCurrentFrame(now);
        }
    }

    private boolean offerCurrentFrame(long now) {
        boolean offered = offerPayload(lastFrame, now);
        if (sceneFrames.accept(epoch, sceneFrames.revision(), offered)) notifyActivity();
        return offered;
    }

    private void startHealthLoop() {
        WledSession.Observation first = session == null ? null : session.currentObservation();
        lastObservedAt = first == null ? System.currentTimeMillis() : first.observedAtMillis();
        observationStale = false;
        healthExecutor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "wled-health");
            thread.setDaemon(true);
            return thread;
        });
        healthTask = healthExecutor.scheduleWithFixedDelay(this::observeOnce,
                WledSession.HEALTH_INTERVAL_MS, WledSession.HEALTH_INTERVAL_MS,
                TimeUnit.MILLISECONDS);
    }

    private void observeOnce() {
        WledSession current;
        synchronized (lock) {
            if (!running || stopping) {
                return;
            }
            current = session;
        }
        if (current == null) {
            return;
        }
        WledSession.Observation observation;
        try {
            observation = current.observeNow();
        } catch (RuntimeException error) {
            observation = null;
        }
        long now = System.currentTimeMillis();
        boolean stale = com.abrenoch.wledgrabber.common.network.wled.ObservationMonitor
                .isStale(observation, now);
        long observedAt = observation == null ? lastObservedAt : observation.observedAtMillis();
        if (stale != observationStale || observedAt != lastObservedAt) {
            observationStale = stale;
            lastObservedAt = observedAt;
            notifyActivity();
        }
        if (observation != null && observation.identityChanged()) {
            mainHandler.post(() -> stopCapture("device identity changed"));
            return;
        }
        retryPendingPs5Relocation();
        probeAndAutoActivatePs5();
    }

    private void probeAndAutoActivatePs5() {
        Ps5PairingRecord record;
        String configuredHost;
        long now = System.currentTimeMillis();
        synchronized (lock) {
            if (!running || stopping || sourceCoordinator == null || ps5Pairing == null
                    || !sourceCoordinator.shouldProbePs5(now)) {
                return;
            }
            record = ps5Pairing;
            configuredHost = ps5ConfiguredHost;
        }
        Ps5ConsoleResolver.Resolution endpoint =
                Ps5ConsoleEndpoint.resolveEndpoint(record, configuredHost);
        Ps5Status status = endpoint.status();
        CaptureSourceCoordinator.Action action;
        synchronized (lock) {
            if (!running || stopping || sourceCoordinator == null) {
                return;
            }
            action = sourceCoordinator.onPs5ProbeResult(status, System.currentTimeMillis());
        }
        if (action == CaptureSourceCoordinator.Action.ACTIVATE_PS5) {
            connectPs5SourceOnWorker();
        }
    }

    private void connectPs5SourceOnWorker() {
        final Ps5PairingRecord record;
        final String configuredHost;
        final int maxDim;
        final int fps;
        final long targetEpoch;
        synchronized (lock) {
            if (!running || stopping || ps5Pairing == null
                    || ps5FrameSource != null || connectingPs5Source != null) {
                return;
            }
            record = ps5Pairing;
            configuredHost = ps5ConfiguredHost;
            maxDim = captureMaxDimension;
            fps = frameRate;
            targetEpoch = epoch;
        }
        // Always resolve fresh: a discovery result is never trusted across attempts.
        Ps5ConsoleResolver.Resolution endpoint =
                Ps5ConsoleEndpoint.resolveEndpoint(record, configuredHost);
        final String dialHost = endpoint.status() == Ps5Status.READY && endpoint.relocated()
                ? endpoint.host() : "";
        final Ps5PairingRecord dial = dialHost.isEmpty() ? record : record.withHost(dialHost);
        final Ps5MediaCodecFrameSource candidate;
        synchronized (lock) {
            if (!running || stopping || epoch != targetEpoch || ps5Pairing != record
                    || ps5FrameSource != null || connectingPs5Source != null) {
                // Never carry a resolved address across a pairing or epoch change.
                ps5PendingHost = "";
                return;
            }
            candidate = new Ps5MediaCodecFrameSource(
                    dial, maxDim, fps, new Ps5MediaCodecFrameSource.Callback() {
                @Override
                public void onFrame(PlaneView planeView, long timestampNanos) {
                    onPs5FrameAvailable(planeView, timestampNanos, targetEpoch);
                }

                @Override
                public void onStreamStopped(String reason) {
                    onPs5StreamEnded(reason, targetEpoch);
                }
            });
            connectingPs5Source = candidate;
        }
        boolean ok = candidate.start();
        if (ok && !dialHost.isEmpty()
                && !commitAndAdoptRelocation(record, dialHost, targetEpoch)) {
            // Authenticated by the handshake but not yet persisted: queue it for the
            // health loop. Only an authenticated address may ever enter this queue —
            // a raw discovery result must never reach storage without a handshake.
            synchronized (lock) {
                if (running && !stopping && epoch == targetEpoch && ps5Pairing == record) {
                    ps5PendingHost = dialHost;
                }
            }
        }
        boolean shouldStopService = false;
        synchronized (lock) {
            if (connectingPs5Source == candidate) {
                connectingPs5Source = null;
            }
            if (!running || stopping || epoch != targetEpoch || sourceCoordinator == null) {
                ok = false;
            } else if (ok) {
                ps5FrameSource = candidate;
                sourceCoordinator.onPs5ActivationResult(true, System.currentTimeMillis());
                Log.i(TAG, "PS5 Remote Play source active: " + dial.host());
            } else {
                ps5PendingHost = "";
                CaptureSourceCoordinator.Action fallback =
                        sourceCoordinator.onPs5ActivationResult(false, System.currentTimeMillis());
                shouldStopService = fallback == CaptureSourceCoordinator.Action.STOP_SESSION;
            }
        }
        if (!ok) {
            candidate.close();
            if (shouldStopService) {
                mainHandler.post(() -> {
                    startError = "PS5 Remote Play stream unavailable";
                    stopCapture("ps5 stream unavailable");
                });
            }
            return;
        }
        notifyActivity();
    }

    /**
     * Persists an already authenticated address and adopts it in memory. Shared by the
     * connect path and the health-loop retry, so a failed commit is retried instead of
     * leaving the two stores split for the whole stream lifetime.
     */
    private boolean commitAndAdoptRelocation(Ps5PairingRecord record, String host, long targetEpoch) {
        if (!Ps5ConsoleEndpoint.commitRelocation(this, record, host)) {
            return false;
        }
        Ps5PairingRecord moved = Ps5PairingStore.fromContext(this).loadForHost(host);
        synchronized (lock) {
            if (!running || stopping || epoch != targetEpoch || ps5Pairing != record) {
                return false;
            }
            if (moved != null && moved.hostId().equals(record.hostId())) {
                ps5Pairing = moved;
                ps5ConfiguredHost = host;
            }
            ps5PendingHost = "";
        }
        return true;
    }

    /** Retries a relocation whose commit failed while the authenticated stream is live. */
    private void retryPendingPs5Relocation() {
        Ps5PairingRecord record;
        String host;
        long targetEpoch;
        synchronized (lock) {
            if (!running || stopping || ps5FrameSource == null
                    || ps5Pairing == null || ps5PendingHost.isEmpty()) {
                return;
            }
            record = ps5Pairing;
            host = ps5PendingHost;
            targetEpoch = epoch;
        }
        commitAndAdoptRelocation(record, host, targetEpoch);
    }

    private void onPs5StreamEnded(String reason, long targetEpoch) {
        Ps5MediaCodecFrameSource toClose;
        CaptureSourceCoordinator.Action action;
        Handler handler;
        synchronized (lock) {
            if (!running || stopping || epoch != targetEpoch || sourceCoordinator == null) {
                return;
            }
            toClose = ps5FrameSource;
            ps5FrameSource = null;
            // The retry queue is only valid while the authenticated stream is live.
            ps5PendingHost = "";
            boolean serverShutdown = Ps5StreamSession.isServerShutdownReason(reason);
            ps5EndedByServerShutdown = serverShutdown;
            action = sourceCoordinator.onPs5StreamEnded(System.currentTimeMillis(), serverShutdown);
            handler = captureHandler;
            Log.i(TAG, "PS5 source ended (" + reason + ", serverShutdown=" + serverShutdown
                    + ") -> " + action);
        }
        if (toClose != null) {
            toClose.close();
        }
        if (action == CaptureSourceCoordinator.Action.STOP_SESSION) {
            mainHandler.post(() -> stopCapture("ps5 disconnected: " + reason));
            return;
        }
        if (action == CaptureSourceCoordinator.Action.FALLBACK_TO_LOCAL_PROJECTION && handler != null) {
            handler.post(() -> {
                ImageReader localReader;
                synchronized (lock) {
                    localReader = reader;
                }
                if (localReader != null) {
                    ensureSamplingLayoutMatches(localReader.getWidth(), localReader.getHeight());
                }
            });
        }
        notifyActivity();
    }

    private void onPs5FrameAvailable(PlaneView planeView, long capturedNanos, long targetEpoch) {
        Handler handler = captureHandler;
        if (handler == null || !ps5FrameInFlight.compareAndSet(false, true)) {
            return;
        }
        boolean posted = handler.post(() -> {
            try {
                processPs5FrameOnCaptureThread(planeView, capturedNanos, targetEpoch);
            } finally {
                ps5FrameInFlight.set(false);
            }
        });
        if (!posted) {
            ps5FrameInFlight.set(false);
        }
    }

    private void processPs5FrameOnCaptureThread(PlaneView planeView, long capturedNanos,
                                                long targetEpoch) {
        int generation;
        synchronized (lock) {
            if (!running || stopping || epoch != targetEpoch || sourceCoordinator == null
                    || sourceCoordinator.activeSource() != CaptureSourceCoordinator.Source.PS5) {
                return;
            }
        }
        if (!ensureSamplingLayoutMatches(planeView.width(), planeView.height())) {
            return;
        }
        synchronized (lock) {
            generation = captureGeneration;
        }
        long now = System.currentTimeMillis();
        lastFrameAt = now;
        long sampleStartNanos = System.nanoTime();
        if (capturedNanos > 0) {
            long ageMicros = (System.nanoTime() - capturedNanos) / 1000;
            if (ageMicros >= 0 && ageMicros < 5_000_000L) {
                captureAgeMicros.recordMicros(ageMicros);
            }
        }
        boolean offered = renderFrame(planeView, null, generation, now);
        samplingMicros.recordMicros((System.nanoTime() - sampleStartNanos) / 1000);
        if (offered) {
            long nowMicros = System.nanoTime() / 1000;
            if (lastSentAtMicros != 0) {
                sendIntervalMicros.recordMicros(nowMicros - lastSentAtMicros);
            }
            lastSentAtMicros = nowMicros;
            logCaptureMetricsIfDue();
        }
    }

    private boolean ensureSamplingLayoutMatches(int frameWidth, int frameHeight) {
        synchronized (lock) {
            if (!running || stopping || layoutConfig == null) {
                return false;
            }
            if (frameWidth == captureWidth && frameHeight == captureHeight) {
                return true;
            }
        }
        ValidationResult<com.abrenoch.wledgrabber.common.led.CaptureResizePlanner.Plan> planned =
                com.abrenoch.wledgrabber.common.led.CaptureResizePlanner.plan(
                        layoutConfig, physicalCount, frameWidth, frameHeight,
                        captureMaxDimension, captureWidth, captureHeight, captureGeneration);
        if (!planned.isValid()) {
            return false;
        }
        if (!planned.value().changed()) {
            return true;
        }
        synchronized (lock) {
            if (!running || stopping) {
                return false;
            }
            layout = planned.value().layout();
            captureWidth = planned.value().width();
            captureHeight = planned.value().height();
            captureGeneration = (int) planned.value().generation();
            hasSample = false;
            lastFrameAt = 0;
            sampler.resetQualityState();
            sceneFrames.resize(captureGeneration);
            if (sceneListener != null) {
                notifyActivity();
            }
        }
        return true;
    }

    private void stopHealthLoop() {
        if (healthTask != null) {
            healthTask.cancel(false);
            healthTask = null;
        }
        if (healthExecutor != null) {
            healthExecutor.shutdownNow();
            healthExecutor = null;
        }
    }

    /**
     * Rebuilds the sampling plan and swaps the ImageReader surface on the same
     * VirtualDisplay. Runs on the capture thread, so an in-flight old-generation
     * image finishes before the reader is replaced; old callbacks are rejected by
     * the generation check.
     */
    private void postResize(int sourceWidth, int sourceHeight, int densityDpi) {
        Handler handler = captureHandler;
        if (handler == null) {
            return;
        }
        handler.post(() -> applyCaptureSize(sourceWidth, sourceHeight, densityDpi));
    }

    private void applyCaptureSize(int sourceWidth, int sourceHeight, int densityDpi) {
        synchronized (lock) {
            if (!running || stopping || virtualDisplay == null
                    || layoutConfig == null || reader == null || captureHandler == null
                    || (sourceCoordinator != null && !sourceCoordinator.allowLocalProjectionFrame())) {
                return;
            }
        }
        ValidationResult<com.abrenoch.wledgrabber.common.led.CaptureResizePlanner.Plan> planned =
                com.abrenoch.wledgrabber.common.led.CaptureResizePlanner.plan(
                        layoutConfig, physicalCount, sourceWidth, sourceHeight,
                        captureMaxDimension, captureWidth, captureHeight, captureGeneration);
        if (!planned.isValid()) {
            mainHandler.post(() -> stopCapture("resize layout invalid"));
            return;
        }
        if (!planned.value().changed()) {
            return;
        }
        final int width = planned.value().width();
        final int height = planned.value().height();
        final int generation = (int) planned.value().generation();
        final CompiledLayout nextLayout = planned.value().layout();
        ImageReader replacement;
        try {
            replacement = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3);
        } catch (RuntimeException unavailable) {
            return;
        }
        replacement.setOnImageAvailableListener(
                source -> onImageAvailable(source, generation), captureHandler);
        VirtualDisplay display = virtualDisplay;
        try {
            display.resize(width, height, densityDpi);
            display.setSurface(replacement.getSurface());
        } catch (RuntimeException failed) {
            replacement.close();
            return;
        }
        synchronized (lock) {
            if (!running || stopping || display != virtualDisplay) { replacement.close(); return; }
            ImageReader previous = reader;
            reader = replacement;
            layout = nextLayout;
            captureWidth = width;
            captureHeight = height;
            captureDensityDpi = densityDpi;
            captureGeneration = generation;
            if (previous != null) {
                previous.setOnImageAvailableListener(null, null);
                previous.close();
            }
            hasSample = false;
            lastFrameAt = 0;
            sampler.resetQualityState();
            sceneFrames.resize(generation);
            if (sceneListener != null) notifyActivity();
        }
    }

    private void stopDisplayListener() {
        if (displayManager != null && displayListener != null) {
            try {
                displayManager.unregisterDisplayListener(displayListener);
            } catch (IllegalArgumentException ignored) {
                // Already unregistered.
            }
        }
        displayListener = null;
        displayManager = null;
    }

    private void onImageAvailable(ImageReader source, int generation) {
        boolean suppressedByPs5;
        synchronized (lock) {
            if (!running || stopping || source != reader || generation != captureGeneration) {
                return;
            }
            suppressedByPs5 = sourceCoordinator != null
                    && !sourceCoordinator.allowLocalProjectionFrame();
        }
        long now = System.currentTimeMillis();
        if (suppressedByPs5 || now - lastFrameAt < 1000L / frameRate) {
            Image skipped = null;
            try {
                skipped = source.acquireLatestImage();
            } catch (IllegalStateException ignored) {
            } finally {
                if (skipped != null) {
                    skipped.close();
                }
            }
            return;
        }
        lastFrameAt = now;
        Image image = null;
        long sampleStartNanos = System.nanoTime();
        try {
            image = source.acquireLatestImage();
            if (image == null) {
                return;
            }
            long capturedNanos = image.getTimestamp();
            if (capturedNanos > 0) {
                long ageMicros = (System.nanoTime() - capturedNanos) / 1000;
                if (ageMicros >= 0 && ageMicros < 5_000_000L) {
                    captureAgeMicros.recordMicros(ageMicros);
                }
            }
            ValidationResult<PlaneView> plane = ImagePlaneView.from(image);
            if (!plane.isValid()) {
                return;
            }
            boolean offered = renderFrame(plane.value(), source, generation, now);
            samplingMicros.recordMicros((System.nanoTime() - sampleStartNanos) / 1000);
            if (offered) {
                long nowMicros = System.nanoTime() / 1000;
                if (lastSentAtMicros != 0) {
                    sendIntervalMicros.recordMicros(nowMicros - lastSentAtMicros);
                }
                lastSentAtMicros = nowMicros;
                logCaptureMetricsIfDue();
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "frame dropped", e);
        } finally {
            if (image != null) {
                image.close();
            }
        }
    }

    private boolean offerPayload(byte[] payload, long now) {
        FramePool pool = framePool;
        LedStreamer target = streamer;
        CompiledLayout current = layout;
        if (pool == null || target == null || current == null || payload == null) {
            return false;
        }
        FrameLease lease = pool.acquire(epoch, current.generation(), now, channels, physicalCount);
        if (lease != null) {
            System.arraycopy(payload, 0, lease.data(), 0, payload.length);
            return target.offer(lease);
        }
        return false;
    }

    /** Emits the QA-2 timing evidence every 300 sent frames and resets the window. */
    private void logCaptureMetricsIfDue() {
        if (sendIntervalMicros.size() < 300) {
            return;
        }
        Log.i(TAG, String.format(java.util.Locale.US,
                "qa2 sampling_us p50=%d p95=%d p99=%d max=%d n=%d; "
                        + "capture_age_us p50=%d p95=%d p99=%d max=%d n=%d; "
                        + "interval_us p50=%d p95=%d p99=%d max=%d n=%d",
                samplingMicros.percentileMicros(50), samplingMicros.percentileMicros(95),
                samplingMicros.percentileMicros(99), samplingMicros.maxMicros(),
                samplingMicros.size(),
                captureAgeMicros.percentileMicros(50),
                captureAgeMicros.percentileMicros(95),
                captureAgeMicros.percentileMicros(99), captureAgeMicros.maxMicros(),
                captureAgeMicros.size(),
                sendIntervalMicros.percentileMicros(50), sendIntervalMicros.percentileMicros(95),
                sendIntervalMicros.percentileMicros(99), sendIntervalMicros.maxMicros(),
                sendIntervalMicros.size()));
        samplingMicros.reset();
        captureAgeMicros.reset();
        sendIntervalMicros.reset();
        lastSentAtMicros = 0;
    }

    private void stopCapture(String reason) {
        boolean writerOwned;
        synchronized (lock) {
            if (stopping) {
                return;
            }
            Log.i(TAG, "capture stopping: " + reason);
            writerOwned = running;
            stopping = true;
            running = false;
            sceneFrames.stop();
            if (sceneListener != null) {
                sceneStore.remove(sceneListener);
                sceneListener = null;
                sceneStore = null;
            }
        }
        captureSession.beginStop();
        closePs5Sources();
        stopHealthLoop();
        sourceCoordinator = null;
        ps5Pairing = null;
        ps5ConfiguredHost = "";
        ps5PendingHost = "";
        ps5FrameInFlight.set(false);
        if (streamer != null) {
            LedStreamer.StopResult stop = streamer.stop(reason);
            // A completed or timed-out release has a displayable result; a timeout
            // must surface as UNCONFIRMED rather than as "no result".
            releaseKnown = stop != null && (stop.releaseCalled() || stop.timedOut());
            releaseConfirmed = stop != null && stop.releaseCalled() && stop.releaseOk();
            streamer = null;
        }
        stopDisplayListener();
        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }
        if (reader != null) {
            reader.setOnImageAvailableListener(null, null);
            reader.close();
            reader = null;
        }
        if (projection != null) {
            projection.unregisterCallback(projectionCallback);
            projection.stop();
            projection = null;
        }
        if (captureThread != null) {
            captureThread.quitSafely();
            captureThread = null;
            captureHandler = null;
        }
        session = null;
        observationStale = false;
        if (!writerOwned) {
            closeUnstartedOutput();
        }
        sink = null;
        httpClient = null;
        sampler = null;
        quality = QualitySettings.OFF;
        framePool = null;
        layout = null;
        scratch = null;
        lastFrame = null;
        notifyActivity();
        captureSession.stopCompleted();
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private boolean startForegroundSafely(boolean projectionGranted) {
        try {
            int type = 0;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                type = projectionGranted
                        ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                        : ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type);
            return true;
        } catch (RuntimeException e) {
            startError = "foreground start failed: " + e.getMessage();
            notifyActivity();
            return false;
        }
    }

    private android.app.Notification buildNotification() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        WledNotification notification = new WledNotification(this, manager);
        Intent exit = new Intent(this, WledScreenService.class).setAction(ACTION_EXIT);
        notification.setAction(NOTIFICATION_EXIT_INTENT_ID,
                getString(R.string.notification_exit_button), exit);
        return notification.buildNotification();
    }

    private void failStarted(String error) {
        Log.w(TAG, "capture start failed: " + error);
        captureSession.resetToIdle();
        startError = error;
        stopDisplayListener();
        closePs5Sources();
        stopHealthLoop();
        sourceCoordinator = null;
        ps5Pairing = null;
        ps5ConfiguredHost = "";
        ps5PendingHost = "";
        ps5FrameInFlight.set(false);
        if (session != null) {
            // Nothing was streamed; invalidate without sending off to the device.
            session.invalidate();
            session = null;
        }
        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }
        if (reader != null) {
            reader.setOnImageAvailableListener(null, null);
            reader.close();
            reader = null;
        }
        if (projection != null) {
            projection.unregisterCallback(projectionCallback);
            projection.stop();
            projection = null;
        }
        if (captureThread != null) {
            captureThread.quitSafely();
            captureThread = null;
            captureHandler = null;
        }
        if (streamer != null) {
            streamer.stop("start failed");
            streamer = null;
        }
        closeUnstartedOutput();
        framePool = null;
        layout = null;
        scratch = null;
        lastFrame = null;
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        notifyActivity();
        stopSelf();
    }

    private void failStart(String error) {
        Log.w(TAG, "capture start rejected: " + error);
        captureSession.resetToIdle();
        startError = error;
        notifyActivity();
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void closePs5Sources() {
        Ps5MediaCodecFrameSource activePs5;
        Ps5MediaCodecFrameSource pendingPs5;
        synchronized (lock) {
            activePs5 = ps5FrameSource;
            pendingPs5 = connectingPs5Source;
            ps5FrameSource = null;
            connectingPs5Source = null;
        }
        if (pendingPs5 != null) {
            pendingPs5.close();
        }
        if (activePs5 != null && activePs5 != pendingPs5) {
            activePs5.close();
        }
    }

    private void closeUnstartedOutput() {
        if (sink != null) {
            sink.close();
            sink = null;
        }
        if (httpClient != null) {
            httpClient.close();
            httpClient = null;
        }
        outputCoordinator.release(OutputOwner.CAPTURE, OUTPUT_OWNER_ID, outputEpoch);
    }

    private void notifyActivity() {
        synchronized (lock) {
            Intent intent = new Intent(BROADCAST_FILTER);
            intent.putExtra(BROADCAST_SCENE_SEQUENCE, STATUS_SEQUENCE.incrementAndGet());
            intent.putExtra(BROADCAST_SCENE_EPOCH, epoch);
            intent.putExtra(BROADCAST_SCENE_APPLIED, running ? sceneFrames.applied() : -1L);
            intent.putExtra(BROADCAST_TAG, running);
            intent.putExtra(BROADCAST_ERROR, startError);
            intent.putExtra(BROADCAST_RELEASE_KNOWN, releaseKnown);
            intent.putExtra(BROADCAST_RELEASE_CONFIRMED, releaseConfirmed);
            intent.putExtra(BROADCAST_OBSERVATION_STALE, observationStale);
            intent.putExtra(BROADCAST_OBSERVED_AT, lastObservedAt);
            intent.putExtra(BROADCAST_ACTIVE_SOURCE,
                    running && sourceCoordinator != null
                            ? sourceCoordinator.activeSource().name()
                            : CaptureSourceCoordinator.Source.NONE.name());
            intent.putExtra(BROADCAST_PS5_SERVER_SHUTDOWN, !running && ps5EndedByServerShutdown);
            LocalBroadcastManager.getInstance(this).sendBroadcast(intent);
        }
    }

    @Override
    public void onDestroy() {
        unregisterReceiver(powerReceiver);
        stopCapture("service destroyed");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
