package com.abrenoch.wledgrabber.common.views;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.abrenoch.wledgrabber.common.R;
import com.abrenoch.wledgrabber.common.capture.FramePool;
import com.abrenoch.wledgrabber.common.capture.LedStreamer;
import com.abrenoch.wledgrabber.common.capture.LedTestPattern;
import com.abrenoch.wledgrabber.common.capture.OutputOwner;
import com.abrenoch.wledgrabber.common.capture.OutputSessionCoordinator;
import com.abrenoch.wledgrabber.common.capture.TestPatternRunner;
import com.abrenoch.wledgrabber.common.capture.ScreenOffReceiver;
import com.abrenoch.wledgrabber.common.capture.TestPatternSession;
import com.abrenoch.wledgrabber.common.led.ClassicLedLayout;
import com.abrenoch.wledgrabber.common.led.CompiledLayout;
import com.abrenoch.wledgrabber.common.led.ConfigSnapshot;
import com.abrenoch.wledgrabber.common.led.Protocol;
import com.abrenoch.wledgrabber.common.led.RgbwMode;
import com.abrenoch.wledgrabber.common.network.wled.StateReadResult;
import com.abrenoch.wledgrabber.common.network.wled.UdpDatagramSink;
import com.abrenoch.wledgrabber.common.network.wled.WledHttpClient;
import com.abrenoch.wledgrabber.common.network.wled.WledFrameSink;
import com.abrenoch.wledgrabber.common.network.wled.WledSession;
import com.abrenoch.wledgrabber.common.util.ConfigErrorText;
import com.abrenoch.wledgrabber.common.util.ConfigRepository;
import com.abrenoch.wledgrabber.common.util.ConfigValidator;
import com.abrenoch.wledgrabber.common.util.Preferences;
import com.abrenoch.wledgrabber.common.util.PreferencesConfigStorage;
import com.abrenoch.wledgrabber.common.util.ValidationResult;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Shared 10-second TEST host using the single-writer streamer and fixed transport. */
public class TestPatternActivity extends AppCompatActivity {

