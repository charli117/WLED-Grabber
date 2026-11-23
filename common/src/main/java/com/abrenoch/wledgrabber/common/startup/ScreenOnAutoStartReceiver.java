package com.abrenoch.wledgrabber.common.startup;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Process-lifetime TV wake entry. ACTION_SCREEN_ON cannot be registered in the
 * manifest, so the host Application registers this receiver while its process
 * lives; nothing else restarts capture here. The shared policy in
 * {@link AutomaticStart} still decides whether a start is allowed.
 */
public final class ScreenOnAutoStartReceiver extends BroadcastReceiver {
    interface Request {
        boolean request(Context context);
    }

    private final Request request;

    public ScreenOnAutoStartReceiver() {
        this(AutomaticStart::request);
    }

    ScreenOnAutoStartReceiver(Request request) {
        this.request = request;
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent != null && Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
            request.request(context);
        }
    }
}
