package com.abrenoch.wledgrabber.common.fixtures;

import com.abrenoch.wledgrabber.common.util.ConfigStorage;
import com.abrenoch.wledgrabber.common.util.StoredConfig;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * In-memory {@link ConfigStorage} with an injectable write failure, so persistence
 * ordering and rollback can be exercised on the JVM without Android.
 */
public final class FakeConfigStorage implements ConfigStorage {
    private Map<String, String> values;
    private long revision;
    private boolean failWrite;
    private int writes;

    public FakeConfigStorage(Map<String, String> values, long revision) {
        this.values = new LinkedHashMap<>(values);
        this.revision = revision;
    }

    public void failWrites() {
        failWrite = true;
    }

    public int writes() {
        return writes;
    }

    public long revision() {
        return revision;
    }

    public Map<String, String> values() {
        return new LinkedHashMap<>(values);
    }

    @Override
    public StoredConfig load() {
        return new StoredConfig(values, revision);
    }

    @Override
    public boolean writeAll(Map<String, String> values, long revision) {
        writes++;
        if (failWrite) {
            return false;
        }
        this.values = new LinkedHashMap<>(values);
        this.revision = revision;
        return true;
    }
}