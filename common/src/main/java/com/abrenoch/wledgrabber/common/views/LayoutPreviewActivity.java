package com.abrenoch.wledgrabber.common.views;

import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.abrenoch.wledgrabber.common.R;
import com.abrenoch.wledgrabber.common.led.ClassicLedLayout;
import com.abrenoch.wledgrabber.common.led.CompiledLayout;
import com.abrenoch.wledgrabber.common.led.ConfigSnapshot;
import com.abrenoch.wledgrabber.common.util.ConfigErrorText;
import com.abrenoch.wledgrabber.common.util.ConfigRepository;
import com.abrenoch.wledgrabber.common.util.ConfigValidator;
import com.abrenoch.wledgrabber.common.util.Preferences;
import com.abrenoch.wledgrabber.common.util.PreferencesConfigStorage;
import com.abrenoch.wledgrabber.common.util.ValidationResult;

/** Shared preview host; host apps provide theme and navigation. */
public class LayoutPreviewActivity extends AppCompatActivity {

    @Override
    protected void attachBaseContext(android.content.Context newBase) {
        super.attachBaseContext(
                com.abrenoch.wledgrabber.common.util.LocaleHelper.wrap(newBase));
    }
    private static final String STATE_SELECTED_PHYSICAL = "state_selected_physical";
    private LedLayoutPreviewView preview;
    private TextView status;
    private ConfigSnapshot snapshot;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        status = new TextView(this);
        root.addView(status);
        preview = new LedLayoutPreviewView(this);
        root.addView(preview, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        ConfigRepository repository = new ConfigRepository(
                new PreferencesConfigStorage(new Preferences(this)), new ConfigValidator());
        ValidationResult<ConfigSnapshot> loaded = repository.load();
        snapshot = repository.committedSnapshot();
        if (!loaded.isValid()) {
            preview.setError(loaded.errors().isEmpty()
                    ? getString(R.string.wled_preview_invalid_config)
                    : ConfigErrorText.describe(this, loaded.errors().get(0)));
            status.setText(R.string.wled_preview_config_invalid);
            return;
        }
        if (snapshot == null) {
            preview.setError(getString(R.string.wled_preview_no_config));
            return;
        }
        int physical = Math.max(1, snapshot.device().physicalLedCount());
        ValidationResult<CompiledLayout> compiled = new ClassicLedLayout().compile(
                snapshot.layout(), physical, 640, 360);
        if (!compiled.isValid()) {
            preview.setError(ConfigErrorText.describe(this, compiled.errors().get(0)));
            status.setText(R.string.wled_preview_layout_invalid);
            return;
        }
        int selected = savedInstanceState != null
                ? savedInstanceState.getInt(STATE_SELECTED_PHYSICAL, 0) : 0;
        preview.setLayout(compiled.value(), selected);
        int actual = preview.selectedPhysical();
        status.setText(getString(R.string.wled_preview_selection, actual,
                compiled.value().mapping().physicalToLogical(actual)));
        preview.setOnIndexSelectedListener(index -> {
            int logical = compiled.value().mapping().physicalToLogical(index);
            status.setText(getString(R.string.wled_preview_selection, index, logical));
        });
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt(STATE_SELECTED_PHYSICAL, preview.selectedPhysical());
    }
}
