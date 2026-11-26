package com.abrenoch.wledgrabber.tv;

import android.content.Intent;
import android.content.IntentFilter;

import androidx.core.content.ContextCompat;

import com.abrenoch.wledgrabber.common.WledGrabberApp;
import com.abrenoch.wledgrabber.common.performance.PerformanceMonitor;
import com.abrenoch.wledgrabber.common.startup.Ps5AutoReconnectMonitor;
import com.abrenoch.wledgrabber.common.startup.ScreenOnAutoStartReceiver;

/**
 * TV host binding. ACTION_SCREEN_ON cannot be declared in the manifest, so the
 * app process keeps a process-lifetime receiver: waking the TV may re-request
 * capture without waiting for a real reboot. The shared policy in
 * {@code AutomaticStart} still requires the user's choice, a completed setup,
 * a startable configuration, grants and no user stop in this boot.
 */
public class TvWledGrabberApp extends WledGrabberApp {
    private final ScreenOnAutoStartReceiver screenOnAutoStart = new ScreenOnAutoStartReceiver();

    @Override
    public void onCreate() {
        super.onCreate();
        ContextCompat.registerReceiver(this, screenOnAutoStart,
                new IntentFilter(Intent.ACTION_SCREEN_ON), ContextCompat.RECEIVER_NOT_EXPORTED);
        // Process-lifetime sampling so the performance history also covers
        // periods when only the capture service is alive.
        PerformanceMonitor.get(this).start();
        // Watch for paired LAN PS5 returning READY while the TV stays awake.
        Ps5AutoReconnectMonitor.get(this).start();
    }
}
