package com.abrenoch.wledgrabber.mobile;

import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.abrenoch.wledgrabber.common.WledGrabberApp;
import com.abrenoch.wledgrabber.common.led.ConfigFields;
import com.abrenoch.wledgrabber.common.led.ConfigSnapshot;
import com.abrenoch.wledgrabber.common.network.LanEndpointValidator;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5DiscoveredConsole;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5DiscoveryClient;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5PairingClient;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5PairingRecord;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5PairingStore;
import com.abrenoch.wledgrabber.common.network.ps5.PsnAccountId;
import com.abrenoch.wledgrabber.common.util.ConfigErrorText;
import com.abrenoch.wledgrabber.common.util.ConfigFieldLabels;
import com.abrenoch.wledgrabber.common.util.ConfigRepository;
import com.abrenoch.wledgrabber.common.util.ConfigValidator;
import com.abrenoch.wledgrabber.common.util.EdgeToEdge;
import com.abrenoch.wledgrabber.common.util.FieldError;
import com.abrenoch.wledgrabber.common.util.Preferences;
import com.abrenoch.wledgrabber.common.util.PreferencesConfigStorage;
import com.abrenoch.wledgrabber.common.util.SettingsDraftController;
import com.abrenoch.wledgrabber.common.util.ValidationResult;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared-config mobile settings form. Every field comes from ConfigFields and
 * saves atomically through SettingsDraftController; no per-field parseInt.
 */
public class SettingsActivity extends AppCompatActivity {

    @Override
    protected void attachBaseContext(android.content.Context newBase) {
        super.attachBaseContext(
                com.abrenoch.wledgrabber.common.util.LocaleHelper.wrap(newBase));
    }
    public static final String EXTRA_SHOW_TOAST_KEY = "extra_show_toast_key";
    public static final int EXTRA_SHOW_TOAST_SETUP_REQUIRED_FOR_QUICK_TILE = 1;
    private static final String STATE_DRAFT = "draft_values";

