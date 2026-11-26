package com.abrenoch.wledgrabber.tv.fragments.settings;

import android.os.Bundle;

import androidx.annotation.Nullable;
import androidx.leanback.widget.GuidedAction;

import com.abrenoch.wledgrabber.common.WledGrabberApp;
import com.abrenoch.wledgrabber.common.R;
import com.abrenoch.wledgrabber.common.led.ConfigFields;
import com.abrenoch.wledgrabber.common.led.ConfigSnapshot;
import com.abrenoch.wledgrabber.common.network.wled.Capabilities;
import com.abrenoch.wledgrabber.common.network.wled.ProbeResult;
import com.abrenoch.wledgrabber.common.network.wled.WledHttpClient;
import com.abrenoch.wledgrabber.common.startup.StartCaptureActivity;
import com.abrenoch.wledgrabber.common.util.ConfigErrorText;
import com.abrenoch.wledgrabber.common.util.ConfigRepository;
import com.abrenoch.wledgrabber.common.util.ConfigValidator;
import com.abrenoch.wledgrabber.common.util.Preferences;
import com.abrenoch.wledgrabber.common.util.PreferencesConfigStorage;
import com.abrenoch.wledgrabber.common.util.SettingsDraftController;
import com.abrenoch.wledgrabber.common.util.ValidationResult;
import com.abrenoch.wledgrabber.tv.activities.LayoutEditorActivity;
import com.abrenoch.wledgrabber.tv.activities.LayoutSettingsActivity;
import com.abrenoch.wledgrabber.tv.activities.ManualSetupActivity;
import com.abrenoch.wledgrabber.tv.activities.PerformanceActivity;
import com.abrenoch.wledgrabber.tv.activities.Ps5SetupActivity;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * TV-1 manual WLED connection step. Probe runs on a background worker; the
 * GuidedStep never performs network I/O or saves a half configuration.
 */
public class WledConnectionStepFragment extends SettingsStepBaseFragment {
    private static final long HOST = 1000L;
    private static final long HTTP_PORT = 1001L;
    private static final long UDP_PORT = 1002L;
    private static final long DDP_PORT = 1003L;
    private static final long PROTOCOL = 1005L;
    private static final long RGBW = 1006L;
    private static final long ACTION_TEST = 1007L;
    private static final long ACTION_LAYOUT = 1008L;
    private static final long ACTION_ADVANCED = 1011L;
    private static final long ACTION_EDIT_CONNECTION = 1012L;
    private static final long ACTION_ABOUT = 1013L;
    private static final long ACTION_PERFORMANCE = 1014L;
    private static final long ACTION_PS5 = 1015L;
    /** Public for the merge regression test in the TV test module. */
    public static final int REQUEST_LAYOUT = 4201;
    public static final int REQUEST_ADVANCED = 4202;
    public static final int REQUEST_EDIT_CONNECTION = 4203;
    public static final int REQUEST_PS5 = 4204;
    public static final String EXTRA_EDIT_CONNECTION = "extra_edit_connection";
    private static final long FRAME_RATE = 1009L;
    private static final long LANGUAGE = 1010L;
    private static final long SET_PROTOCOL = 2001;
    private static final long SET_RGBW = 2002;
    private static final long SET_LANGUAGE = 2003;