    @Override
    protected void attachBaseContext(android.content.Context newBase) {
        super.attachBaseContext(
                com.abrenoch.wledgrabber.common.util.LocaleHelper.wrap(newBase));
    }
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ScreenOffReceiver powerReceiver = new ScreenOffReceiver(this::cancelIfRunning);
    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "wled-test-setup");
        thread.setDaemon(true);
        return thread;
    });
    private TextView status;
    private TestPatternRunner runner;
    private boolean started;
    private boolean stopped;
    private static final String OUTPUT_OWNER_ID = "test-pattern";

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (runner == null || !started) {
                return;
            }
            long now = SystemClock.elapsedRealtime();
            TestPatternSession.State state = runner.tick(now);
            status.setText(getString(R.string.wled_test_running,
                    runner.ledCount(), runner.remainingMillis(now)));
            if (state == TestPatternSession.State.RUNNING) {
                handler.postDelayed(this, 33);
            } else {
                finishOutput();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        status = new TextView(this);
        root.addView(status);
        setContentView(root);
        powerReceiver.register(this);
        if (savedInstanceState != null || !ScreenOffReceiver.isAwake(this)) {
            status.setText(R.string.wled_test_reopen);
            return;
        }

        ConfigRepository repository = new ConfigRepository(
                new PreferencesConfigStorage(new Preferences(this)), new ConfigValidator());
        ValidationResult<ConfigSnapshot> loaded = repository.load();
        ConfigSnapshot snapshot = repository.committedSnapshot();
        if (!loaded.isValid() || snapshot == null
                || !new ConfigValidator().validateForStart(snapshot).isValid()) {
            status.setText(R.string.wled_test_configure_device);
            return;
        }

        int physical = snapshot.device().physicalLedCount();
        ValidationResult<CompiledLayout> compiled = new ClassicLedLayout().compile(
                snapshot.layout(), physical, 640, 360);
        if (!compiled.isValid()) {
            status.setText(getString(R.string.wled_test_layout_invalid,
                    ConfigErrorText.describe(this, compiled.errors().get(0))));
            return;
        }

        int channels = snapshot.device().rgbwMode() == RgbwMode.RGBW ? 4 : 3;
        int port = channels == 4 || snapshot.device().protocol() == Protocol.DDP
                ? snapshot.device().ddpPort() : snapshot.device().udpPort();
        // DNS/socket setup runs off the main thread (§6.1); the TEST lease is
        // acquired inside the worker so a task dropped on destroy cannot leak it.
        OutputSessionCoordinator outputCoordinator = OutputSessionCoordinator.get();
        status.setText(R.string.wled_test_starting);
        worker.execute(() -> {
            if (!outputCoordinator.acquire(OutputOwner.TEST, OUTPUT_OWNER_ID)) {
                postStatus(getString(R.string.wled_test_output_busy));
                return;
            }
            long outputEpoch = outputCoordinator.epoch();
            final UdpDatagramSink udp;
            try {
                udp = new UdpDatagramSink(snapshot.device().host(), port);
            } catch (Exception e) {
                outputCoordinator.release(OutputOwner.TEST, OUTPUT_OWNER_ID, outputEpoch);
                postStatus(getString(R.string.wled_test_udp_failed, e.getMessage()));
                return;
            }
            FramePool pool = new FramePool(physical * channels);
            final String host = snapshot.device().host();
            final int httpPort = snapshot.device().httpPort();
            final WledHttpClient control = new WledHttpClient();
            WledFrameSink frameSink = new WledFrameSink(snapshot.device(), control, udp);
            LedStreamer streamer = new LedStreamer(pool, frameSink, outputCoordinator.releaseWhenDone(
                    OutputOwner.TEST, OUTPUT_OWNER_ID, outputEpoch, reason -> {
                        try (control; udp) {
                            boolean off = control.turnOff(host, httpPort);
                            StateReadResult stateRead = control.readState(host, httpPort);
                            return off && stateRead.isSuccess() && !stateRead.on() && !stateRead.live();
                        }
                    }), WledSession.RELEASE_BUDGET_MS);
            TestPatternRunner setupRunner = new TestPatternRunner(compiled.value(), channels,
                    snapshot.device().whiteMode(), streamer, pool,
                    System.currentTimeMillis(), TestPatternSession.DEFAULT_DURATION_MS);
            if (!setupRunner.start(LedTestPattern.Type.SIDES, 0, false,
                    SystemClock.elapsedRealtime())) {
                udp.close();
                control.close();
                outputCoordinator.release(OutputOwner.TEST, OUTPUT_OWNER_ID, outputEpoch);
                postStatus(getString(R.string.wled_test_start_failed));
                return;
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    setupRunner.cancel();
                    return;
                }
                runner = setupRunner;
                started = true;
                if (stopped || !ScreenOffReceiver.isAwake(this)) {
                    cancelIfRunning();
                    return;
                }
                handler.post(ticker);
            });
        });
    }

    private void postStatus(String text) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) {
                status.setText(text);
            }
        });
    }

    private void finishOutput() {
        started = false;
        LedStreamer.StopResult stop = runner.lastStop();
        int resultRes;
        switch (runner.state()) {
            case FINISHED:
                resultRes = R.string.wled_test_result_finished;
                break;
            case CANCELLED:
                resultRes = R.string.wled_test_result_cancelled;
                break;
            default:
                resultRes = R.string.wled_test_result_error;
                break;
        }
        String confirmation = getString(stop != null && stop.releaseOk()
                ? R.string.wled_test_release_confirmed
                : R.string.wled_test_release_unconfirmed);
        status.setText(getString(resultRes, confirmation));
        handler.removeCallbacks(ticker);
        // The writer owns its captured connections and lease even if stop timed out.
        runner = null;
    }

    private void cancelIfRunning() {
        if (started) {
            runner.cancel();
            finishOutput();
        }
    }

    @Override
    protected void onStop() {
        stopped = true;
        cancelIfRunning();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        unregisterReceiver(powerReceiver);
        super.onDestroy();
    }
}
