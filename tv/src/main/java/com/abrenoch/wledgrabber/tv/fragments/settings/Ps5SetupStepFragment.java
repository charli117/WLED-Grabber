package com.abrenoch.wledgrabber.tv.fragments.settings;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.text.InputType;

import androidx.annotation.Nullable;
import androidx.leanback.widget.GuidanceStylist;
import androidx.leanback.widget.GuidedAction;

import com.abrenoch.wledgrabber.common.R;
import com.abrenoch.wledgrabber.common.led.ConfigFields;
import com.abrenoch.wledgrabber.common.led.ConfigSnapshot;
import com.abrenoch.wledgrabber.common.network.LanEndpointValidator;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5DiscoveredConsole;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5DiscoveryClient;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5PairingClient;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5PairingRecord;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5PairingStore;
import com.abrenoch.wledgrabber.common.network.ps5.Ps5Status;
import com.abrenoch.wledgrabber.common.network.ps5.PsnAccountId;
import com.abrenoch.wledgrabber.common.startup.Ps5AutoReconnectMonitor;
import com.abrenoch.wledgrabber.common.util.ConfigErrorText;
import com.abrenoch.wledgrabber.common.util.ConfigFieldLabels;
import com.abrenoch.wledgrabber.common.util.ConfigRepository;
import com.abrenoch.wledgrabber.common.util.ConfigValidator;
import com.abrenoch.wledgrabber.common.util.Preferences;
import com.abrenoch.wledgrabber.common.util.PreferencesConfigStorage;
import com.abrenoch.wledgrabber.common.util.SettingsDraftController;
import com.abrenoch.wledgrabber.common.util.ValidationResult;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * TV GuidedStep for LAN PS5 capture source discovery, one-time PIN pairing, and
 * automatic priority activation configuration.
 */
