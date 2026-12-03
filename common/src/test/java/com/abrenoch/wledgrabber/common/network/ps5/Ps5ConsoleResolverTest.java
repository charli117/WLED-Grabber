package com.abrenoch.wledgrabber.common.network.ps5;

import com.abrenoch.wledgrabber.common.fixtures.Ps5ConsoleFixture;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Locks LAN PS5 endpoint resolution against DHCP address changes: the paired
 * console is identified by its stable {@code host-id}, never by an IP literal.
 */
public class Ps5ConsoleResolverTest {

    @Test
    public void staleConfiguredHostRelocatesToSameConsoleDiscoveredAtNewAddress() {
        Ps5PairingRecord paired = Ps5ConsoleFixture.pairedAt("10.245.0.137");
        Ps5ConsoleResolver resolver = new Ps5ConsoleResolver(
                host -> Ps5DiscoveredConsole.unreachable(host),
                () -> Collections.singletonList(Ps5ConsoleFixture.readyConsoleAt("10.245.0.140")));

        Ps5ConsoleResolver.Resolution resolved = resolver.resolve(paired, "10.245.0.137");

        assertEquals(Ps5Status.READY, resolved.status());
        assertEquals("10.245.0.140", resolved.host());
        assertTrue(resolved.relocated());
    }

    @Test
    public void reachableConfiguredHostIsUsedWithoutBroadcastingASweep() {
        Ps5PairingRecord paired = Ps5ConsoleFixture.pairedAt("10.245.0.140");
        int[] sweeps = {0};
        Ps5ConsoleResolver resolver = new Ps5ConsoleResolver(
                Ps5ConsoleFixture::readyConsoleAt,
                () -> {
                    sweeps[0]++;
                    return Collections.emptyList();
                });

        Ps5ConsoleResolver.Resolution resolved = resolver.resolve(paired, "10.245.0.140");

        assertEquals(Ps5Status.READY, resolved.status());
        assertEquals("10.245.0.140", resolved.host());
        assertFalse(resolved.relocated());
        assertEquals("a live console must not trigger a LAN broadcast", 0, sweeps[0]);
    }

    @Test
    public void reachableStrangerAtConfiguredHostIsNeverAdoptedAsThePairedConsole() {
        Ps5PairingRecord paired = Ps5ConsoleFixture.pairedAt("10.245.0.137");
        Ps5DiscoveredConsole stranger = Ps5ConsoleFixture.strangerConsoleAt("10.245.0.140");
        Ps5ConsoleResolver resolver = new Ps5ConsoleResolver(
                host -> stranger, Collections::emptyList);

        Ps5ConsoleResolver.Resolution resolved = resolver.resolve(paired, "10.245.0.140");

        assertEquals(Ps5Status.UNREACHABLE, resolved.status());
        assertEquals("10.245.0.137", resolved.host());
        assertFalse(resolved.relocated());
    }

    @Test
    public void recordWithoutHostIdStillResolvesAtItsOwnRecordedAddress() {
        Ps5PairingRecord legacy = Ps5ConsoleFixture.paired("", "10.245.0.137");
        Ps5ConsoleResolver resolver = new Ps5ConsoleResolver(
                Ps5ConsoleFixture::readyConsoleAt, Collections::emptyList);

        Ps5ConsoleResolver.Resolution resolved = resolver.resolve(legacy, "10.245.0.137");

        assertEquals(Ps5Status.READY, resolved.status());
        assertEquals("10.245.0.137", resolved.host());
        assertFalse(resolved.relocated());
    }

    @Test
    public void addressDifferingOnlyFromTheConfiguredHostStillCountsAsRelocation() {
        // The pairing record already holds the live address; only the config is stale.
        Ps5PairingRecord paired = Ps5ConsoleFixture.pairedAt("10.245.0.140");
        Ps5ConsoleResolver resolver = new Ps5ConsoleResolver(
                host -> "10.245.0.140".equals(host)
                        ? Ps5ConsoleFixture.readyConsoleAt(host)
                        : Ps5DiscoveredConsole.unreachable(host),
                () -> Collections.singletonList(Ps5ConsoleFixture.readyConsoleAt("10.245.0.140")));

        Ps5ConsoleResolver.Resolution resolved = resolver.resolve(paired, "10.245.0.137");

        assertEquals(Ps5Status.READY, resolved.status());
        assertEquals("10.245.0.140", resolved.host());
        assertTrue("the stale configured host must be repaired too", resolved.relocated());
    }
}