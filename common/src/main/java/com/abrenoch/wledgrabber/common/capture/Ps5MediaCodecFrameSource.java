package com.abrenoch.wledgrabber.common.capture;

import android.graphics.ImageFormat;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Build;
import android.util.Log;

import com.abrenoch.wledgrabber.common.led.PlaneView;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5PairingRecord;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5StreamSession;
import com.abrenoch.wledgrabber.common.network.ps5.Yuv420RgbaConverter;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Low-latency H.264 decoder bridge wrapping {@link Ps5StreamSession} and Android
 * {@link MediaCodec} to emit latest-wins {@link PlaneView} RGBA frames directly
 * into {@code WledScreenService}'s shared {@code LedColorSampler} pipeline.
 *
 * <p>Decouples Takion UDP packet reception from MediaCodec decode/YUV conversion,
 * drains all ready output buffers keeping only the freshest frame, and scales to
 * {@value #PS5_SAMPLE_MAX_DIMENSION}px for sub-2ms conversion on ARMv7 Android TVs.</p>
 */
public final class Ps5MediaCodecFrameSource implements AutoCloseable {
    private static final String TAG = "Ps5FrameSource";
    private static final String MIME_AVC = "video/avc";
    /** 240x135 preserves ~30 pixels/LED on 274-LED strips while cutting YUV+sampling CPU ~7x. */
    static final int PS5_SAMPLE_MAX_DIMENSION = 240;
    private static final int ACCESS_UNIT_QUEUE_CAPACITY = 8;

    public interface Callback {
        void onFrame(PlaneView planeView, long timestampNanos);

        void onStreamStopped(String reason);
    }

    private static final class DecodeJob {
        final boolean isConfig;
        final int width;
        final int height;
        final byte[] data;
        final int length;
        final long arrivalNanos;

        DecodeJob(boolean isConfig, int width, int height, byte[] data, int length, long arrivalNanos) {
            this.isConfig = isConfig;
            this.width = width;
            this.height = height;
            this.data = data;
            this.length = length;
            this.arrivalNanos = arrivalNanos;
        }
    }

    private final Ps5PairingRecord pairing;
    private final int sampleMaxDimension;
    private final int targetFrameRate;
    private final Callback callback;
    private final Object decoderLock = new Object();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final ArrayBlockingQueue<DecodeJob> decodeQueue =
            new ArrayBlockingQueue<>(ACCESS_UNIT_QUEUE_CAPACITY);
    private final Yuv420RgbaConverter.Workspace[] workspaceRing = new Yuv420RgbaConverter.Workspace[]{
            new Yuv420RgbaConverter.Workspace(),
            new Yuv420RgbaConverter.Workspace()
    };

    private Ps5StreamSession session;
    private Thread decodeThread;
    private MediaCodec decoder;
    private final MediaCodec.BufferInfo outputInfo = new MediaCodec.BufferInfo();
    private int workspaceSlot;
    private final long minFrameIntervalNanos;
    private long lastEmittedNanos;

    // Lightweight diagnostic counters logged once every 300 frames
    private int diagCount;
    private long diagCodecUsSum;
    private long diagYuvUsSum;
    private int diagDroppedOutput;
    private int diagDroppedQueue;
    private int diagSrcW;
    private int diagSrcH;

    public Ps5MediaCodecFrameSource(Ps5PairingRecord pairing, int maxDimension,
                                    int targetFrameRate, Callback callback) {
        if (pairing == null || callback == null) {
            throw new IllegalArgumentException("pairing and callback are required");
        }
        this.pairing = pairing;
        int capped = Math.min(PlaneView.MAX_DIMENSION, Math.max(64, maxDimension));
        this.sampleMaxDimension = Math.min(capped, PS5_SAMPLE_MAX_DIMENSION);
        this.targetFrameRate = Math.max(1, Math.min(60, targetFrameRate));
        this.callback = callback;
        // PS5 already paces the stream at 60/30 fps; avoid dropping jittered 60fps frames.
        this.minFrameIntervalNanos = this.targetFrameRate >= 60
                ? 0L : (850_000_000L / this.targetFrameRate);
    }

    public boolean start() {
        if (closed.get()) {
            return false;
        }
        decodeThread = new Thread(this::runDecodeLoop, "ps5-decode");
        decodeThread.setDaemon(true);
        decodeThread.start();

        Ps5StreamSession.Config cfg = Ps5StreamSession.Config.lanDefaults(targetFrameRate);
        session = new Ps5StreamSession(pairing, cfg, new Ps5StreamSession.Listener() {
            @Override
            public void onVideoConfig(int width, int height, byte[] codecHeader) {
                byte[] copy = codecHeader == null ? new byte[0]
                        : Arrays.copyOf(codecHeader, codecHeader.length);
                decodeQueue.clear();
                decodeQueue.offer(new DecodeJob(true, width, height, copy, copy.length, System.nanoTime()));
            }

            @Override
            public void onVideoAccessUnit(int frameIndex, byte[] data, int length) {
                if (closed.get() || length <= 0) {
                    return;
                }
                DecodeJob job = new DecodeJob(false, 0, 0,
                        Arrays.copyOf(data, length), length, System.nanoTime());
                if (!decodeQueue.offer(job)) {
                    // Queue saturated: drop stale pending AUs so UDP thread never stalls.
                    diagDroppedQueue += decodeQueue.size();
                    decodeQueue.clear();
                    decodeQueue.offer(job);
                }
            }

            @Override
            public void onDisconnected(String reason) {
                if (!closed.get()) {
                    callback.onStreamStopped(reason);
                }
            }
        });
        if (!session.start()) {
            Log.w(TAG, "PS5 session start failed: " + session.lastError());
            close();
            return false;
        }
        return true;
    }

    private void runDecodeLoop() {
        while (!closed.get()) {
            DecodeJob job;
            try {
                job = decodeQueue.poll(50, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            if (closed.get()) {
                break;
            }
            if (job == null) {
                synchronized (decoderLock) {
                    if (decoder != null) {
                        drainLatestDecodedFrameLocked();
                    }
                }
                continue;
            }
            if (job.isConfig) {
                configureDecoder(job.width, job.height, job.data);
            } else {
                feedAccessUnit(job.data, job.length, job.arrivalNanos);
            }
        }
    }

    private void configureDecoder(int width, int height, byte[] codecHeader) {
        synchronized (decoderLock) {
            if (closed.get()) {
                return;
            }
            releaseDecoderLocked();
            diagSrcW = width;
            diagSrcH = height;
            try {
                MediaFormat format = buildFormat(width, height, codecHeader, true);
                decoder = MediaCodec.createDecoderByType(MIME_AVC);
                decoder.configure(format, null, null, 0);
                decoder.start();
                Log.i(TAG, "Configured low-latency AVC decoder " + decoder.getName()
                        + " for " + width + "x" + height + " -> maxDim=" + sampleMaxDimension);
                if (codecHeader != null && codecHeader.length > 0) {
                    feedAccessUnitLocked(codecHeader, codecHeader.length,
                            MediaCodec.BUFFER_FLAG_CODEC_CONFIG, System.nanoTime());
                }
            } catch (Exception e) {
                Log.w(TAG, "Low-latency MediaCodec configure failed, retrying standard format", e);
                releaseDecoderLocked();
                try {
                    MediaFormat fallback = buildFormat(width, height, codecHeader, false);
                    decoder = MediaCodec.createDecoderByType(MIME_AVC);
                    decoder.configure(fallback, null, null, 0);
                    decoder.start();
                    if (codecHeader != null && codecHeader.length > 0) {
                        feedAccessUnitLocked(codecHeader, codecHeader.length,
                                MediaCodec.BUFFER_FLAG_CODEC_CONFIG, System.nanoTime());
                    }
                } catch (IOException | RuntimeException fatal) {
                    Log.e(TAG, "Unable to initialize H.264 MediaCodec", fatal);
                    releaseDecoderLocked();
                }
            }
        }
    }

    private static MediaFormat buildFormat(int width, int height, byte[] codecHeader,
                                           boolean lowLatencyHints) {
        MediaFormat format = MediaFormat.createVideoFormat(
                MIME_AVC, Math.max(64, width), Math.max(64, height));
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
        if (lowLatencyHints) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                format.setInteger(MediaFormat.KEY_PRIORITY, 0);
                format.setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
            }
        }
        if (codecHeader != null && codecHeader.length > 0) {
            format.setByteBuffer("csd-0", ByteBuffer.wrap(
                    Arrays.copyOf(codecHeader, codecHeader.length)));
        }
        return format;
    }

    private void feedAccessUnit(byte[] data, int length, long arrivalNanos) {
        synchronized (decoderLock) {
            if (closed.get() || decoder == null) {
                return;
            }
            try {
                // Free ready output slots before dequeuing input so OMX never backpressures.
                drainLatestDecodedFrameLocked();
                feedAccessUnitLocked(data, length, 0, arrivalNanos);
                drainLatestDecodedFrameLocked();
            } catch (RuntimeException e) {
                Log.w(TAG, "MediaCodec decode step error", e);
            }
        }
    }

    private void feedAccessUnitLocked(byte[] data, int length, int flags, long arrivalNanos) {
        int inIndex = decoder.dequeueInputBuffer(5_000);
        if (inIndex < 0) {
            return;
        }
        ByteBuffer inBuf = decoder.getInputBuffer(inIndex);
        if (inBuf == null) {
            decoder.queueInputBuffer(inIndex, 0, 0, 0, 0);
            return;
        }
        inBuf.clear();
        int copyLen = Math.min(length, inBuf.remaining());
        inBuf.put(data, 0, copyLen);
        long ptsUs = arrivalNanos / 1000L;
        decoder.queueInputBuffer(inIndex, 0, copyLen, ptsUs, flags);
    }

    /**
     * Drains every ready decoded buffer immediately, releasing older superseded frames
     * without pixel conversion and converting only the single newest frame (latest-wins).
     */
    private void drainLatestDecodedFrameLocked() {
        int latestIndex = -1;
        long latestPtsUs = 0L;
        while (!closed.get()) {
            int outIndex = decoder.dequeueOutputBuffer(outputInfo, 0);
            if (outIndex < 0) {
                break;
            }
            if (latestIndex >= 0) {
                decoder.releaseOutputBuffer(latestIndex, false);
                diagDroppedOutput++;
            }
            latestIndex = outIndex;
            latestPtsUs = outputInfo.presentationTimeUs;
        }
        if (latestIndex < 0) {
            return;
        }
        try {
            long nowNanos = System.nanoTime();
            if (nowNanos - lastEmittedNanos < minFrameIntervalNanos) {
                return;
            }
            Image image = decoder.getOutputImage(latestIndex);
            if (image == null) {
                return;
            }
            try {
                if (image.getFormat() == ImageFormat.YUV_420_888
                        && image.getPlanes().length >= 3) {
                    long yuvStart = System.nanoTime();
                    Image.Plane y = image.getPlanes()[0];
                    Image.Plane u = image.getPlanes()[1];
                    Image.Plane v = image.getPlanes()[2];
                    android.graphics.Rect crop = image.getCropRect();
                    int srcW = (crop != null && crop.left == 0 && crop.width() > 0
                            && crop.width() <= image.getWidth())
                            ? crop.width() : image.getWidth();
                    int srcH = (crop != null && crop.top == 0 && crop.height() > 0
                            && crop.height() <= image.getHeight())
                            ? crop.height() : image.getHeight();
                    Yuv420RgbaConverter.Workspace ws = workspaceRing[workspaceSlot & 1];
                    workspaceSlot++;
                    PlaneView view = ws.convertScaled(
                            srcW, srcH, sampleMaxDimension,
                            y.getBuffer(), y.getRowStride(), y.getPixelStride(),
                            u.getBuffer(), u.getRowStride(), u.getPixelStride(),
                            v.getBuffer(), v.getRowStride(), v.getPixelStride());
                    long yuvEnd = System.nanoTime();
                    lastEmittedNanos = yuvEnd;

                    long arrivalNanos = latestPtsUs > 0 ? latestPtsUs * 1000L : yuvStart;
                    long codecUs = Math.max(0L, (yuvStart - arrivalNanos) / 1000L);
                    long yuvUs = (yuvEnd - yuvStart) / 1000L;
                    recordDiag(view.width(), view.height(), codecUs, yuvUs);

                    callback.onFrame(view, arrivalNanos);
                }
            } finally {
                image.close();
            }
        } finally {
            decoder.releaseOutputBuffer(latestIndex, false);
        }
    }

    private void recordDiag(int dstW, int dstH, long codecUs, long yuvUs) {
        diagCount++;
        diagCodecUsSum += codecUs;
        diagYuvUsSum += yuvUs;
        if (diagCount >= 300) {
            Log.i(TAG, String.format(Locale.US,
                    "ps5_perf src=%dx%d dst=%dx%d avg_codec_us=%d avg_yuv_us=%d dropped_out=%d dropped_q=%d n=%d",
                    diagSrcW, diagSrcH, dstW, dstH,
                    diagCodecUsSum / diagCount, diagYuvUsSum / diagCount,
                    diagDroppedOutput, diagDroppedQueue, diagCount));
            diagCount = 0;
            diagCodecUsSum = 0;
            diagYuvUsSum = 0;
            diagDroppedOutput = 0;
            diagDroppedQueue = 0;
        }
    }

    private void releaseDecoderLocked() {
        if (decoder != null) {
            try {
                decoder.stop();
            } catch (RuntimeException ignored) {
            }
            try {
                decoder.release();
            } catch (RuntimeException ignored) {
            }
            decoder = null;
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        decodeQueue.clear();
        if (session != null) {
            session.close();
            session = null;
        }
        if (decodeThread != null) {
            decodeThread.interrupt();
            try {
                decodeThread.join(500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            decodeThread = null;
        }
        synchronized (decoderLock) {
            releaseDecoderLocked();
        }
    }
}
