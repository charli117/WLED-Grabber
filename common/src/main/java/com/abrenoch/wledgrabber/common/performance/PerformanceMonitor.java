package com.abrenoch.wledgrabber.common.performance;

import android.content.Context;
import android.os.Debug;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;

/**
 * Process-lifetime performance sampler. One background HandlerThread reads
 * cheap CPU counters and total PSS every 60 seconds, appends to the bounded
 * 24-hour history and persists every fifth sample. The TV host starts it in
 * Application.onCreate so sampling also covers periods when only the capture
 * service is alive; a dead process simply leaves an honest gap in the chart.
 * Live UI reads share the same reader path but keep their own delta state so
 * they never steal the history tick's CPU delta.
 */
public final class PerformanceMonitor {
    private static final String TAG = "PerformanceMonitor";
    private static final long SAMPLE_INTERVAL_MS = 60_000L;
    private static final int PERSIST_EVERY_SAMPLES = 5;

    private static PerformanceMonitor instance;

    private final PerformanceHistory history = new PerformanceHistory();
    private final PerformanceHistoryStore store;
    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler handler;
    private long prevCpuMs = -1;
    private long prevElapsedMs;
    private long livePrevCpuMs = -1;
    private long livePrevElapsedMs;
    private int samplesSincePersist;

    public static synchronized PerformanceMonitor get(Context context) {
        if (instance == null) {
            instance = new PerformanceMonitor(context.getApplicationContext());
        }
        return instance;
    }

    private PerformanceMonitor(Context context) {
        store = new PerformanceHistoryStore(
                new File(context.getFilesDir(), "performance/history.json"));
    }

    /** Idempotent; safe to call from Application.onCreate. */
    public synchronized void start() {
        if (handler != null) {
            return;
        }
        thread = new HandlerThread("perf-monitor", Process.THREAD_PRIORITY_BACKGROUND);
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(() -> {
            for (PerformanceSample sample : store.load(System.currentTimeMillis()).snapshot()) {
                history.append(sample);
            }
            tick();
        });
    }

    public PerformanceHistory history() {
        return history;
    }

    /** Reads current usage off the main thread and delivers it on the main thread. */
    public void liveSample(LiveSample callback) {
        Handler worker = handler;
        if (worker == null) {
            main.post(() -> callback.onSample(Float.NaN, -1));
            return;
        }
        worker.post(() -> {
            long elapsed = SystemClock.elapsedRealtime();
            long cpu = Process.getElapsedCpuTime();
            float percent = livePrevCpuMs < 0 ? Float.NaN
                    : PerformanceMath.cpuPercent(livePrevCpuMs, cpu, livePrevElapsedMs, elapsed,
                            Runtime.getRuntime().availableProcessors());
            livePrevCpuMs = cpu;
            livePrevElapsedMs = elapsed;
            int memoryKb = totalPssKb();
            main.post(() -> callback.onSample(percent, memoryKb));
        });
    }

    private void tick() {
        long elapsed = SystemClock.elapsedRealtime();
        long cpu = Process.getElapsedCpuTime();
        float percent = prevCpuMs < 0 ? Float.NaN
                : PerformanceMath.cpuPercent(prevCpuMs, cpu, prevElapsedMs, elapsed,
                        Runtime.getRuntime().availableProcessors());
        prevCpuMs = cpu;
        prevElapsedMs = elapsed;
        history.append(new PerformanceSample(System.currentTimeMillis(), percent, totalPssKb()));
        if (++samplesSincePersist >= PERSIST_EVERY_SAMPLES) {
            samplesSincePersist = 0;
            if (!store.save(history)) {
                Log.w(TAG, "performance history persist failed");
            }
        }
        handler.postDelayed(this::tick, SAMPLE_INTERVAL_MS);
    }

    private static int totalPssKb() {
        Debug.MemoryInfo info = new Debug.MemoryInfo();
        Debug.getMemoryInfo(info);
        return info.getTotalPss();
    }

    public interface LiveSample {
        void onSample(float cpuPercent, int memoryKb);
    }
}