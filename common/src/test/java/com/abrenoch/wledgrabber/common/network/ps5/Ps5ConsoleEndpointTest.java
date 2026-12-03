package com.abrenoch.wledgrabber.common.network.ps5;

import com.abrenoch.wledgrabber.common.config.ConfigTestData;
import com.abrenoch.wledgrabber.common.fixtures.FakeConfigStorage;
import com.abrenoch.wledgrabber.common.fixtures.Ps5ConsoleFixture;
import com.abrenoch.wledgrabber.common.led.ConfigFields;
import com.abrenoch.wledgrabber.common.util.ConfigRepository;
import com.abrenoch.wledgrabber.common.util.ConfigValidator;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Locks the invariant that the configured host and the pairing record never disagree:
 * a committed relocation moves both stores or neither, and a split left by any other
 * writer is still recoverable at the gate.
 */
public class Ps5ConsoleEndpointTest {

    private static Map<String, String> configWithHost(String host) {
        return ConfigTestData.validDraft()
                .set(ConfigFields.PS5_ENABLED, "true")
                .set(ConfigFields.PS5_HOST, host)
                .asMap();
    }

    /** Pairing backing store whose writes can be failed on demand, like a full disk. */
    private static final class FailablePairingBacking implements Ps5PairingStore.BackingStore {
        private final Map<String, String> data = new LinkedHashMap<>();
        private boolean failWrites;

        @Override
        public Map<String, String> readAll() {
            return new LinkedHashMap<>(data);
        }

        @Override
        public boolean writeAll(Map<String, String> values) {
            if (failWrites) {
                return false;
            }
            data.clear();
            data.putAll(values);
            return true;
        }

        @Override
        public boolean clear() {
            data.clear();
            return true;
        }
    }

    @Test
    public void relocationCommitsTheNewAddressToBothStoresTogether() {
        Ps5PairingStore pairing = Ps5PairingStore.inMemory();
        Ps5PairingRecord record = Ps5ConsoleFixture.pairedAt("10.245.0.137");
        assertTrue(pairing.save(record));
        FakeConfigStorage storage = new FakeConfigStorage(configWithHost("10.245.0.137"), 7);
        ConfigRepository config = new ConfigRepository(storage, new ConfigValidator());

        assertTrue(Ps5ConsoleEndpoint.applyRelocation(pairing, config, record, "10.245.0.140"));

        assertNotNull(pairing.loadForHost("10.245.0.140"));
        assertEquals("10.245.0.140", storage.values().get(ConfigFields.PS5_HOST));
    }

    @Test
    public void failedPairingWriteLeavesTheConfiguredHostUntouched() {
        FailablePairingBacking backing = new FailablePairingBacking();
        Ps5PairingStore pairing = new Ps5PairingStore(backing);
        Ps5PairingRecord record = Ps5ConsoleFixture.pairedAt("10.245.0.137");
        assertTrue(pairing.save(record));
        backing.failWrites = true;
        FakeConfigStorage storage = new FakeConfigStorage(configWithHost("10.245.0.137"), 7);
        ConfigRepository config = new ConfigRepository(storage, new ConfigValidator());

        assertFalse(Ps5ConsoleEndpoint.applyRelocation(pairing, config, record, "10.245.0.140"));

        assertEquals("10.245.0.137", pairing.load().host());
        assertEquals("10.245.0.137", storage.values().get(ConfigFields.PS5_HOST));
        assertEquals("config must not be written when the pairing write failed",
                0, storage.writes());
    }

    @Test
    public void failedConfigWriteRollsThePairingBackToTheStoredAddress() {
        Ps5PairingStore pairing = Ps5PairingStore.inMemory();
        Ps5PairingRecord record = Ps5ConsoleFixture.pairedAt("10.245.0.137");
        assertTrue(pairing.save(record));
        FakeConfigStorage storage = new FakeConfigStorage(configWithHost("10.245.0.137"), 7);
        storage.failWrites();
        ConfigRepository config = new ConfigRepository(storage, new ConfigValidator());

        assertFalse(Ps5ConsoleEndpoint.applyRelocation(pairing, config, record, "10.245.0.140"));

        assertEquals("10.245.0.137", pairing.load().host());
        assertEquals("10.245.0.137", storage.values().get(ConfigFields.PS5_HOST));
    }

    @Test
    public void relocationAlreadyCommittedByAnotherWriterIsAcceptedWithoutASecondWrite() {
        Ps5PairingStore pairing = Ps5PairingStore.inMemory();
        Ps5PairingRecord record = Ps5ConsoleFixture.pairedAt("10.245.0.137");
        assertTrue(pairing.save(record));
        // A concurrent probe already moved the config; our own write would conflict.
        FakeConfigStorage storage = new FakeConfigStorage(configWithHost("10.245.0.140"), 9);
        storage.failWrites();
        ConfigRepository config = new ConfigRepository(storage, new ConfigValidator());

        assertTrue(Ps5ConsoleEndpoint.applyRelocation(pairing, config, record, "10.245.0.140"));

        assertEquals("10.245.0.140", pairing.load().host());
        assertEquals("10.245.0.140", storage.values().get(ConfigFields.PS5_HOST));
        assertEquals("the address is already committed; no redundant write", 0, storage.writes());
    }

    @Test
    public void staleConfigIsRepairedEvenWhenThePairingStoreCannotBeWritten() {
        FailablePairingBacking backing = new FailablePairingBacking();
        Ps5PairingStore pairing = new Ps5PairingStore(backing);
        Ps5PairingRecord record = Ps5ConsoleFixture.pairedAt("10.245.0.140");
        assertTrue(pairing.save(record));
        // The pairing already holds the live address, so no pairing write is needed.
        backing.failWrites = true;
        FakeConfigStorage storage = new FakeConfigStorage(configWithHost("10.245.0.137"), 7);
        ConfigRepository config = new ConfigRepository(storage, new ConfigValidator());

        assertTrue(Ps5ConsoleEndpoint.applyRelocation(pairing, config, record, "10.245.0.140"));

        assertEquals("10.245.0.140", storage.values().get(ConfigFields.PS5_HOST));
    }

    @Test
    public void loadPairedRecoversTheRecordWhenTheConfiguredHostIsStale() {
        Ps5PairingStore store = Ps5PairingStore.inMemory();
        assertTrue(store.save(Ps5ConsoleFixture.pairedAt("10.245.0.137")));

        // The config moved ahead of the pairing record; strict host matching alone
        // would report "unpaired" and nothing downstream would ever repair it.
        Ps5PairingRecord loaded = Ps5ConsoleEndpoint.loadPaired(store, "10.245.0.140");

        assertNotNull(loaded);
        assertEquals(Ps5ConsoleFixture.HOST_ID, loaded.hostId());
    }

    @Test
    public void commitRelocationFailsClosedWithoutContextRecordOrAddress() {
        Ps5PairingRecord stored = Ps5ConsoleFixture.pairedAt("10.245.0.137");

        assertFalse(Ps5ConsoleEndpoint.commitRelocation(null, stored, "10.245.0.140"));
        assertFalse(Ps5ConsoleEndpoint.commitRelocation(null, null, "10.245.0.140"));
        assertFalse(Ps5ConsoleEndpoint.commitRelocation(null, stored, "   "));
        assertFalse(Ps5ConsoleEndpoint.commitRelocation(null, stored, null));
    }
}