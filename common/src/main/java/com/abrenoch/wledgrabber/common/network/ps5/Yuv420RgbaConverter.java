package com.abrenoch.wledgrabber.common.network.ps5;

import com.abrenoch.wledgrabber.common.led.CaptureSizing;
import com.abrenoch.wledgrabber.common.led.PlaneView;
import com.abrenoch.wledgrabber.common.util.ValidationResult;

import java.nio.ByteBuffer;

/**
 * Pure-Java BT.601 YUV_420_888 to RGBA8888 converter producing a validated {@link PlaneView}
 * within {@link PlaneView#MAX_DIMENSION} so PS5 decoded frames feed the exact same
 * {@code LedColorSampler} + {@code FramePool} pipeline as {@code MediaProjection}.
 */
public final class Yuv420RgbaConverter {
    private Yuv420RgbaConverter() {
    }

    /**
     * Reusable per-slot conversion workspace that performs bulk row copies from native
     * {@link ByteBuffer} planes into heap {@code byte[]} buffers with precomputed X lookup
     * tables, avoiding millions of per-pixel JNI/direct-buffer calls on ARMv7 TV CPUs.
     */
    public static final class Workspace {
        private byte[] yRow = new byte[0];
        private byte[] uRow = new byte[0];
        private byte[] vRow = new byte[0];
        private byte[] rgbaBytes = new byte[0];
        private ByteBuffer rgbaView;
        private int[] sxY = new int[0];
        private int[] sxU = new int[0];
        private int[] sxV = new int[0];
        private int cachedSrcW;
        private int cachedDstW;
        private int cachedYPix;
        private int cachedUPix;
        private int cachedVPix;

        public PlaneView convertScaled(int sourceWidth, int sourceHeight, int maxDimension,
                                       ByteBuffer yBuffer, int yRowStride, int yPixelStride,
                                       ByteBuffer uBuffer, int uRowStride, int uPixelStride,
                                       ByteBuffer vBuffer, int vRowStride, int vPixelStride) {
            int budget = Math.min(PlaneView.MAX_DIMENSION, Math.max(1, maxDimension));
            CaptureSizing.Size target = CaptureSizing.fit(sourceWidth, sourceHeight, budget);
            int dstW = target.width();
            int dstH = target.height();
            int needed = dstW * dstH * 4;
            if (rgbaBytes.length < needed) {
                rgbaBytes = new byte[needed];
                rgbaView = ByteBuffer.wrap(rgbaBytes);
            }
            ensureLookupTables(sourceWidth, dstW, yPixelStride, uPixelStride, vPixelStride);

            int ySpan = (sourceWidth - 1) * yPixelStride + 1;
            int uvWidth = (sourceWidth + 1) >>> 1;
            int uSpan = (uvWidth - 1) * uPixelStride + 1;
            int vSpan = (uvWidth - 1) * vPixelStride + 1;
            if (yRow.length < ySpan) yRow = new byte[ySpan];
            if (uRow.length < uSpan) uRow = new byte[uSpan];
            if (vRow.length < vSpan) vRow = new byte[vSpan];

            int yBase = yBuffer.position();
            int uBase = uBuffer.position();
            int vBase = vBuffer.position();
            ByteBuffer yDup = yBuffer.duplicate();
            ByteBuffer uDup = uBuffer.duplicate();
            ByteBuffer vDup = vBuffer.duplicate();

            byte[] out = rgbaBytes;
            int[] yLut = sxY;
            int[] uLut = sxU;
            int[] vLut = sxV;
            int lastSy = -1;
            int lastUvSy = -1;
            int outIdx = 0;

            for (int dy = 0; dy < dstH; dy++) {
                int sy = (dy * sourceHeight) / dstH;
                if (sy != lastSy) {
                    yDup.position(yBase + sy * yRowStride);
                    yDup.get(yRow, 0, ySpan);
                    lastSy = sy;
                }
                int uvSy = sy >>> 1;
                if (uvSy != lastUvSy) {
                    uDup.position(uBase + uvSy * uRowStride);
                    uDup.get(uRow, 0, uSpan);
                    vDup.position(vBase + uvSy * vRowStride);
                    vDup.get(vRow, 0, vSpan);
                    lastUvSy = uvSy;
                }

                for (int dx = 0; dx < dstW; dx++) {
                    int yVal = yRow[yLut[dx]] & 0xff;
                    int uVal = uRow[uLut[dx]] & 0xff;
                    int vVal = vRow[vLut[dx]] & 0xff;

                    int c = yVal > 16 ? (yVal - 16) : 0;
                    int d = uVal - 128;
                    int e = vVal - 128;
                    int c298 = 298 * c + 128;

                    int r = (c298 + 409 * e) >> 8;
                    int g = (c298 - 100 * d - 208 * e) >> 8;
                    int b = (c298 + 516 * d) >> 8;

                    out[outIdx++] = (byte) (r < 0 ? 0 : (r > 255 ? 255 : r));
                    out[outIdx++] = (byte) (g < 0 ? 0 : (g > 255 ? 255 : g));
                    out[outIdx++] = (byte) (b < 0 ? 0 : (b > 255 ? 255 : b));
                    out[outIdx++] = (byte) 0xff;
                }
            }

            rgbaView.position(0);
            rgbaView.limit(needed);
            ValidationResult<PlaneView> result = PlaneView.create(
                    rgbaView, dstW, dstH, dstW * 4, 4, 0, 0, dstW, dstH);
            if (!result.isValid()) {
                throw new IllegalStateException("PlaneView invalid: " + result.errors());
            }
            return result.value();
        }

