package com.abrenoch.wledgrabber.common.startup;

import android.content.Context;

import com.abrenoch.wledgrabber.common.capture.CaptureSourceCoordinator;
import com.abrenoch.wledgrabber.common.led.CaptureConfig;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5ConsoleEndpoint;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5PairingRecord;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5PairingStore;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5Status;

/**
 * Shared background probe deciding whether a start gate ({@code StartCaptureActivity}
 * or {@code BootActivity}) can immediately activate a paired LAN PS5 source without
 * prompting for local {@code MediaProjection} consent.
 */
public final class Ps5StartupProbe {
    private Ps5StartupProbe() {
    }

    public static CaptureSourceCoordinator.Source preferredSource(
            Context context, CaptureConfig capture) {
        if (context == null || capture == null || !capture.ps5Enabled()) {
            return CaptureSourceCoordinator.Source.LOCAL_PROJECTION;
        }
        Ps5PairingRecord record = Ps5ConsoleEndpoint.loadPaired(
                Ps5PairingStore.fromContext(context), capture.ps5Host());
        if (record == null) {
            return CaptureSourceCoordinator.Source.LOCAL_PROJECTION;
        }
        Ps5Status status = Ps5ConsoleEndpoint.resolveEndpoint(record, capture.ps5Host()).status();
        return CaptureSourceCoordinator.chooseStartupSource(true, true, status, true);
    }
}