    private final ExecutorService probeExecutor = Executors.newSingleThreadExecutor();
    private SettingsDraftController controller;
    private boolean editMode;
    private boolean addressingVisible;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        // GuidedStepSupportFragment.onCreate() invokes onCreateActions(), so the
        // draft controller must exist before super.onCreate().
        controller = new SettingsDraftController(new ConfigRepository(
                new PreferencesConfigStorage(new Preferences(requireContext())),
                new ConfigValidator()));
        controller.load();
        editMode = requireActivity().getIntent()
                .getBooleanExtra(EXTRA_EDIT_CONNECTION, false);
        addressingVisible = editMode || !isStartConfigured();
        super.onCreate(savedInstanceState);
    }

    @Override
    public void onCreateActions(List<GuidedAction> actions, @Nullable Bundle savedInstanceState) {
        // The hub keeps layout/advanced/preview reachable; addressing fields are
        // only shown on first use or when the user explicitly edits the endpoint.
        actions.add(new GuidedAction.Builder(requireContext())
                .id(ACTION_LAYOUT)
                .title(getString(R.string.wled_setup_layout_entry))
                .description(getString(R.string.wled_setup_layout_entry_desc))
                .build());
        actions.add(new GuidedAction.Builder(requireContext())
                .id(ACTION_ADVANCED)
                .title(getString(com.abrenoch.wledgrabber.tv.R.string.layout_editor_advanced_entry))
                .description(getString(
                        com.abrenoch.wledgrabber.tv.R.string.layout_editor_advanced_entry_desc))
                .build());
        actions.add(new GuidedAction.Builder(requireContext())
                .id(ACTION_PS5)
                .title(getString(R.string.ps5_setup_entry))
                .description(getString(R.string.ps5_setup_entry_desc))
                .build());
        if (!addressingVisible) {
            actions.add(new GuidedAction.Builder(requireContext())
                    .id(ACTION_EDIT_CONNECTION)
                    .title(getString(com.abrenoch.wledgrabber.tv.R.string
                            .wled_setup_edit_connection))
                    .description(getString(com.abrenoch.wledgrabber.tv.R.string
                            .wled_setup_edit_connection_desc))
                    .build());
        } else {
            String host = controller.draft().get(ConfigFields.WLED_HOST);
            actions.add(new GuidedAction.Builder(requireContext())
                    .id(HOST)
                    .title(getString(R.string.wled_setup_host))
                    .description(host == null ? "" : host)
                    .descriptionEditable(true)
                    .build());
            actions.add(unSignedNumberAction(HTTP_PORT, getString(R.string.wled_setup_http_port),
                    controller.draft().get(ConfigFields.WLED_HTTP_PORT)));
            actions.add(unSignedNumberAction(UDP_PORT, getString(R.string.wled_setup_udp_port),
                    controller.draft().get(ConfigFields.WLED_UDP_PORT)));
            actions.add(unSignedNumberAction(DDP_PORT, getString(R.string.wled_setup_ddp_port),
                    controller.draft().get(ConfigFields.WLED_DDP_PORT)));
        }

        actions.add(unSignedNumberAction(FRAME_RATE, getString(R.string.field_framerate),
                controller.draft().get(ConfigFields.FRAME_RATE)));

        if (addressingVisible) {
            String[] protocols = {"auto", "dnrgb", "ddp"};
            String protocol = controller.draft().get(ConfigFields.WLED_PROTOCOL);
            actions.add(radioListAction(PROTOCOL, getString(R.string.wled_setup_protocol), null,
                    (int) SET_PROTOCOL, protocols, protocols, protocol));
            String[] rgbwModes = {"unconfirmed", "rgb", "rgbw"};
            String rgbw = controller.draft().get(ConfigFields.WLED_RGBW_MODE);
            actions.add(radioListAction(RGBW, getString(R.string.wled_setup_rgbw), null,
                    (int) SET_RGBW, rgbwModes, rgbwModes, rgbw));
        }

        String[] languageValues = {WledGrabberApp.LANGUAGE_SYSTEM,
                WledGrabberApp.LANGUAGE_ZH, WledGrabberApp.LANGUAGE_EN};
        String[] languageLabels = {getString(R.string.language_system),
                getString(R.string.language_chinese), getString(R.string.language_english)};
        actions.add(radioListAction(LANGUAGE, getString(R.string.settings_language), null,
                (int) SET_LANGUAGE, languageLabels, languageValues,
                WledGrabberApp.currentLanguage(requireContext())));

        if (addressingVisible) {
            actions.add(new GuidedAction.Builder(requireContext())
                    .id(ACTION_TEST)
                    .title(getString(R.string.wled_setup_test))
                    .build());
        }
        if (!editMode) {
            actions.add(new GuidedAction.Builder(requireContext())
                    .id(ACTION_PERFORMANCE)
                    .title(com.abrenoch.wledgrabber.tv.R.string.tv_performance_title)
                    .description(com.abrenoch.wledgrabber.tv.R.string.tv_performance_entry_desc)
                    .build());
            actions.add(new GuidedAction.Builder(requireContext())
                    .id(ACTION_ABOUT)
                    .title(com.abrenoch.wledgrabber.tv.R.string.tv_about_title)
                    .build());
        }
    }

    @Override
    public void onCreateButtonActions(List<GuidedAction> actions, @Nullable Bundle savedInstanceState) {
        actions.add(continueAction());
        actions.add(backAction());
    }

    @Override
    public void onGuidedActionClicked(GuidedAction action) {
        if (action.getId() == CONTINUE) {
            applyLanguage();
            save();
            return;
        }
        if (action.getId() == ACTION_LAYOUT) {
            startActivityForResult(new android.content.Intent(
                    requireContext(), LayoutEditorActivity.class), REQUEST_LAYOUT);
            return;
        }
        if (action.getId() == ACTION_ADVANCED) {
            startActivityForResult(new android.content.Intent(
                    requireContext(), LayoutSettingsActivity.class), REQUEST_ADVANCED);
            return;
        }
        if (action.getId() == ACTION_PS5) {
            startActivityForResult(new android.content.Intent(
                    requireContext(), Ps5SetupActivity.class), REQUEST_PS5);
            return;
        }
        if (action.getId() == ACTION_PERFORMANCE) {
            startActivity(new android.content.Intent(requireContext(), PerformanceActivity.class));
            return;
        }
        if (action.getId() == ACTION_ABOUT) {
            new AboutDialogFragment().show(getChildFragmentManager(), "about");
            return;
        }
        if (action.getId() == ACTION_EDIT_CONNECTION) {
            android.content.Intent intent = new android.content.Intent(
                    requireContext(), ManualSetupActivity.class);
            intent.putExtra(EXTRA_EDIT_CONNECTION, true);
            startActivityForResult(intent, REQUEST_EDIT_CONNECTION);
            return;
        }
        if (action.getId() == ACTION_TEST) {
            testConnection();
            return;
        }
        super.onGuidedActionClicked(action);
    }

    /**
     * A child page writes the whole config through its own repository. Without
     * merging on return, the next Save here would persist this fragment's stale
     * draft and silently undo the child's layout/advanced changes.
     */
    @Override
    public void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != android.app.Activity.RESULT_OK) {
            return;
        }
        if (requestCode == REQUEST_EDIT_CONNECTION) {
            controller.load();
            requireActivity().recreate();
            return;
        }
        if (requestCode == REQUEST_LAYOUT || requestCode == REQUEST_ADVANCED
                || requestCode == REQUEST_PS5) {
            mergeChildSave();
            if (!editMode && addressingVisible && isStartConfigured()) {
                // First-run layout is now complete: rebuild this page as the
                // configured hub so the addressing fields do not reappear.
                requireActivity().recreate();
            }
        }
    }

    /**
     * Reloads the committed snapshot, then re-applies only the fields this step
     * owns from the current UI. The layout editor owns the physical count and the
     * layout fields; the advanced page owns white mode/capture/quality. Both
     * child pages save the whole config, so this step must not write its stale
     * draft over them.
     */
    private void mergeChildSave() {
        Map<String, String> own = new LinkedHashMap<>();
        own.put(ConfigFields.WLED_HOST,
                description(HOST, controller.draft().get(ConfigFields.WLED_HOST)));
        own.put(ConfigFields.WLED_HTTP_PORT,
                description(HTTP_PORT, controller.draft().get(ConfigFields.WLED_HTTP_PORT)));
        own.put(ConfigFields.WLED_UDP_PORT,
                description(UDP_PORT, controller.draft().get(ConfigFields.WLED_UDP_PORT)));
        own.put(ConfigFields.WLED_DDP_PORT,
                description(DDP_PORT, controller.draft().get(ConfigFields.WLED_DDP_PORT)));
        own.put(ConfigFields.FRAME_RATE,
                description(FRAME_RATE, controller.draft().get(ConfigFields.FRAME_RATE)));
        own.put(ConfigFields.WLED_PROTOCOL,
                selectedValue(PROTOCOL, controller.draft().get(ConfigFields.WLED_PROTOCOL)));
        own.put(ConfigFields.WLED_RGBW_MODE,
                selectedValue(RGBW, controller.draft().get(ConfigFields.WLED_RGBW_MODE)));

        controller.load();
        for (Map.Entry<String, String> entry : own.entrySet()) {
            controller.set(entry.getKey(), entry.getValue());
        }
    }

    private String description(long actionId, String fallback) {
        GuidedAction action = findActionById(actionId);
        if (action == null || action.getDescription() == null) {
            return fallback == null ? "" : fallback;
        }
        return action.getDescription().toString();
    }

    private String selectedValue(long actionId, String fallback) {
        GuidedAction action = findActionById(actionId);
        if (action != null && action.getSubActions() != null) {
            for (GuidedAction sub : action.getSubActions()) {
                if (!sub.isChecked()) {
                    continue;
                }
                if (sub instanceof SettingsStepBaseFragment.ValueGuidedAction) {
                    Object value = ((SettingsStepBaseFragment.ValueGuidedAction) sub)
                            .getValue();
                    return value == null ? fallback : value.toString();
                }
                return sub.getTitle() == null ? fallback : sub.getTitle().toString();
            }
        }
        return fallback;
    }

    /** Language is a UI preference, so it applies on Save together with the config. */
    private void applyLanguage() {
        try {
            String selected = assertSubActionValue(LANGUAGE, String.class);
            if (!selected.equals(WledGrabberApp.currentLanguage(requireContext()))) {
                WledGrabberApp.setLanguage(requireContext(), selected);
                requireActivity().recreate();
            }
        } catch (AssertionError ignored) {
            // No selection yet; keep the current language.
        }
    }

    private void save() {
        try {
            if (addressingVisible) {
                String host = assertStringValue(HOST);
                int httpPort = assertIntValue(HTTP_PORT);
                int udpPort = assertIntValue(UDP_PORT);
                int ddpPort = assertIntValue(DDP_PORT);
                int frameRate = assertIntValue(FRAME_RATE);
                String protocol = assertSubActionValue(PROTOCOL, String.class);
                String rgbw = assertSubActionValue(RGBW, String.class);
                if ("unconfirmed".equals(rgbw)) {
                    showToast(getString(R.string.wled_setup_invalid_rgbw));
                    return;
                }
                controller.set(ConfigFields.WLED_HOST, host);
                controller.set(ConfigFields.WLED_HTTP_PORT, Integer.toString(httpPort));
                controller.set(ConfigFields.WLED_UDP_PORT, Integer.toString(udpPort));
                controller.set(ConfigFields.WLED_DDP_PORT, Integer.toString(ddpPort));
                controller.set(ConfigFields.FRAME_RATE, Integer.toString(frameRate));
                controller.set(ConfigFields.WLED_PROTOCOL, protocol);
                controller.set(ConfigFields.WLED_RGBW_MODE, rgbw);
            } else {
                controller.set(ConfigFields.FRAME_RATE,
                        Integer.toString(assertIntValue(FRAME_RATE)));
            }

            ValidationResult<ConfigSnapshot> result = controller.save();
            if (!result.isValid()) {
                showToast(getString(R.string.wled_setup_invalid) + " "
                        + ConfigErrorText.describe(requireContext(), result.errors().get(0)));
                return;
            }
            showToast(getString(R.string.wled_setup_saved));
            if (editMode) {
                // The edit page returns to the settings hub, which reloads the
                // committed snapshot instead of advancing into capture.
                requireActivity().setResult(android.app.Activity.RESULT_OK);
                finishGuidedStepSupportFragments();
                requireActivity().finish();
                return;
            }
            if (new ConfigValidator().validateForStart(result.value()).isValid()) {
                startActivity(new android.content.Intent(
                        requireContext(), StartCaptureActivity.class)
                        .putExtra(StartCaptureActivity.EXTRA_AUTO_START, true));
                finishGuidedStepSupportFragments();
                requireActivity().finish();
            } else {
                // First-run addressing saved, but the layout is not startable yet:
                // keep this page open so the layout editor can return here.
                showToast(getString(com.abrenoch.wledgrabber.tv.R.string
                        .wled_setup_complete_layout));
                startActivityForResult(new android.content.Intent(
                        requireContext(), LayoutEditorActivity.class), REQUEST_LAYOUT);
            }
        } catch (AssertionError error) {
            showToast(getString(R.string.wled_setup_invalid));
        }
    }

    private boolean isStartConfigured() {
        ConfigSnapshot committed = controller.committedSnapshot();
        return committed != null
                && new ConfigValidator().validateForStart(committed).isValid();
    }

    private void testConnection() {
        String host;
        int httpPort;
        try {
            host = assertStringValue(HOST);
            httpPort = assertIntValue(HTTP_PORT);
        } catch (AssertionError error) {
            showToast(getString(R.string.wled_setup_invalid));
            return;
        }
        // The worker formats the readout with this context so it stays valid
        // even if the fragment detaches before the probe returns.
        android.content.Context context = requireContext();
        probeExecutor.execute(() -> {
            ProbeResult result;
            try (WledHttpClient client = new WledHttpClient()) {
                result = client.probe(host, httpPort);
            }
            final String message;
            if (result.isSuccess()) {
                Capabilities capabilities = result.device().capabilities();
                message = context.getString(R.string.wled_setup_test_result,
                        result.device().firmwareVersion(),
                        result.device().observedLedCount(),
                        capabilities == null ? "?" : capabilities.channelHint());
            } else {
                message = String.valueOf(result.errorType());
            }
            if (isAdded()) {
                requireActivity().runOnUiThread(() -> {
                    if (isAdded()) {
                        showToast(message);
                    }
                });
            }
        });
    }

    @Override
    public void onDestroy() {
        probeExecutor.shutdownNow();
        super.onDestroy();
    }
}
