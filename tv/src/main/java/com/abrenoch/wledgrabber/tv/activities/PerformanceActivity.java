package com.abrenoch.wledgrabber.tv.activities;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

import androidx.fragment.app.FragmentActivity;

import com.abrenoch.wledgrabber.common.performance.PerformanceHistory;
import com.abrenoch.wledgrabber.common.performance.PerformanceMonitor;
import com.abrenoch.wledgrabber.common.performance.PerformanceSample;
import com.abrenoch.wledgrabber.common.util.LocaleHelper;
import com.abrenoch.wledgrabber.tv.R;
import com.abrenoch.wledgrabber.tv.views.PerformanceChartView;

import java.util.List;
import java.util.Locale;

/**
 * Read-only performance page: a live CPU/memory row refreshed every second
 * while resumed, plus two 24-hour charts that redraw only when the history
 * version changes. All reads go through the monitor's background thread.
 */
public class PerformanceActivity extends FragmentActivity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private PerformanceChartView memoryChart;
    private PerformanceChartView cpuChart;
    private TextView realtime;
    private int lastVersion = -1;
    private boolean live;

    private final Runnable liveTick = new Runnable() {
        @Override
        public void run() {
            if (!live) {
                return;
            }
            PerformanceMonitor monitor = PerformanceMonitor.get(PerformanceActivity.this);
            monitor.liveSample((cpuPercent, memoryKb) -> {
                if (live) {
                    realtime.setText(getString(R.string.tv_performance_realtime,
                            cpuText(cpuPercent), memoryText(memoryKb)));
                }
            });
            PerformanceHistory history = monitor.history();
            int version = history.version();
            if (version != lastVersion) {
                lastVersion = version;
                List<PerformanceSample> samples = history.snapshot();
                long now = System.currentTimeMillis();
                memoryChart.update(PerformanceChartView.MODE_MEMORY, samples, now);
                cpuChart.update(PerformanceChartView.MODE_CPU, samples, now);
            }
            ui.postDelayed(this, 1000);
        }
    };

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_performance);
        memoryChart = findViewById(R.id.performance_chart_memory);
        cpuChart = findViewById(R.id.performance_chart_cpu);
        realtime = findViewById(R.id.performance_realtime);
        realtime.setText(getString(R.string.tv_performance_realtime,
                cpuText(Float.NaN), memoryText(-1)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        live = true;
        ui.post(liveTick);
    }

    @Override
    protected void onPause() {
        live = false;
        ui.removeCallbacks(liveTick);
        super.onPause();
    }

    private static String cpuText(float cpuPercent) {
        return Float.isNaN(cpuPercent) ? "—" : String.format(Locale.US, "%.1f%%", cpuPercent);
    }

    private static String memoryText(int memoryKb) {
        return memoryKb < 0 ? "—" : String.format(Locale.US, "%.0f MB", memoryKb / 1024f);
    }
}