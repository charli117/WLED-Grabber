package com.abrenoch.wledgrabber.common.led;

/** Immutable capture configuration. */
public final class CaptureConfig {
    private final int maxDimension;
    private final int frameRate;
    private final boolean useAverageColor;
    private final boolean bootReminder;
    private final QualitySettings quality;
    private final boolean ps5Enabled;
    private final String ps5Host;

    public CaptureConfig(int maxDimension, int frameRate, boolean useAverageColor, boolean bootReminder) {
        this(maxDimension, frameRate, useAverageColor, bootReminder, QualitySettings.OFF, false, "");
    }

    public CaptureConfig(int maxDimension, int frameRate, boolean useAverageColor,
                         boolean bootReminder, QualitySettings quality) {
        this(maxDimension, frameRate, useAverageColor, bootReminder, quality, false, "");
    }

    public CaptureConfig(int maxDimension, int frameRate, boolean useAverageColor,
                         boolean bootReminder, QualitySettings quality,
                         boolean ps5Enabled, String ps5Host) {
        this.maxDimension = maxDimension;
        this.frameRate = frameRate;
        this.useAverageColor = useAverageColor;
        this.bootReminder = bootReminder;
        this.quality = quality == null ? QualitySettings.OFF : quality;
        this.ps5Enabled = ps5Enabled;
        this.ps5Host = ps5Host == null ? "" : ps5Host.trim();
    }

    public int maxDimension() {
        return maxDimension;
    }

    public int frameRate() {
        return frameRate;
    }

    public boolean useAverageColor() {
        return useAverageColor;
    }

    public boolean bootReminder() {
        return bootReminder;
    }

    /** SMP-3 switches; {@link QualitySettings#OFF} when no enhancement is enabled. */
    public QualitySettings quality() {
        return quality;
    }

    public boolean ps5Enabled() {
        return ps5Enabled;
    }

    public String ps5Host() {
        return ps5Host;
    }
}