    private final Map<String, View> inputs = new LinkedHashMap<>();
    private final java.util.concurrent.ExecutorService ps5Executor =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "mobile-ps5-setup");
                t.setDaemon(true);
                return t;
            });
    private SettingsDraftController controller;
    private TextView errorView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        controller = new SettingsDraftController(new ConfigRepository(
                new PreferencesConfigStorage(new Preferences(this)), new ConfigValidator()));
        ValidationResult<ConfigSnapshot> loaded = controller.load();
        restoreDraft(savedInstanceState);
        buildUi();
        populate();
        if (!loaded.isValid()) {
            showErrors(loaded.errors());
        }
        Bundle extras = getIntent().getExtras();
        if (extras != null && extras.getInt(EXTRA_SHOW_TOAST_KEY, 0)
                == EXTRA_SHOW_TOAST_SETUP_REQUIRED_FOR_QUICK_TILE) {
            Toast.makeText(this, R.string.quick_tile_toast_setup_required,
                    Toast.LENGTH_SHORT).show();
        }
    }

    /** Re-applies unsaved edits after a configuration change; values stay in the
     *  draft and are validated by save() exactly like typed input, never persisted here. */
    private void restoreDraft(Bundle savedInstanceState) {
        if (savedInstanceState == null) {
            return;
        }
        @SuppressWarnings("unchecked")
        Map<String, String> saved =
                (Map<String, String>) savedInstanceState.getSerializable(STATE_DRAFT);
        if (saved != null) {
            for (Map.Entry<String, String> entry : saved.entrySet()) {
                controller.set(entry.getKey(), entry.getValue());
            }
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        collectInputs();
        outState.putSerializable(STATE_DRAFT, new LinkedHashMap<>(controller.draft().asMap()));
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        errorView = new TextView(this);
        errorView.setTextColor(androidx.core.content.ContextCompat.getColor(
                this, com.abrenoch.wledgrabber.common.R.color.error_text));
        root.addView(errorView);

        TextView title = new TextView(this);
        title.setText(com.abrenoch.wledgrabber.common.R.string.settings_title);
        title.setTextSize(20);
        root.addView(title);

        addLanguagePicker(root);

        for (String field : ConfigFields.ALL) {
            if (ConfigFields.SCHEMA_VERSION.equals(field)) {
                continue;
            }
            TextView label = new TextView(this);
            label.setText(ConfigFieldLabels.label(this, field));
            root.addView(label);
            View input;
            if (isBoolean(field)) {
                CheckBox checkBox = new CheckBox(this);
                input = checkBox;
            } else {
                EditText editText = new EditText(this);
                editText.setSingleLine(true);
                if (isText(field)) {
                    editText.setInputType(InputType.TYPE_CLASS_TEXT);
                } else {
                    editText.setInputType(InputType.TYPE_CLASS_NUMBER
                            | (ConfigFields.LED_INPUT_POSITION.equals(field)
                            ? InputType.TYPE_NUMBER_FLAG_SIGNED : 0));
                }
                input = editText;
            }
            labelInput(label, input);
            root.addView(input, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            inputs.put(field, input);
        }

        addPs5Actions(root);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        Button save = new Button(this);
        save.setText(com.abrenoch.wledgrabber.common.R.string.settings_save);
        save.setOnClickListener(v -> save());
        Button cancel = new Button(this);
        cancel.setText(com.abrenoch.wledgrabber.common.R.string.settings_cancel);
        cancel.setOnClickListener(v -> finish());
        buttons.addView(save, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        buttons.addView(cancel, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(buttons);

        setContentView(scroll);
        EdgeToEdge.apply(this, scroll);
    }

    private void populate() {
        for (Map.Entry<String, View> entry : inputs.entrySet()) {
            String value = controller.draft().get(entry.getKey());
            View view = entry.getValue();
            if (view instanceof CheckBox) {
                ((CheckBox) view).setChecked(Boolean.parseBoolean(value));
            } else if (view instanceof EditText) {
                ((EditText) view).setText(value == null ? "" : value);
            }
        }
    }

    private void save() {
        collectInputs();
        ValidationResult<ConfigSnapshot> result = controller.save();
        if (result.isValid()) {
            Toast.makeText(this, com.abrenoch.wledgrabber.common.R.string.settings_saved,
                    Toast.LENGTH_LONG).show();
            finish();
        } else {
            showErrors(result.errors());
        }
    }

    private void collectInputs() {
        for (Map.Entry<String, View> entry : inputs.entrySet()) {
            View view = entry.getValue();
            String value;
            if (view instanceof CheckBox) {
                value = Boolean.toString(((CheckBox) view).isChecked());
            } else {
                value = ((EditText) view).getText().toString().trim();
            }
            controller.set(entry.getKey(), value);
        }
    }

    private void showErrors(List<FieldError> errors) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < errors.size() && i < 5; i++) {
            if (builder.length() > 0) {
                builder.append('\n');
            }
            FieldError error = errors.get(i);
            builder.append(ConfigErrorText.describe(this, error));
        }
        errorView.setText(builder.toString());
    }

    private void addLanguagePicker(ViewGroup root) {
        TextView label = new TextView(this);
        label.setText(com.abrenoch.wledgrabber.common.R.string.settings_language);
        root.addView(label);

        final String[] values = {WledGrabberApp.LANGUAGE_SYSTEM,
                WledGrabberApp.LANGUAGE_ZH, WledGrabberApp.LANGUAGE_EN};
        String[] labels = {
                getString(com.abrenoch.wledgrabber.common.R.string.language_system),
                getString(com.abrenoch.wledgrabber.common.R.string.language_chinese),
                getString(com.abrenoch.wledgrabber.common.R.string.language_english)};
        Spinner spinner = new Spinner(this);
        labelInput(label, spinner);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        String current = WledGrabberApp.currentLanguage(this);
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(current)) {
                spinner.setSelection(i);
            }
        }
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (!values[position].equals(WledGrabberApp.currentLanguage(SettingsActivity.this))) {
                    WledGrabberApp.setLanguage(SettingsActivity.this, values[position]);
                    recreate();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        root.addView(spinner);
    }

    private static void labelInput(TextView label, View input) {
        input.setId(View.generateViewId());
        // The controller, not generated view IDs, owns the persisted form values.
        input.setSaveEnabled(false);
        label.setLabelFor(input.getId());
    }

    private static boolean isBoolean(String field) {
        return ConfigFields.LED_REVERSE.equals(field)
                || ConfigFields.USE_AVG_COLOR.equals(field)
                || ConfigFields.BOOT.equals(field)
                || ConfigFields.QUALITY_CROP_BLACK_BARS.equals(field)
                || ConfigFields.QUALITY_LINEAR_AVERAGE.equals(field)
                || ConfigFields.PS5_ENABLED.equals(field);
    }

    /** Free-text/enum fields per ConfigValidator; every other non-boolean field is an integer. */
    private static boolean isText(String field) {
        return ConfigFields.WLED_HOST.equals(field)
                || ConfigFields.WLED_PROTOCOL.equals(field)
                || ConfigFields.WLED_RGBW_MODE.equals(field)
                || ConfigFields.WLED_RGBW_WHITE_MODE.equals(field)
                || ConfigFields.LED_GAP_MODE.equals(field)
                || ConfigFields.PS5_HOST.equals(field);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void addPs5Actions(ViewGroup root) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button discover = new Button(this);
        discover.setText(com.abrenoch.wledgrabber.common.R.string.ps5_setup_discover);
        discover.setOnClickListener(v -> discoverPs5OnMobile());
        Button pair = new Button(this);
        pair.setText(com.abrenoch.wledgrabber.common.R.string.ps5_setup_pair_action);
        pair.setOnClickListener(v -> showPairPs5Dialog());
        row.addView(discover, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(pair, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(row);
    }

    private void discoverPs5OnMobile() {
        Toast.makeText(this, com.abrenoch.wledgrabber.common.R.string.ps5_setup_discovering,
                Toast.LENGTH_SHORT).show();
        ps5Executor.execute(() -> {
            List<Ps5DiscoveredConsole> list = new Ps5DiscoveryClient().discoverLan();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (list.isEmpty()) {
                    Toast.makeText(this,
                            com.abrenoch.wledgrabber.common.R.string.ps5_setup_discover_none,
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                Ps5DiscoveredConsole first = list.get(0);
                View hostView = inputs.get(ConfigFields.PS5_HOST);
                if (hostView instanceof EditText) {
                    ((EditText) hostView).setText(first.host());
                }
                Toast.makeText(this, getString(
                        com.abrenoch.wledgrabber.common.R.string.ps5_setup_discovered,
                        first.hostName().isEmpty() ? "PS5" : first.hostName(),
                        first.host(), first.status().name()), Toast.LENGTH_LONG).show();
            });
        });
    }

    private void showPairPs5Dialog() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        layout.setPadding(pad, pad, pad, pad);

        EditText accountInput = new EditText(this);
        accountInput.setSingleLine(true);
        accountInput.setHint(com.abrenoch.wledgrabber.common.R.string.ps5_setup_account_id);
        layout.addView(accountInput);

        EditText pinInput = new EditText(this);
        pinInput.setSingleLine(true);
        pinInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        pinInput.setHint(com.abrenoch.wledgrabber.common.R.string.ps5_setup_pin);
        layout.addView(pinInput);

        new AlertDialog.Builder(this)
                .setTitle(com.abrenoch.wledgrabber.common.R.string.ps5_setup_pair_action)
                .setView(layout)
                .setPositiveButton(android.R.string.ok, (d, w) -> pairPs5FromDialog(
                        accountInput.getText().toString().trim(),
                        pinInput.getText().toString().trim()))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void pairPs5FromDialog(String rawAccount, String pin) {
        View hostView = inputs.get(ConfigFields.PS5_HOST);
        String host = hostView instanceof EditText
                ? ((EditText) hostView).getText().toString().trim() : "";
        if (!LanEndpointValidator.isValidHostInput(host)) {
            Toast.makeText(this, getString(
                    com.abrenoch.wledgrabber.common.R.string.ps5_setup_pair_failed,
                    getString(com.abrenoch.wledgrabber.common.R.string.config_error_invalid)),
                    Toast.LENGTH_LONG).show();
            return;
        }
        final PsnAccountId accountId = PsnAccountId.parse(rawAccount);
        final int parsedPin = Ps5PairingClient.parsePin(pin);
        if (accountId == null || parsedPin < 0) {
            Toast.makeText(this, getString(
                    com.abrenoch.wledgrabber.common.R.string.ps5_setup_pair_failed,
                    getString(com.abrenoch.wledgrabber.common.R.string.config_error_invalid)),
                    Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, getString(
                com.abrenoch.wledgrabber.common.R.string.ps5_setup_pairing, host),
                Toast.LENGTH_SHORT).show();
        ps5Executor.execute(() -> {
            Ps5DiscoveredConsole probe = new Ps5DiscoveryClient().probe(host);
            Ps5PairingClient.Result result = new Ps5PairingClient()
                    .pair(host, probe.hostId(), accountId, parsedPin);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (!result.isSuccess()) {
                    Toast.makeText(this, getString(
                            com.abrenoch.wledgrabber.common.R.string.ps5_setup_pair_failed,
                            result.errorDetail()), Toast.LENGTH_LONG).show();
                    return;
                }
                Ps5PairingRecord record = result.record();
                Ps5PairingStore.fromContext(this).save(record);
                View enabledView = inputs.get(ConfigFields.PS5_ENABLED);
                if (enabledView instanceof CheckBox) {
                    ((CheckBox) enabledView).setChecked(true);
                }
                Toast.makeText(this, getString(
                        com.abrenoch.wledgrabber.common.R.string.ps5_setup_pair_success,
                        record.hostName().isEmpty() ? "PS5" : record.hostName(),
                        record.host()), Toast.LENGTH_LONG).show();
            });
        });
    }

    @Override
    protected void onDestroy() {
        ps5Executor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (controller != null) {
            controller.cancel();
        }
        super.onBackPressed();
    }
}