        byte[] lastRgbaBytes() {
            return rgbaBytes;
        }

        private void ensureLookupTables(int srcW, int dstW, int yPix, int uPix, int vPix) {
            if (cachedSrcW == srcW && cachedDstW == dstW
                    && cachedYPix == yPix && cachedUPix == uPix && cachedVPix == vPix) {
                return;
            }
            if (sxY.length < dstW) {
                sxY = new int[dstW];
                sxU = new int[dstW];
                sxV = new int[dstW];
            }
            for (int dx = 0; dx < dstW; dx++) {
                int sx = (dx * srcW) / dstW;
                int uvSx = sx >>> 1;
                sxY[dx] = sx * yPix;
                sxU[dx] = uvSx * uPix;
                sxV[dx] = uvSx * vPix;
            }
            cachedSrcW = srcW;
            cachedDstW = dstW;
            cachedYPix = yPix;
            cachedUPix = uPix;
            cachedVPix = vPix;
        }
    }

    public static PlaneView convert(int sourceWidth, int sourceHeight,
                                    ByteBuffer yBuffer, int yRowStride, int yPixelStride,
                                    ByteBuffer uBuffer, int uRowStride, int uPixelStride,
                                    ByteBuffer vBuffer, int vRowStride, int vPixelStride,
                                    ByteBuffer rgbaOut) {
        return convertScaled(sourceWidth, sourceHeight, PlaneView.MAX_DIMENSION,
                yBuffer, yRowStride, yPixelStride,
                uBuffer, uRowStride, uPixelStride,
                vBuffer, vRowStride, vPixelStride,
                rgbaOut);
    }

    public static PlaneView convertScaled(int sourceWidth, int sourceHeight, int maxDimension,
                                          ByteBuffer yBuffer, int yRowStride, int yPixelStride,
                                          ByteBuffer uBuffer, int uRowStride, int uPixelStride,
                                          ByteBuffer vBuffer, int vRowStride, int vPixelStride,
                                          ByteBuffer rgbaOut) {
        int budget = Math.min(PlaneView.MAX_DIMENSION, Math.max(1, maxDimension));
        CaptureSizing.Size target = CaptureSizing.fit(sourceWidth, sourceHeight, budget);
        int dstW = target.width();
        int dstH = target.height();
        int needed = dstW * dstH * 4;
        if (rgbaOut == null || rgbaOut.capacity() < needed) {
            throw new IllegalArgumentException("rgbaOut buffer too small for " + dstW + "x" + dstH);
        }

        int yBase = yBuffer.position();
        int uBase = uBuffer.position();
        int vBase = vBuffer.position();

        rgbaOut.clear();
        rgbaOut.limit(needed);

        int outIdx = 0;
        for (int dy = 0; dy < dstH; dy++) {
            int sy = (dy * sourceHeight) / dstH;
            int yRowOff = yBase + sy * yRowStride;
            int uvSy = sy >>> 1;
            int uRowOff = uBase + uvSy * uRowStride;
            int vRowOff = vBase + uvSy * vRowStride;

            for (int dx = 0; dx < dstW; dx++) {
                int sx = (dx * sourceWidth) / dstW;
                int uvSx = sx >>> 1;

                int yVal = yBuffer.get(yRowOff + sx * yPixelStride) & 0xff;
                int uVal = uBuffer.get(uRowOff + uvSx * uPixelStride) & 0xff;
                int vVal = vBuffer.get(vRowOff + uvSx * vPixelStride) & 0xff;

                // ITU-R BT.601 integer approximation (matches PS5 launchSpec yuvCoefficient=bt601)
                int c = Math.max(0, yVal - 16);
                int d = uVal - 128;
                int e = vVal - 128;

                int r = clampByte((298 * c + 409 * e + 128) >> 8);
                int g = clampByte((298 * c - 100 * d - 208 * e + 128) >> 8);
                int b = clampByte((298 * c + 516 * d + 128) >> 8);

                rgbaOut.put(outIdx++, (byte) r);
                rgbaOut.put(outIdx++, (byte) g);
                rgbaOut.put(outIdx++, (byte) b);
                rgbaOut.put(outIdx++, (byte) 0xff);
            }
        }
        rgbaOut.position(0);
        ValidationResult<PlaneView> result = PlaneView.create(
                rgbaOut, dstW, dstH, dstW * 4, 4, 0, 0, dstW, dstH);
        if (!result.isValid()) {
            throw new IllegalStateException("PlaneView invalid: " + result.errors());
        }
        return result.value();
    }

    private static int clampByte(int value) {
        if (value < 0) {
            return 0;
        }
        return Math.min(255, value);
    }
}