public class Ps5SetupStepFragment extends SettingsStepBaseFragment {
    private static final long ACTION_STATUS = 5100L;
    private static final long ACTION_ENABLED = 5101L;
    private static final long ACTION_DISCOVER = 5102L;
    private static final long ACTION_HOST = 5103L;
    private static final long ACTION_ACCOUNT_ID = 5104L;
    private static final long ACTION_PIN = 5105L;
    private static final long ACTION_PAIR = 5106L;
    private static final long ACTION_CLEAR_PAIRING = 5107L;

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ps5-setup-io");
        t.setDaemon(true);
        return t;
    });

    private SettingsDraftController controller;
    private Ps5PairingStore pairingStore;
    private boolean autoProbedOnce;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        pairingStore = Ps5PairingStore.fromContext(requireContext());
        controller = new SettingsDraftController(new ConfigRepository(
                new PreferencesConfigStorage(new Preferences(requireContext())),
                new ConfigValidator()));
        controller.load();
        super.onCreate(savedInstanceState);
    }

    @Override
    public GuidanceStylist.Guidance onCreateGuidance(@Nullable Bundle savedInstanceState) {
        return new GuidanceStylist.Guidance(
                getString(R.string.ps5_setup_entry),
                getString(R.string.ps5_setup_guidance),
                null, null);
    }

    @Override
    public void onCreateActions(List<GuidedAction> actions, @Nullable Bundle savedInstanceState) {
        Ps5PairingRecord paired = pairingStore.load();
        String draftHost = controller.draft().get(ConfigFields.PS5_HOST);
        if ((draftHost == null || draftHost.trim().isEmpty()) && paired != null) {
            draftHost = paired.host();
        }
        String statusDesc = paired != null
                ? getString(R.string.ps5_setup_status_paired,
                paired.hostName().isEmpty() ? "PS5" : paired.hostName(),
                paired.host(), "…")
                : getString(R.string.ps5_setup_status_unpaired, "—");

        actions.add(new GuidedAction.Builder(requireContext())
                .id(ACTION_STATUS)
                .title(getString(R.string.ps5_setup_status_title))
                .description(statusDesc)
                .infoOnly(true)
                .focusable(false)
                .build());

        actions.add(new GuidedAction.Builder(requireContext())
                .id(ACTION_ENABLED)
                .title(ConfigFieldLabels.label(requireContext(), ConfigFields.PS5_ENABLED))
                .checkSetId(GuidedAction.CHECKBOX_CHECK_SET_ID)
                .checked(Boolean.parseBoolean(controller.draft().get(ConfigFields.PS5_ENABLED)))
                .build());

        actions.add(new GuidedAction.Builder(requireContext())
                .id(ACTION_DISCOVER)
                .title(getString(R.string.ps5_setup_discover))
                .build());

        actions.add(new GuidedAction.Builder(requireContext())
                .id(ACTION_HOST)
                .title(ConfigFieldLabels.label(requireContext(), ConfigFields.PS5_HOST))
                .description(draftHost == null ? "" : draftHost)
                .descriptionEditable(true)
                .build());

        actions.add(new GuidedAction.Builder(requireContext())
                .id(ACTION_ACCOUNT_ID)
                .title(getString(R.string.ps5_setup_account_id))
                .description("")
                .descriptionEditable(true)
                .build());

        actions.add(new GuidedAction.Builder(requireContext())
                .id(ACTION_PIN)
                .title(getString(R.string.ps5_setup_pin))
                .description("")
                .descriptionEditable(true)
                .descriptionEditInputType(InputType.TYPE_CLASS_NUMBER)
                .build());

        actions.add(new GuidedAction.Builder(requireContext())
                .id(ACTION_PAIR)
                .title(getString(R.string.ps5_setup_pair_action))
                .build());

        actions.add(new GuidedAction.Builder(requireContext())
                .id(ACTION_CLEAR_PAIRING)
                .title(getString(R.string.ps5_setup_unpair_action))
                .build());
    }

    @Override
    public void onCreateButtonActions(List<GuidedAction> actions, @Nullable Bundle savedInstanceState) {
        actions.add(continueAction());
        actions.add(backAction());
    }

    @Override
    public void onResume() {
        super.onResume();
        if (!autoProbedOnce) {
            autoProbedOnce = true;
            discoverOrRefreshStatus(false);
        }
    }

    @Override
    public void onGuidedActionClicked(GuidedAction action) {
        long id = action.getId();
        if (id == CONTINUE) {
            save();
            return;
        }
        if (id == ACTION_DISCOVER) {
            discoverOrRefreshStatus(true);
            return;
        }
        if (id == ACTION_PAIR) {
            pairNow();
            return;
        }
        if (id == ACTION_CLEAR_PAIRING) {
            pairingStore.clear();
            refreshStatusLine(Ps5Status.UNREACHABLE);
            showToast(getString(R.string.ps5_setup_unpaired_toast));
            return;
        }
        super.onGuidedActionClicked(action);
    }

    private void discoverOrRefreshStatus(boolean userInitiated) {
        final Context appContext = requireContext().getApplicationContext();
        final String currentHost = currentActionText(ACTION_HOST);
        if (userInitiated) {
            showToast(getString(R.string.ps5_setup_discovering));
        }
        ioExecutor.execute(() -> {
            Ps5DiscoveryClient discovery = new Ps5DiscoveryClient();
            Ps5DiscoveredConsole found = null;
            if (!userInitiated && LanEndpointValidator.isValidHostInput(currentHost)) {
                Ps5DiscoveredConsole direct = discovery.probe(currentHost);
                if (direct.status() != Ps5Status.UNREACHABLE) {
                    found = direct;
                }
            }
            if (found == null) {
                List<Ps5DiscoveredConsole> list = discovery.discoverLan();
                if (!list.isEmpty()) {
                    found = list.get(0);
                } else if (LanEndpointValidator.isValidHostInput(currentHost)) {
                    Ps5DiscoveredConsole direct = discovery.probe(currentHost);
                    if (direct.status() != Ps5Status.UNREACHABLE) {
                        found = direct;
                    }
                }
            }
            final Ps5DiscoveredConsole resolved = found;
            runIfAttached(() -> {
                if (resolved != null) {
                    if (userInitiated || currentActionText(ACTION_HOST).isEmpty()) {
                        updateActionDescription(ACTION_HOST, resolved.host());
                    }
                    refreshStatusLine(resolved.status());
                    if (userInitiated) {
                        showToast(appContext.getString(R.string.ps5_setup_discovered,
                                resolved.hostName().isEmpty() ? "PS5" : resolved.hostName(),
                                resolved.host(), resolved.status().name()));
                    }
                } else {
                    refreshStatusLine(Ps5Status.UNREACHABLE);
                    if (userInitiated) {
                        showToast(appContext.getString(R.string.ps5_setup_discover_none));
                    }
                }
            });
        });
    }

    private void pairNow() {
        final String host = currentActionText(ACTION_HOST);
        final String rawAccount = currentActionText(ACTION_ACCOUNT_ID);
        final String pin = currentActionText(ACTION_PIN);
        if (!LanEndpointValidator.isValidHostInput(host)) {
            showToast(getString(R.string.ps5_setup_pair_failed,
                    getString(R.string.config_error_invalid)));
            return;
        }
        final PsnAccountId accountId = PsnAccountId.parse(rawAccount);
        if (accountId == null) {
            showToast(getString(R.string.ps5_setup_pair_failed,
                    getString(R.string.ps5_setup_account_id)));
            return;
        }
        final int parsedPin = Ps5PairingClient.parsePin(pin);
        if (parsedPin < 0) {
            showToast(getString(R.string.ps5_setup_pair_failed,
                    getString(R.string.ps5_setup_pin)));
            return;
        }
        showToast(getString(R.string.ps5_setup_pairing, host));
        final Context appContext = requireContext().getApplicationContext();
        ioExecutor.execute(() -> {
            Ps5DiscoveredConsole probe = new Ps5DiscoveryClient().probe(host);
            Ps5PairingClient.Result result = new Ps5PairingClient()
                    .pair(host, probe.hostId(), accountId, parsedPin);
            runIfAttached(() -> {
                if (!result.isSuccess()) {
                    showToast(appContext.getString(
                            R.string.ps5_setup_pair_failed, result.errorDetail()));
                    return;
                }
                Ps5PairingRecord record = result.record();
                pairingStore.save(record);
                GuidedAction enabledAction = findActionById(ACTION_ENABLED);
                if (enabledAction != null) {
                    enabledAction.setChecked(true);
                    notifyActionChanged(findActionPositionById(ACTION_ENABLED));
                }
                updateActionDescription(ACTION_PIN, "");
                controller.set(ConfigFields.PS5_ENABLED, "true");
                controller.set(ConfigFields.PS5_HOST, record.host());
                if (controller.save().isValid()) {
                    requireActivity().setResult(Activity.RESULT_OK);
                    Ps5AutoReconnectMonitor.get(appContext).resetAfterPairingChange();
                }
                refreshStatusLine(probe.status() == Ps5Status.UNREACHABLE
                        ? Ps5Status.READY : probe.status());
                showToast(appContext.getString(R.string.ps5_setup_pair_success,
                        record.hostName().isEmpty() ? "PS5" : record.hostName(),
                        record.host()));
            });
        });
    }

    private void save() {
        GuidedAction enabledAction = findActionById(ACTION_ENABLED);
        boolean enabled = enabledAction != null && enabledAction.isChecked();
        String host = currentActionText(ACTION_HOST);
        controller.set(ConfigFields.PS5_ENABLED, Boolean.toString(enabled));
        controller.set(ConfigFields.PS5_HOST, host);
        ValidationResult<ConfigSnapshot> result = controller.save();
        if (!result.isValid()) {
            showToast(getString(R.string.wled_setup_invalid) + " "
                    + ConfigErrorText.describe(requireContext(), result.errors().get(0)));
            return;
        }
        showToast(getString(R.string.wled_setup_saved));
        requireActivity().setResult(Activity.RESULT_OK);
        finishGuidedStepSupportFragments();
    }

    private void refreshStatusLine(Ps5Status onlineStatus) {
        Ps5PairingRecord paired = pairingStore.load();
        String statusText = paired != null
                ? getString(R.string.ps5_setup_status_paired,
                paired.hostName().isEmpty() ? "PS5" : paired.hostName(),
                paired.host(), onlineStatus.name())
                : getString(R.string.ps5_setup_status_unpaired, onlineStatus.name());
        updateActionDescription(ACTION_STATUS, statusText);
    }

    private String currentActionText(long id) {
        GuidedAction action = findActionById(id);
        if (action == null || action.getDescription() == null) {
            return "";
        }
        return action.getDescription().toString().trim();
    }

    private void updateActionDescription(long id, String text) {
        GuidedAction action = findActionById(id);
        if (action != null) {
            action.setDescription(text);
            int pos = findActionPositionById(id);
            if (pos >= 0) {
                notifyActionChanged(pos);
            }
        }
    }

    private void runIfAttached(Runnable uiTask) {
        if (isAdded()) {
            Activity activity = getActivity();
            if (activity != null) {
                activity.runOnUiThread(() -> {
                    if (isAdded()) {
                        uiTask.run();
                    }
                });
            }
        }
    }

    @Override
    public void onDestroy() {
        ioExecutor.shutdownNow();
        super.onDestroy();
    }
}
