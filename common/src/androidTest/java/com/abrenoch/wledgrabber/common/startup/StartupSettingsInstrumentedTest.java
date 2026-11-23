package com.abrenoch.wledgrabber.common.startup;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import androidx.test.platform.app.InstrumentationRegistry;
import com.abrenoch.wledgrabber.common.R;
import com.abrenoch.wledgrabber.common.util.Preferences;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import static org.junit.Assert.*;

/** Real preferences, isolated from the user's WLED configuration and from other test classes. */
public class StartupSettingsInstrumentedTest {
    private Context isolated;
    private final Set<SharedPreferences> stores = new HashSet<>();

    @Before public void isolateStorage() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String prefix = "startup-test-" + UUID.randomUUID() + "-";
        isolated = new ContextWrapper(target) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                SharedPreferences prefs = super.getSharedPreferences(prefix + name, mode);
                stores.add(prefs);
                return prefs;
            }
        };
    }

    @After public void cleanOnlyTestStores() {
        for (SharedPreferences prefs : stores) prefs.edit().clear().commit();
    }

    @Test public void firstOpenDefaultsToBootCaptureWithoutInventingCompletedSetup() {
        StartupAccess access = new StartupAccess(isolated);
        assertTrue(access.bootEnabled());
        assertFalse(access.hasCompletedSetup());
    }
    @Test public void explicitDisableAndCompletionSurviveReconstructionWithoutChangingFrameRate() {
        com.abrenoch.wledgrabber.common.util.ConfigRepository repository =
                new com.abrenoch.wledgrabber.common.util.ConfigRepository(
                        new com.abrenoch.wledgrabber.common.util.PreferencesConfigStorage(
                                new com.abrenoch.wledgrabber.common.util.Preferences(isolated)),
                        new com.abrenoch.wledgrabber.common.util.ConfigValidator());
        assertTrue(repository.load().isValid());
        assertTrue(repository.save(repository.newDraft().set(
                com.abrenoch.wledgrabber.common.led.ConfigFields.FRAME_RATE, "25")).isValid());
        assertTrue(new StartupAccess(isolated).completeSetup(false));

        StartupAccess restored = new StartupAccess(isolated);
        assertFalse(restored.bootEnabled());
        assertTrue(restored.hasCompletedSetup());
        assertTrue(repository.load().isValid());
        assertEquals(25, repository.committedSnapshot().capture().frameRate());
    }

    @Test public void invalidFrameRateDoesNotHideDefaultBootChoiceOrPersistDefaults() {
        Preferences preferences = new Preferences(isolated);
        preferences.putInt(R.string.pref_key_framerate, 0);

        StartupAccess access = new StartupAccess(isolated);
        assertTrue(access.bootEnabled());
        assertFalse(access.configurationReady());
        assertFalse(preferences.contains(R.string.pref_key_boot));
        assertEquals("0", preferences.getString(R.string.pref_key_framerate, null));
    }

    @Test public void stringBootChoiceUsesConfigBooleanSyntaxWithoutRepairingInvalidFields() {
        Preferences preferences = new Preferences(isolated);
        preferences.putInt(R.string.pref_key_framerate, 0);
        preferences.putString(R.string.pref_key_boot, " TrUe ");

        StartupAccess access = new StartupAccess(isolated);
        assertTrue(access.bootEnabled());
        assertFalse(access.configurationReady());
        assertFalse(access.saveBootEnabled(false));
        assertEquals(" TrUe ", preferences.getString(R.string.pref_key_boot, null));
        assertEquals("0", preferences.getString(R.string.pref_key_framerate, null));

        preferences.putString(R.string.pref_key_boot, " FaLsE ");
        assertFalse(new StartupAccess(isolated).bootEnabled());
        assertEquals(" FaLsE ", preferences.getString(R.string.pref_key_boot, null));
        assertEquals("0", preferences.getString(R.string.pref_key_framerate, null));
    }

    @Test public void malformedBootStringsFailClosedWithoutBeingRewritten() {
        Preferences preferences = new Preferences(isolated);
        for (String malformed : new String[] { "", " ", "yes", "1", "trueish" }) {
            preferences.putString(R.string.pref_key_boot, malformed);
            assertTrue(new StartupAccess(isolated).bootEnabled());
            assertFalse(new StartupAccess(isolated).configurationReady());
            assertEquals(malformed, preferences.getString(R.string.pref_key_boot, null));
        }
    }

    @Test public void nativeBooleanBootValueFailsClosedWithoutTypeCrashOrRewrite() {
        Preferences preferences = new Preferences(isolated);
        preferences.putBoolean(R.string.pref_key_boot, true);

        assertTrue(new StartupAccess(isolated).bootEnabled());
        assertFalse(new StartupAccess(isolated).configurationReady());
        assertTrue(preferences.getBoolean(R.string.pref_key_boot));
    }

    @Test public void missingGrantsCannotBePersistedAsSuccessfulAutomaticSetup() {
        StartupAccess access = new StartupAccess(isolated);
        org.junit.Assume.assumeFalse(access.status().automaticCaptureAvailable());
        assertFalse(access.completeSetup(true));
        assertFalse(new StartupAccess(isolated).hasCompletedSetup());
        assertTrue(new StartupAccess(isolated).bootEnabled());
    }

    @Test public void manualStopSuppressesAutomaticStartOnlyForTheCurrentBoot() {
        StartupAccess access = new StartupAccess(isolated);
        int boot = android.provider.Settings.Global.getInt(
                isolated.getContentResolver(), "boot_count", -1);
        org.junit.Assume.assumeTrue("boot_count is required per-boot suppression", boot >= 0);
        assertFalse(access.automaticStartSuppressedThisBoot());

        assertTrue(access.suppressAutomaticStartUntilNextBoot());
        assertTrue(new StartupAccess(isolated).automaticStartSuppressedThisBoot());

        // A marker from a different boot must not leak into this one.
        assertTrue(isolated.getSharedPreferences("startup_setup", Context.MODE_PRIVATE)
                .edit().putInt("manual_stop_boot", boot + 1).commit());
        assertFalse(new StartupAccess(isolated).automaticStartSuppressedThisBoot());
    }

    @Test public void clearRestoresAutomaticStartsInTheSameBoot() {
        StartupAccess access = new StartupAccess(isolated);
        org.junit.Assume.assumeTrue(android.provider.Settings.Global.getInt(
                isolated.getContentResolver(), "boot_count", -1) >= 0);
        assertTrue(access.suppressAutomaticStartUntilNextBoot());
        assertTrue(access.clearAutomaticStartSuppression());
        assertFalse(new StartupAccess(isolated).automaticStartSuppressedThisBoot());
    }
}
