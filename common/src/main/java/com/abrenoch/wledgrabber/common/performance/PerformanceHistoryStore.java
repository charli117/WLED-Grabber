package com.abrenoch.wledgrabber.common.performance;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;

/**
 * File-backed persistence for the performance history, kept separate from the
 * config Preferences adapter: telemetry is display-only, so a missing or
 * corrupt file fails open to an empty history instead of blocking the app.
 * Writes go through a temp file + rename so a killed process never leaves a
 * half-written history. Uses java.io (not java.nio.file) for minSdk 21.
 */
public final class PerformanceHistoryStore {
    private static final int VERSION = 1;
    private final File file;

    public PerformanceHistoryStore(File file) {
        this.file = file;
    }

    public PerformanceHistory load(long nowMs) {
        PerformanceHistory history = new PerformanceHistory();
        if (!file.exists()) {
            return history;
        }
        try {
            JSONObject root = new JSONObject(read(file));
            if (root.optInt("v", -1) != VERSION) {
                return new PerformanceHistory();
            }
            JSONArray samples = root.getJSONArray("samples");
            for (int i = 0; i < samples.length(); i++) {
                JSONObject sample = samples.getJSONObject(i);
                double cpu = sample.optDouble("c", Double.NaN);
                if (Double.isInfinite(cpu)) {
                    cpu = Double.NaN;
                }
                history.append(new PerformanceSample(sample.getLong("t"),
                        Double.isNaN(cpu) ? Float.NaN : (float) cpu, sample.getInt("m")));
            }
            history.prune(nowMs);
            return history;
        } catch (IOException | JSONException e) {
            return new PerformanceHistory();
        }
    }

    public boolean save(PerformanceHistory history) {
        File tmp = new File(file.getPath() + ".tmp");
        try {
            JSONObject root = new JSONObject();
            root.put("v", VERSION);
            JSONArray samples = new JSONArray();
            for (PerformanceSample sample : history.snapshot()) {
                JSONObject entry = new JSONObject();
                entry.put("t", sample.wallClockMs());
                float cpu = sample.cpuPercent();
                if (!Float.isNaN(cpu) && !Float.isInfinite(cpu)) {
                    entry.put("c", (double) cpu);
                }
                entry.put("m", sample.memoryKb());
                samples.put(entry);
            }
            root.put("samples", samples);
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                return false;
            }
            try (Writer writer = new OutputStreamWriter(
                    new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
                writer.write(root.toString());
            }
            if (!tmp.renameTo(file)) {
                // Windows cannot rename over an existing target; POSIX never
                // takes this path, so atomicity holds where it matters.
                file.delete();
                if (!tmp.renameTo(file)) {
                    tmp.delete();
                    return false;
                }
            }
            return true;
        } catch (IOException | JSONException e) {
            tmp.delete();
            return false;
        }
    }

    private static String read(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }
}