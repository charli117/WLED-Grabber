package com.abrenoch.wledgrabber.common.performance;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PerformanceHistoryStoreTest {
    private static final long HOUR = 60 * 60 * 1000L;
    private static final long NOW = 1_700_000_000_000L;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void savedHistorySurvivesAReloadIncludingUnknownCpu() throws IOException {
        File file = folder.newFile("history.json");
        PerformanceHistory history = new PerformanceHistory();
        history.append(new PerformanceSample(NOW - 2 * HOUR, Float.NaN, 200 * 1024));
        history.append(new PerformanceSample(NOW - HOUR, 12.5f, 210 * 1024));
        PerformanceHistoryStore store = new PerformanceHistoryStore(file);
        assertTrue(store.save(history));

        List<PerformanceSample> loaded = new PerformanceHistoryStore(file).load(NOW).snapshot();
        assertEquals(2, loaded.size());
        assertEquals(NOW - 2 * HOUR, loaded.get(0).wallClockMs());
        assertTrue(Float.isNaN(loaded.get(0).cpuPercent()));
        assertEquals(200 * 1024, loaded.get(0).memoryKb());
        assertEquals(12.5f, loaded.get(1).cpuPercent(), 0.001f);
        assertEquals(210 * 1024, loaded.get(1).memoryKb());
    }

    @Test
    public void missingFileLoadsEmptyHistory() throws IOException {
        File file = new File(folder.newFolder(), "history.json");
        assertTrue(new PerformanceHistoryStore(file).load(NOW).snapshot().isEmpty());
    }

    @Test
    public void corruptFileLoadsEmptyInsteadOfCrashing() throws IOException {
        File file = folder.newFile("history.json");
        try (FileWriter writer = new FileWriter(file)) {
            writer.write("{this is not json");
        }
        assertTrue(new PerformanceHistoryStore(file).load(NOW).snapshot().isEmpty());
    }

    @Test
    public void loadPrunesSamplesOlderThan24Hours() throws IOException {
        File file = folder.newFile("history.json");
        PerformanceHistory history = new PerformanceHistory();
        history.append(new PerformanceSample(NOW - 25 * HOUR, 5f, 100 * 1024));
        history.append(new PerformanceSample(NOW - HOUR, 6f, 110 * 1024));
        PerformanceHistoryStore store = new PerformanceHistoryStore(file);
        assertTrue(store.save(history));

        List<PerformanceSample> loaded = new PerformanceHistoryStore(file).load(NOW).snapshot();
        assertEquals(1, loaded.size());
        assertEquals(NOW - HOUR, loaded.get(0).wallClockMs());
    }

    @Test
    public void secondSaveReplacesTheFirstAtomically() throws IOException {
        File file = folder.newFile("history.json");
        PerformanceHistoryStore store = new PerformanceHistoryStore(file);
        PerformanceHistory first = new PerformanceHistory();
        first.append(new PerformanceSample(NOW - HOUR, 1f, 100 * 1024));
        assertTrue(store.save(first));
        PerformanceHistory second = new PerformanceHistory();
        second.append(new PerformanceSample(NOW, 2f, 120 * 1024));
        assertTrue(store.save(second));

        List<PerformanceSample> loaded = new PerformanceHistoryStore(file).load(NOW).snapshot();
        assertEquals(1, loaded.size());
        assertEquals(NOW, loaded.get(0).wallClockMs());
        assertEquals(120 * 1024, loaded.get(0).memoryKb());
    }

    @Test
    public void nonFiniteCpuLoadsAsUnknownAndDoesNotPoisonLaterSaves() throws IOException {
        File file = folder.newFile("history.json");
        try (FileWriter writer = new FileWriter(file)) {
            writer.write("{\"v\":1,\"samples\":[{\"t\":" + NOW + ",\"c\":1e999,\"m\":102400}]}");
        }
        PerformanceHistory loaded = new PerformanceHistoryStore(file).load(NOW);
        assertEquals(1, loaded.snapshot().size());
        assertTrue(Float.isNaN(loaded.snapshot().get(0).cpuPercent()));
        assertTrue(new PerformanceHistoryStore(file).save(loaded));
    }

    @Test
    public void unknownFormatVersionLoadsEmpty() throws IOException {
        File file = folder.newFile("history.json");
        try (FileWriter writer = new FileWriter(file)) {
            writer.write("{\"v\":2,\"samples\":[{\"t\":" + NOW + ",\"c\":5,\"m\":102400}]}");
        }
        assertTrue(new PerformanceHistoryStore(file).load(NOW).snapshot().isEmpty());
    }

    @Test
    public void atomicSaveLeavesNoTemporaryFileBehind() throws IOException {
        File dir = folder.newFolder();
        File file = new File(dir, "history.json");
        PerformanceHistory history = new PerformanceHistory();
        history.append(new PerformanceSample(NOW, 10f, 100 * 1024));
        assertTrue(new PerformanceHistoryStore(file).save(history));
        String[] names = dir.list();
        assertEquals(1, names.length);
        assertEquals("history.json", names[0]);
    }
}