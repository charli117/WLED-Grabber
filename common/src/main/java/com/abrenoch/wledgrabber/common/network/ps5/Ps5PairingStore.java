package com.abrenoch.wledgrabber.common.network.ps5;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Stores PS5 Remote Play pairing credentials outside the plain-text draft form so
 * {@code registKey} and {@code morning} are never exposed in UI text fields.
 */
public final class Ps5PairingStore {
    private static final String PREFS_NAME = "ps5_pairing";
    /** Shared across instances, mirroring {@code ConfigRepository.WRITE_LOCK}. */
    private static final Object WRITE_LOCK = new Object();
    private static final String KEY_HOST_ID = "host_id";
    private static final String KEY_HOST_NAME = "host_name";
    private static final String KEY_HOST = "host";
    private static final String KEY_SERVER_MAC = "server_mac";
    private static final String KEY_REGIST_KEY_HEX = "regist_key_hex";
    private static final String KEY_MORNING_HEX = "morning_hex";

    public interface BackingStore {
        Map<String, String> readAll();

        boolean writeAll(Map<String, String> values);

        boolean clear();
    }

    private final BackingStore backing;

    public Ps5PairingStore(BackingStore backing) {
        if (backing == null) {
            throw new IllegalArgumentException("backing store is required");
        }
        this.backing = backing;
    }

    public static Ps5PairingStore fromContext(Context context) {
        final SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return new Ps5PairingStore(new BackingStore() {
            @Override
            public Map<String, String> readAll() {
                Map<String, String> out = new LinkedHashMap<>();
                for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
                    if (entry.getValue() instanceof String) {
                        out.put(entry.getKey(), (String) entry.getValue());
                    }
                }
                return out;
            }

            @Override
            public boolean writeAll(Map<String, String> values) {
                SharedPreferences.Editor editor = prefs.edit().clear();
                for (Map.Entry<String, String> entry : values.entrySet()) {
                    editor.putString(entry.getKey(), entry.getValue());
                }
                return editor.commit();
            }

            @Override
            public boolean clear() {
                return prefs.edit().clear().commit();
            }
        });
    }

    public static Ps5PairingStore inMemory() {
        return new Ps5PairingStore(new BackingStore() {
            private final Map<String, String> data = new LinkedHashMap<>();

            @Override
            public synchronized Map<String, String> readAll() {
                return new LinkedHashMap<>(data);
            }

            @Override
            public synchronized boolean writeAll(Map<String, String> values) {
                data.clear();
                data.putAll(values);
                return true;
            }

            @Override
            public synchronized boolean clear() {
                data.clear();
                return true;
            }
        });
    }

    public boolean save(Ps5PairingRecord record) {
        if (record == null) {
            return false;
        }
        Map<String, String> values = new LinkedHashMap<>();
        values.put(KEY_HOST_ID, record.hostId());
        values.put(KEY_HOST_NAME, record.hostName());
        values.put(KEY_HOST, record.host());
        values.put(KEY_SERVER_MAC, record.serverMacHex());
        values.put(KEY_REGIST_KEY_HEX, record.registKeyFullHex());
        values.put(KEY_MORNING_HEX, record.morningFullHex());
        synchronized (WRITE_LOCK) {
            return backing.writeAll(values);
        }
    }

    public Ps5PairingRecord load() {
        Map<String, String> values = backing.readAll();
        String registHex = values.get(KEY_REGIST_KEY_HEX);
        String morningHex = values.get(KEY_MORNING_HEX);
        if (registHex == null || morningHex == null) {
            return null;
        }
        byte[] registKey = Ps5Codec.decodeHex(registHex);
        byte[] morning = Ps5Codec.decodeHex(morningHex);
        if (registKey == null || registKey.length != Ps5PairingRecord.KEY_SIZE
                || morning == null || morning.length != Ps5PairingRecord.KEY_SIZE) {
            return null;
        }
        return new Ps5PairingRecord(
                values.get(KEY_HOST_ID),
                values.get(KEY_HOST_NAME),
                values.get(KEY_HOST),
                values.get(KEY_SERVER_MAC),
                registKey,
                morning);
    }

    /**
     * Returns the stored pairing record when its configured host matches {@code host}
     * (case-insensitive) or when no host filter was recorded.
     */
    public Ps5PairingRecord loadForHost(String host) {
        if (host == null || host.trim().isEmpty()) {
            return null;
        }
        Ps5PairingRecord record = load();
        if (record == null) {
            return null;
        }
        if (record.host().isEmpty() || record.host().equalsIgnoreCase(host.trim())) {
            return record;
        }
        return null;
    }

    public boolean clear() {
        synchronized (WRITE_LOCK) {
            return backing.clear();
        }
    }

    /**
     * Moves the stored pairing to the console's current LAN address without touching
     * credentials, so a DHCP lease change no longer forces a fresh PIN pairing.
     *
     * <p>Compare-and-set: {@code expected} is the record the caller verified identity
     * against. The stored record is re-read under {@link #WRITE_LOCK} and the write is
     * abandoned if a concurrent re-pair replaced it, so one console's address can never
     * be written onto another console's credentials. Fails closed when nothing is
     * paired or the address is blank — an empty host would make
     * {@link #loadForHost(String)} match every host.</p>
     */
    public boolean rebindHost(Ps5PairingRecord expected, String host) {
        if (expected == null || host == null || host.trim().isEmpty()) {
            return false;
        }
        synchronized (WRITE_LOCK) {
            Ps5PairingRecord record = load();
            if (record == null
                    || !record.hostId().equals(expected.hostId())
                    || !record.host().equals(expected.host())) {
                return false;
            }
            return save(record.withHost(host.trim()));
        }
    }
}
