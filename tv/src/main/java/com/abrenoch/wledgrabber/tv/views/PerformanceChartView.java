package com.abrenoch.wledgrabber.tv.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

import androidx.core.content.ContextCompat;

import com.abrenoch.wledgrabber.common.performance.PerformanceChart;
import com.abrenoch.wledgrabber.common.performance.PerformanceHistory;
import com.abrenoch.wledgrabber.common.performance.PerformanceSample;
import com.abrenoch.wledgrabber.tv.R;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Draws one 24-hour metric line (memory or CPU) on a fixed time window. All
 * segmentation and axis math lives in the JVM-tested {@link PerformanceChart};
 * this view only maps the result to pixels. Segments, axis labels and time
 * labels are precomputed in {@link #update} so a redraw never recomputes or
 * allocates (design §8). Gaps in the samples break the line instead of
 * interpolating across a dead process, and a lone sample renders as a dot so
 * it stays visible.
 */
public class PerformanceChartView extends View {
    public static final int MODE_MEMORY = 0;
    public static final int MODE_CPU = 1;
    private static final int MAX_POINTS = 720;

    private static final int COLOR_EMPTY = 0xFF757575;

    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emptyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Date labelDate = new Date();
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm", Locale.US);
    private final float density;
    private final String emptyText;
    private final int memoryColor;
    private final int cpuColor;
    private final String[] timeLabels = new String[5];
    private final String[] axisLabels = new String[3];

    private int mode = MODE_MEMORY;
    private long windowEndMs;
    private List<List<PerformanceSample>> segments = Collections.emptyList();
    private float axisMax;

    public PerformanceChartView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        float scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        memoryColor = ContextCompat.getColor(context, R.color.colorAccent);
        cpuColor = ContextCompat.getColor(context, R.color.colorPrimaryLight);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(2 * density);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        dotPaint.setStyle(Paint.Style.FILL);
        gridPaint.setColor(ContextCompat.getColor(context, R.color.colorPrimaryDark));
        gridPaint.setStrokeWidth(density);
        labelPaint.setColor(cpuColor);
        labelPaint.setTextSize(16 * scaledDensity);
        emptyPaint.setColor(COLOR_EMPTY);
        emptyPaint.setTextSize(18 * scaledDensity);
        emptyPaint.setTextAlign(Paint.Align.CENTER);
        emptyText = getResources().getString(R.string.tv_performance_no_data);
        update(MODE_MEMORY, Collections.emptyList(), 0L);
    }

    /** Precomputes everything size-independent once per history version; onDraw only maps to pixels. */
    public void update(int mode, List<PerformanceSample> samples, long windowEndMs) {
        this.mode = mode;
        this.windowEndMs = windowEndMs;
        int color = mode == MODE_MEMORY ? memoryColor : cpuColor;
        linePaint.setColor(color);
        dotPaint.setColor(color);
        List<List<PerformanceSample>> raw = mode == MODE_MEMORY
                ? PerformanceChart.memorySegments(samples)
                : PerformanceChart.cpuSegments(samples);
        List<List<PerformanceSample>> reduced = new ArrayList<>(raw.size());
        for (List<PerformanceSample> segment : raw) {
            reduced.add(PerformanceChart.downsample(segment, MAX_POINTS));
        }
        segments = reduced;
        axisMax = mode == MODE_MEMORY ? PerformanceChart.memoryAxisMaxKb(samples) : 100f;
        axisLabels[0] = yLabel(0, axisMax);
        axisLabels[1] = yLabel(axisMax / 2f, axisMax);
        axisLabels[2] = yLabel(axisMax, axisMax);
        long windowStart = windowEndMs - PerformanceHistory.RETENTION_MS;
        for (int i = 0; i <= 4; i++) {
            labelDate.setTime(windowStart + PerformanceHistory.RETENTION_MS * i / 4);
            timeLabels[i] = timeFormat.format(labelDate);
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float left = 72 * density;
        float top = 8 * density;
        float right = getWidth() - 16 * density;
        float bottom = getHeight() - 28 * density;
        if (right <= left || bottom <= top) {
            return;
        }
        float plotWidth = right - left;
        float plotHeight = bottom - top;
        long windowStart = windowEndMs - PerformanceHistory.RETENTION_MS;

        for (int i = 0; i <= 4; i++) {
            float y = bottom - plotHeight * i / 4f;
            canvas.drawLine(left, y, right, y, gridPaint);
        }
        labelPaint.setTextAlign(Paint.Align.RIGHT);
        float labelX = left - 8 * density;
        float baselineAdjust = labelPaint.getTextSize() / 3f;
        canvas.drawText(axisLabels[0], labelX, bottom + baselineAdjust, labelPaint);
        canvas.drawText(axisLabels[1], labelX,
                bottom - plotHeight / 2f + baselineAdjust, labelPaint);
        canvas.drawText(axisLabels[2], labelX, top + baselineAdjust, labelPaint);

        for (int i = 0; i <= 4; i++) {
            float x = left + plotWidth * i / 4f;
            labelPaint.setTextAlign(i == 4 ? Paint.Align.RIGHT : Paint.Align.CENTER);
            canvas.drawText(timeLabels[i], x, getHeight() - 6 * density, labelPaint);
        }

        if (segments.isEmpty()) {
            canvas.drawText(emptyText, left + plotWidth / 2f, top + plotHeight / 2f, emptyPaint);
            return;
        }
        for (List<PerformanceSample> points : segments) {
            if (points.size() == 1) {
                PerformanceSample sample = points.get(0);
                canvas.drawCircle(x(sample, windowStart, left, plotWidth),
                        y(sample, axisMax, bottom, plotHeight), 3 * density, dotPaint);
                continue;
            }
            path.rewind();
            for (int i = 0; i < points.size(); i++) {
                PerformanceSample sample = points.get(i);
                float x = x(sample, windowStart, left, plotWidth);
                float y = y(sample, axisMax, bottom, plotHeight);
                if (i == 0) {
                    path.moveTo(x, y);
                } else {
                    path.lineTo(x, y);
                }
            }
            canvas.drawPath(path, linePaint);
        }
    }

    private static float x(PerformanceSample sample, long windowStart, float left, float width) {
        // The oldest retained sample can predate the draw-time window by up to
        // one sampling interval; keep it inside the plot area.
        float x = left + (sample.wallClockMs() - windowStart)
                / (float) PerformanceHistory.RETENTION_MS * width;
        return Math.max(left, Math.min(left + width, x));
    }

    private float y(PerformanceSample sample, float axisMax, float bottom, float height) {
        float value = mode == MODE_MEMORY ? sample.memoryKb() : sample.cpuPercent();
        return bottom - Math.min(1f, Math.max(0f, value / axisMax)) * height;
    }

    private String yLabel(float value, float axisMax) {
        if (mode == MODE_CPU) {
            return value >= 100f ? "100%" : String.valueOf(Math.round(value));
        }
        int megabytes = Math.round(value / 1024f);
        return value >= axisMax ? megabytes + " MB" : String.valueOf(megabytes);
    }
}