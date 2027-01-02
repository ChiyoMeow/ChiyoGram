package io.github.chiyomeow.chiyogram.features.privacy.simbind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.telegram.tlgen.TLGen_InputSimEnvironment;
import org.telegram.tlgen.TLGen_InputSimSlot;
import org.telegram.tlgen.TLGen_InputSimStatus;
import org.telegram.tlgen.TLGen_SimMatchStatus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupService;

/**
 * Privacy regression tests for {@link SimBindPrivacyPolicy} ensuring optional SIM diagnostics
 * remain disabled by default even when remotely enabled by Telegram app config, and ensuring
 * local SIM diagnostic log formatters redact MCC/MNC, carrier names, subscription IDs, and VPN
 * state.
 */
public class SimBindPrivacyPolicyTest {

    @Before
    public void setUp() {
        ConfigStores.setFactoryForTesting(ConfigStores.InMemoryConfigStore::new);
        ConfigRegistry.clearForTesting();
        SimBindPrivacyPolicy.registerAll();
    }

    @After
    public void tearDown() {
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void optionalDiagnosticsDisabledByDefaultEvenWhenServerEnablesFlag() {
        assertFalse(SimBindPrivacyPolicy.isLocalDiagnosticsOptInEnabled());
        assertFalse(SimBindPrivacyPolicy.isDiagnosticsUploadAllowed(true));
        assertFalse(SimBindPrivacyPolicy.isDiagnosticsUploadAllowed(false));
    }

    @Test
    public void optionalDiagnosticsRequiresBothLocalOptInAndServerConfig() {
        ConfigStore main = ConfigStores.main();
        main.putBoolean(SimBindPrivacyPolicy.KEY_SIM_BIND_DIAGNOSTICS_ENABLED, true);

        assertTrue(SimBindPrivacyPolicy.isLocalDiagnosticsOptInEnabled(main));
        assertTrue(SimBindPrivacyPolicy.isDiagnosticsUploadAllowed(main, true));
        assertFalse(SimBindPrivacyPolicy.isDiagnosticsUploadAllowed(main, false));

        main.putBoolean(SimBindPrivacyPolicy.KEY_SIM_BIND_DIAGNOSTICS_ENABLED, false);
        assertFalse(SimBindPrivacyPolicy.isDiagnosticsUploadAllowed(main, true));
    }

    @Test
    public void redactedSimStatusOmitsMccMncSubscriptionIdsAndNetworkEnvironment() {
        TLGen_InputSimStatus status = new TLGen_InputSimStatus();
        status.status = TLGen_SimMatchStatus.simMatchStatusMatched;
        status.seq = 123456L;
        status.matched_subscription_id = 77;
        status.ambiguous = false;
        status.active_subscription_count = 1;

        TLGen_InputSimSlot slot = new TLGen_InputSimSlot();
        slot.slot_index = 0;
        slot.subscription_id = 77;
        slot.number_readable = true;
        slot.number_matches = true;
        slot.home_mcc_mnc = "40445";
        status.slots = new ArrayList<>();
        status.slots.add(slot);

        TLGen_InputSimEnvironment env = new TLGen_InputSimEnvironment();
        env.wifi = true;
        env.cellular = true;
        env.vpn = true;
        env.airplane = false;
        status.env = env;

        String summary = SimBindPrivacyPolicy.formatRedactedSimStatus(status);
        assertTrue(summary.contains("seq=123456"));
        assertTrue(summary.contains("slots=1"));
        assertFalse("Must not leak MCC/MNC", summary.contains("40445"));
        assertFalse("Must not leak mcc label", summary.contains("mcc"));
        assertFalse("Must not leak subscription id", summary.contains("77"));
        assertFalse("Must not leak vpn state", summary.contains("vpn"));
        assertFalse("Must not leak wifi state", summary.contains("wifi"));
        assertFalse("Must not leak cellular state", summary.contains("cell"));
        assertFalse("Must not leak airplane state", summary.contains("airplane"));
    }

    @Test
    public void optionalDiagnosticsIsDeviceOnlyAndNeverImportedOrExportedInBackups() {
        assertEquals(BackupPolicy.DEVICE_ONLY, SimBindPrivacyPolicy.SIM_BIND_DIAGNOSTICS_ENABLED.getBackupPolicy());
        assertEquals(ConfigScope.DEVICE, SimBindPrivacyPolicy.SIM_BIND_DIAGNOSTICS_ENABLED.getScope());

        SettingsBackupService.PreferencesBackend backend = new SettingsBackupService.PreferencesBackend() {
            @Override
            public Map<String, ?> readAll(String storeName) {
                return ConfigStores.get(storeName).getAll();
            }

            @Override
            public boolean writeStore(String storeName, Set<String> keysToRemove, Map<String, Object> valuesToWrite) {
                ConfigStore store = ConfigStores.get(storeName);
                if (keysToRemove != null) {
                    keysToRemove.forEach(store::remove);
                }
                if (valuesToWrite != null) {
                    valuesToWrite.forEach((k, v) -> {
                        if (v instanceof Boolean b) {
                            store.putBoolean(k, b);
                        } else if (v instanceof Integer i) {
                            store.putInt(k, i);
                        } else if (v instanceof String s) {
                            store.putString(k, s);
                        }
                    });
                }
                return true;
            }
        };

        // 1) Blank device importing SimBindDiagnosticsEnabled=true must reject it and stay false.
        JsonObject enableBackup = new JsonObject();
        JsonObject mainEnable = new JsonObject();
        mainEnable.addProperty(SimBindPrivacyPolicy.KEY_SIM_BIND_DIAGNOSTICS_ENABLED, true);
        enableBackup.add(ConfigStores.STORE_MAIN, mainEnable);

        SettingsBackupService.importSettings(enableBackup, backend, null);
        assertFalse(SimBindPrivacyPolicy.isLocalDiagnosticsOptInEnabled());
        assertFalse(SimBindPrivacyPolicy.isDiagnosticsUploadAllowed(true));

        // 2) Device explicitly opted out (false) importing true must remain false.
        ConfigStores.main().putBoolean(SimBindPrivacyPolicy.KEY_SIM_BIND_DIAGNOSTICS_ENABLED, false);
        SettingsBackupService.importSettings(enableBackup, backend, null);
        assertFalse(SimBindPrivacyPolicy.isLocalDiagnosticsOptInEnabled());
        assertFalse(SimBindPrivacyPolicy.isDiagnosticsUploadAllowed(true));

        // 3) Device with explicit local opt-in (true) importing false keeps local choice AND
        //    never exports the key in either regular or includeApiKeys backups.
        ConfigStores.main().putBoolean(SimBindPrivacyPolicy.KEY_SIM_BIND_DIAGNOSTICS_ENABLED, true);
        String regularExport = SettingsBackupService.exportSettingsJson(backend, false, 0, false);
        String fullExport = SettingsBackupService.exportSettingsJson(backend, false, 0, true);
        assertFalse("Regular backup must omit DEVICE_ONLY SIM diagnostics opt-in",
                regularExport.contains(SimBindPrivacyPolicy.KEY_SIM_BIND_DIAGNOSTICS_ENABLED));
        assertFalse("Full backup must omit DEVICE_ONLY SIM diagnostics opt-in",
                fullExport.contains(SimBindPrivacyPolicy.KEY_SIM_BIND_DIAGNOSTICS_ENABLED));

        JsonObject disableBackup = new JsonObject();
        JsonObject mainDisable = new JsonObject();
        mainDisable.addProperty(SimBindPrivacyPolicy.KEY_SIM_BIND_DIAGNOSTICS_ENABLED, false);
        disableBackup.add(ConfigStores.STORE_MAIN, mainDisable);
        SettingsBackupService.importSettings(disableBackup, backend, null);
        assertTrue("External backup must not overwrite explicit local opt-in",
                SimBindPrivacyPolicy.isLocalDiagnosticsOptInEnabled());

        // 4) Explicitly turning local opt-in off disables uploads immediately.
        ConfigStores.main().putBoolean(SimBindPrivacyPolicy.KEY_SIM_BIND_DIAGNOSTICS_ENABLED, false);
        assertFalse(SimBindPrivacyPolicy.isDiagnosticsUploadAllowed(true));
    }

    @Test
    public void redactedSimSnapshotOmitsCarrierNamesAndSubscriptionIds() {
        String summary = SimBindPrivacyPolicy.formatRedactedSimSnapshot(1, 2);
        assertTrue(summary.contains("status=1"));
        assertTrue(summary.contains("count=2"));
        assertFalse(summary.contains("carrier"));
        assertFalse(summary.contains("subs="));
    }
}
