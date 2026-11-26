package com.abrenoch.wledgrabber.common.startup;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.abrenoch.wledgrabber.common.capture.ScreenOffReceiver;

/**
 * Resumes automatic capture (prioritizing a paired, ready LAN PS5 source) after
 * an in-place APK reinstall or update ({@link Intent#ACTION_MY_PACKAGE_REPLACED}).
 * Kept separate from {@code WledBootReceiver} so boot-only contracts remain strict.
 */
public final class WledPackageReplacedReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        if (!Ps5ReconnectPolicy.shouldHandlePackageReplaced(
                intent.getAction(), ScreenOffReceiver.isAwake(context))) {
            return;
        }
        PendingResult pending = null;
        try {
            pending = goAsync();
        } catch (RuntimeException ignored) {
            // Non-broadcast invocation (e.g. direct test call) has no PendingResult.
        }
        try {
            Ps5AutoReconnectMonitor.get(context).onPackageReplaced(pending);
        } catch (RuntimeException failed) {
            if (pending != null) {
                try {
                    pending.finish();
                } catch (RuntimeException ignored) {
                }
            }
        }
    }
}
