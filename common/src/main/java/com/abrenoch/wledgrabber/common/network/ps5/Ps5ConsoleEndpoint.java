package com.abrenoch.wledgrabber.common.network.ps5;

import android.content.Context;
import android.util.Log;

import com.abrenoch.wledgrabber.common.led.ConfigFields;
import com.abrenoch.wledgrabber.common.led.ConfigSnapshot;
import com.abrenoch.wledgrabber.common.util.ConfigDraft;
import com.abrenoch.wledgrabber.common.util.ConfigRepository;
import com.abrenoch.wledgrabber.common.util.ConfigValidator;
import com.abrenoch.wledgrabber.common.util.Preferences;
import com.abrenoch.wledgrabber.common.util.PreferencesConfigStorage;

/**
 * Shared PS5 endpoint handling for every runtime probe site.
 *
 * <p>Discovery is unauthenticated cleartext UDP, so resolving an address never writes
 * it: a LAN peer could answer the broadcast claiming the paired console's host-id.
 * Only {@link #commitRelocation} persists, and callers invoke it after the Remote
 * Play handshake has proven the console holds the registration key. The configured
 * host and the pairing record are moved together, because
 * {@link Ps5PairingStore#loadForHost(String)} matches on the configured host and a
 * split between the two silently disables PS5 capture.</p>
 */
public final class Ps5ConsoleEndpoint {
    private static final String TAG = "Ps5ConsoleEndpoint";

    private Ps5ConsoleEndpoint() {
    }

    /**
     * Loads the pairing to use for a configured host. Strict host matching is tried
     * first; when it misses, the stored record is still returned so the resolver can
     * verify the console by identity and repair a split between the two stores.
     * Credentials stay safe because {@link Ps5ConsoleResolver} only ever adopts a
     * console whose host-id matches the record. A blank configured host never
     * resurrects a pairing — PS5 capture is not configured then.
     */
    public static Ps5PairingRecord loadPaired(Ps5PairingStore store, String configuredHost) {
        if (store == null || configuredHost == null || configuredHost.trim().isEmpty()) {
            return null;
        }
        Ps5PairingRecord matched = store.loadForHost(configuredHost);
        return matched != null ? matched : store.load();
    }

    /** Resolves the paired console's live endpoint. Performs no persistence. */
    public static Ps5ConsoleResolver.Resolution resolveEndpoint(Ps5PairingRecord record,
                                                                String configuredHost) {
        return Ps5ConsoleResolver.usingClient(new Ps5DiscoveryClient())
                .resolve(record, configuredHost);
    }

    /**
     * Persists an address the Remote Play handshake has already authenticated.
     * {@code stored} is the record as it currently sits in the pairing store, so the
     * compare-and-set still detects a re-pair that landed during the handshake.
     *
     * @return true when both stores hold the new address
     */
    public static boolean commitRelocation(Context context, Ps5PairingRecord stored, String host) {
        if (context == null || stored == null || host == null || host.trim().isEmpty()) {
            return false;
        }
        boolean committed = applyRelocation(Ps5PairingStore.fromContext(context),
                configRepository(context), stored, host.trim());
        if (committed) {
            Log.i(TAG, "PS5 " + stored.hostId() + " relocated to " + host.trim()
                    + " after authenticated handshake (pairing was " + stored.host() + ")");
        } else {
            Log.w(TAG, "PS5 relocation to " + host.trim()
                    + " could not be persisted; keeping the stored endpoint");
        }
        return committed;
    }

    /** Moves both stores to the resolved address, or leaves both at the stored one. */
    static boolean applyRelocation(Ps5PairingStore pairing, ConfigRepository config,
                                   Ps5PairingRecord record, String host) {
        boolean pairingMoved = !host.equals(record.host());
        if (pairingMoved && !pairing.rebindHost(record, host)) {
            return false;
        }
        if (!persistHost(config, host)) {
            if (pairingMoved) {
                // Best-effort rollback. The CAS may abort if a re-pair landed meanwhile —
                // correct, never clobber a fresh pairing — and any split left behind is
                // healable because relocation is flagged when either store is stale.
                pairing.rebindHost(pairing.load(), record.host());
            }
            return false;
        }
        return true;
    }

    private static ConfigRepository configRepository(Context context) {
        return new ConfigRepository(
                new PreferencesConfigStorage(new Preferences(context)), new ConfigValidator());
    }

    private static boolean persistHost(ConfigRepository config, String host) {
        config.load();
        ConfigSnapshot committed = config.committedSnapshot();
        if (committed != null && host.equals(committed.capture().ps5Host())) {
            // A concurrent probe already committed this address; rewriting would only
            // race its revision and could roll the pairing back into a split.
            return true;
        }
        ConfigDraft draft = config.newDraft().set(ConfigFields.PS5_HOST, host);
        return config.save(draft).isValid();
    }
}