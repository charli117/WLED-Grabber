package com.abrenoch.wledgrabber.common.config;

import com.abrenoch.wledgrabber.common.fixtures.Ps5ConsoleFixture;
import com.abrenoch.wledgrabber.common.led.ConfigFields;
import com.abrenoch.wledgrabber.common.led.ConfigSnapshot;
import com.abrenoch.wledgrabber.common.network.LanEndpointValidator;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5PairingRecord;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5PairingStore;
import com.abrenoch.wledgrabber.common.network.ps5.PsnAccountId;
import com.abrenoch.wledgrabber.common.util.ConfigDraft;
import com.abrenoch.wledgrabber.common.util.ConfigValidator;
import com.abrenoch.wledgrabber.common.util.FieldError;
import com.abrenoch.wledgrabber.common.util.ValidationResult;

import org.junit.Test;

import java.net.InetAddress;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class Ps5ConfigAndPairingTest {
    private final ConfigValidator validator = new ConfigValidator();

    @Test
    public void legacyDraftWithoutPs5KeysDefaultsToDisabledAndEmptyHost() {
        ValidationResult<ConfigSnapshot> saved = validator.validateForSave(ConfigTestData.validDraft());

        assertTrue(saved.errors().toString(), saved.isValid());
        ConfigSnapshot snapshot = saved.value();
        assertFalse(snapshot.capture().ps5Enabled());
        assertEquals("", snapshot.capture().ps5Host());

        ConfigDraft roundTripped = ConfigDraft.from(snapshot);
        assertEquals("false", roundTripped.get(ConfigFields.PS5_ENABLED));
        assertEquals("", roundTripped.get(ConfigFields.PS5_HOST));
    }

    @Test
    public void enabledPs5RequiresValidHostAndRoundTripsThroughSnapshot() {
        ValidationResult<ConfigSnapshot> missingHost = validator.validateForSave(
                ConfigTestData.validDraft()
                        .set(ConfigFields.PS5_ENABLED, "true")
                        .set(ConfigFields.PS5_HOST, "   "));
        assertFalse(missingHost.isValid());
        assertTrue(missingHost.hasError(ConfigFields.PS5_HOST, FieldError.Code.EMPTY));

        for (String badHost : Arrays.asList(
                "http://10.245.0.137",
                "10.245.0.137:9295",
                "10.245.0.137/sie",
                "user@10.245.0.137")) {
            ValidationResult<ConfigSnapshot> invalid = validator.validateForSave(
                    ConfigTestData.validDraft()
                            .set(ConfigFields.PS5_ENABLED, "true")
                            .set(ConfigFields.PS5_HOST, badHost));
            assertFalse("Expected invalid for " + badHost, invalid.isValid());
            assertTrue("Expected INVALID_VALUE for " + badHost,
                    invalid.hasError(ConfigFields.PS5_HOST, FieldError.Code.INVALID_VALUE));
        }

        ValidationResult<ConfigSnapshot> badBool = validator.validateForSave(
                ConfigTestData.validDraft().set(ConfigFields.PS5_ENABLED, "maybe"));
        assertFalse(badBool.isValid());
        assertTrue(badBool.hasError(ConfigFields.PS5_ENABLED, FieldError.Code.INVALID_VALUE));

        ValidationResult<ConfigSnapshot> valid = validator.validateForSave(
                ConfigTestData.validDraft()
                        .set(ConfigFields.PS5_ENABLED, "true")
                        .set(ConfigFields.PS5_HOST, " 10.245.0.137 "));
        assertTrue(valid.errors().toString(), valid.isValid());
        assertTrue(valid.value().capture().ps5Enabled());
        assertEquals("10.245.0.137", valid.value().capture().ps5Host());

        ConfigDraft draft = ConfigDraft.from(valid.value());
        assertEquals("true", draft.get(ConfigFields.PS5_ENABLED));
        assertEquals("10.245.0.137", draft.get(ConfigFields.PS5_HOST));
    }

    @Test
    public void lanEndpointValidatorAcceptsPrivateLanAndRejectsPublicOrPortQualifiedHosts() throws Exception {
        assertTrue(LanEndpointValidator.isValidHostInput("10.245.0.137"));
        assertTrue(LanEndpointValidator.isValidHostInput("ps5-charlie.local"));
        assertFalse(LanEndpointValidator.isValidHostInput("10.245.0.137:9295"));
        assertFalse(LanEndpointValidator.isValidHostInput("http://10.245.0.137"));

        assertTrue(LanEndpointValidator.isLanAddress(InetAddress.getByName("10.245.0.137"), false));
        assertFalse(LanEndpointValidator.isLanAddress(InetAddress.getByName("8.8.8.8"), true));
        assertFalse(LanEndpointValidator.isLanAddress(InetAddress.getByName("127.0.0.1"), false));
        assertTrue(LanEndpointValidator.isLanAddress(InetAddress.getByName("127.0.0.1"), true));
    }

    @Test
    public void psnAccountIdParsesBase64HexAndUnsignedDecimalLittleEndian() {
        byte[] expected = new byte[]{0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07};

        PsnAccountId fromBase64 = PsnAccountId.parse("AAECAwQFBgc=");
        assertNotNull(fromBase64);
        assertArrayEquals(expected, fromBase64.bytes());
        assertEquals("AAECAwQFBgc=", fromBase64.toBase64());

        PsnAccountId fromHex = PsnAccountId.parse("0001020304050607");
        assertNotNull(fromHex);
        assertArrayEquals(expected, fromHex.bytes());

        // Little-endian uint64 for 00 01 02 03 04 05 06 07 is 0x0706050403020100 = 506097522914230528
        PsnAccountId fromDecimal = PsnAccountId.parse("506097522914230528");
        assertNotNull(fromDecimal);
        assertArrayEquals(expected, fromDecimal.bytes());

        // Unsigned uint64 >= 2^63 (high bit set: 0x8000000000000001 = 9223372036854775809)
        PsnAccountId highBit = PsnAccountId.parse("9223372036854775809");
        assertNotNull(highBit);
        assertArrayEquals(new byte[]{0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, (byte) 0x80},
                highBit.bytes());

        assertNull(PsnAccountId.parse(""));
        assertNull(PsnAccountId.parse("not-valid-account-id!!!"));
        assertNull(PsnAccountId.parse("c2hvcnQ="));
    }

    @Test
    public void pairingStorePersistsMatchesHostAndClearsCredentials() {
        Ps5PairingStore store = Ps5PairingStore.inMemory();
        assertNull(store.load());
        assertNull(store.loadForHost("10.245.0.137"));

        byte[] registKey = new byte[]{
                '3', '1', '3', '2', '3', '3', '3', '4', 0, 0, 0, 0, 0, 0, 0, 0
        };
        byte[] morning = new byte[]{
                1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16
        };
        Ps5PairingRecord record = new Ps5PairingRecord(
                "BC33296DB6A9",
                "PS5-Charlie",
                "10.245.0.137",
                "bc33296db6a9",
                registKey,
                morning);

        assertTrue(store.save(record));
        Ps5PairingRecord loaded = store.loadForHost("10.245.0.137");
        assertNotNull(loaded);
        assertEquals("BC33296DB6A9", loaded.hostId());
        assertEquals("PS5-Charlie", loaded.hostName());
        assertEquals("10.245.0.137", loaded.host());
        assertEquals("bc33296db6a9", loaded.serverMacHex());
        assertArrayEquals(registKey, loaded.registKey());
        assertArrayEquals(morning, loaded.morning());
        assertEquals("3331333233333334", loaded.registKeyNonZeroHex());

        assertNull(store.loadForHost("10.245.0.200"));
        assertTrue(store.clear());
        assertNull(store.load());
    }

    @Test
    public void rebindHostMovesPairedConsoleToNewAddressKeepingCredentials() {
        Ps5PairingStore store = Ps5PairingStore.inMemory();
        assertTrue(store.save(Ps5ConsoleFixture.pairedAt("10.245.0.137")));

        assertTrue(store.rebindHost(store.load(), "10.245.0.140"));

        Ps5PairingRecord rebound = store.loadForHost("10.245.0.140");
        assertNotNull(rebound);
        assertEquals("10.245.0.140", rebound.host());
        assertEquals(Ps5ConsoleFixture.HOST_ID, rebound.hostId());
        assertEquals(Ps5ConsoleFixture.HOST_NAME, rebound.hostName());
        assertEquals(Ps5ConsoleFixture.SERVER_MAC, rebound.serverMacHex());
        assertArrayEquals(Ps5ConsoleFixture.registKey(), rebound.registKey());
        assertArrayEquals(Ps5ConsoleFixture.morning(), rebound.morning());
        assertNull("the dead address must no longer resolve", store.loadForHost("10.245.0.137"));
    }

    @Test
    public void rebindHostFailsClosedWithoutPairingOrWithBlankAddress() {
        Ps5PairingStore empty = Ps5PairingStore.inMemory();
        assertFalse(empty.rebindHost(null, "10.245.0.140"));
        assertNull(empty.load());

        Ps5PairingStore store = Ps5PairingStore.inMemory();
        assertTrue(store.save(Ps5ConsoleFixture.pairedAt("10.245.0.137")));

        assertFalse(store.rebindHost(store.load(), "   "));
        assertFalse(store.rebindHost(store.load(), null));
        assertEquals("10.245.0.137", store.load().host());
    }

    @Test
    public void rebindHostRefusesWhenTheStoredPairingChangedAfterItWasRead() {
        Ps5PairingStore store = Ps5PairingStore.inMemory();
        Ps5PairingRecord consoleA = Ps5ConsoleFixture.pairedAt("10.245.0.137");
        assertTrue(store.save(consoleA));

        // A re-pair to a different console lands between our read and our write.
        assertTrue(store.save(Ps5ConsoleFixture.paired(
                Ps5ConsoleFixture.STRANGER_HOST_ID, "10.245.0.150")));

        assertFalse("console A's address must never be written onto console B's credentials",
                store.rebindHost(consoleA, "10.245.0.140"));
        assertEquals("10.245.0.150", store.load().host());
        assertEquals(Ps5ConsoleFixture.STRANGER_HOST_ID, store.load().hostId());
    }

    @Test
    public void withHostKeepsIdentityAndCredentialsAndLeavesTheOriginalUntouched() {
        Ps5PairingRecord original = Ps5ConsoleFixture.pairedAt("10.245.0.137");

        Ps5PairingRecord moved = original.withHost("10.245.0.140");

        assertEquals("10.245.0.140", moved.host());
        assertEquals(original.hostId(), moved.hostId());
        assertEquals(original.hostName(), moved.hostName());
        assertEquals(original.serverMacHex(), moved.serverMacHex());
        assertArrayEquals(original.registKey(), moved.registKey());
        assertArrayEquals(original.morning(), moved.morning());
        assertEquals("10.245.0.137", original.host());
    }
}
