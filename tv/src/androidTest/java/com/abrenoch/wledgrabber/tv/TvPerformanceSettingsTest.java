package com.abrenoch.wledgrabber.tv;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.view.KeyEvent;

import androidx.leanback.widget.GuidedAction;
import androidx.test.espresso.NoMatchingRootException;
import androidx.test.espresso.NoMatchingViewException;
import androidx.test.platform.app.InstrumentationRegistry;

import com.abrenoch.wledgrabber.tv.activities.ManualSetupActivity;
import com.abrenoch.wledgrabber.tv.activities.PerformanceActivity;
import com.abrenoch.wledgrabber.tv.fragments.settings.WledConnectionStepFragment;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.pressKey;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isRoot;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.CoreMatchers.containsString;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Hub entry contract plus the performance page contract. The remote-click path
 * (D-pad focus walk to a below-the-fold row) is not deterministically automatable
 * on this Leanback hub — the pre-existing TvAboutSettingsTest flakes the same way
 * — so real-remote activation and back-to-row are verified manually with adb
 * key events; see docs/archive/verification/wled/performance/2026-11-26/.
 */
public class TvPerformanceSettingsTest {
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private Activity activity;

    private void openSettings(boolean editConnection) {
        Intent intent = new Intent(instrumentation.getTargetContext(), ManualSetupActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(WledConnectionStepFragment.EXTRA_EDIT_CONNECTION, editConnection);
        activity = instrumentation.startActivitySync(intent);
    }

    private List<String> menuTitles() {
        List<String> titles = new ArrayList<>();
        instrumentation.runOnMainSync(() -> {
            WledConnectionStepFragment step = (WledConnectionStepFragment) ((ManualSetupActivity) activity)
                    .getSupportFragmentManager().findFragmentById(android.R.id.content);
            for (GuidedAction action : step.getActions()) titles.add(action.getTitle().toString());
        });
        return titles;
    }

    @After public void closeSettings() {
        if (activity != null) instrumentation.runOnMainSync(activity::finish);
        instrumentation.waitForIdleSync();
    }

    @Test public void performanceEntrySitsDirectlyAboveAbout() {
        openSettings(false);
        List<String> titles = menuTitles();
        assertEquals(activity.getString(R.string.tv_about_title), titles.get(titles.size() - 1));
        assertEquals(activity.getString(R.string.tv_performance_title), titles.get(titles.size() - 2));
    }

    @Test public void connectionEditorDoesNotRepeatThePerformanceEntry() {
        openSettings(true);
        assertFalse(menuTitles().contains(activity.getString(R.string.tv_performance_title)));
    }

    @Test public void performancePageShowsLiveUsageAndBackReturnsToHub() throws Exception {
        openSettings(false);
        // NEW_TASK reuses the hub's task (same affinity), so the page lands above
        // the hub and BACK returns to it instead of emptying the task.
        Intent intent = new Intent(instrumentation.getTargetContext(), PerformanceActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Activity page = instrumentation.startActivitySync(intent);
        // The live row must reach a real CPU percentage within a few 1s ticks.
        boolean sawPercent = false;
        for (int i = 0; i < 12 && !sawPercent; i++) {
            try {
                onView(withText(containsString("%"))).check(matches(isDisplayed()));
                sawPercent = true;
            } catch (NoMatchingViewException | NoMatchingRootException notYet) {
                Thread.sleep(500);
            }
        }
        assertTrue("live CPU row never showed a percentage", sawPercent);
        press(KeyEvent.KEYCODE_BACK);
        boolean finished = false;
        for (int i = 0; i < 10 && !finished; i++) {
            finished = page.isFinishing() || page.isDestroyed();
            if (!finished) Thread.sleep(300);
        }
        assertTrue("back must finish the performance page", finished);
        String hubMarker = activity.getString(R.string.layout_editor_advanced_entry);
        boolean hubBack = false;
        for (int i = 0; i < 10 && !hubBack; i++) {
            try {
                onView(withText(hubMarker)).check(matches(isDisplayed()));
                hubBack = true;
            } catch (NoMatchingViewException | NoMatchingRootException notYet) {
                Thread.sleep(300);
            }
        }
        assertTrue("back must return to the settings hub", hubBack);
    }

    /** Key presses can land while a window transition leaves no focusable root. */
    private void press(int keycode) throws InterruptedException {
        for (int attempt = 0; attempt < 5; attempt++) {
            try {
                onView(isRoot()).perform(pressKey(keycode));
                return;
            } catch (NoMatchingRootException noRootYet) {
                Thread.sleep(300);
            }
        }
        onView(isRoot()).perform(pressKey(keycode));
    }
}