package io.github.chiyomeow.chiyogram.integrations;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.appearance.dialogs.DialogAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.appearance.theme.ThemeConfig;
import io.github.chiyomeow.chiyogram.features.experimental.ExperimentalConfig;
import io.github.chiyomeow.chiyogram.features.general.GeneralConfig;
import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.media.MediaConfig;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostConfig;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import io.github.chiyomeow.chiyogram.integrations.telegram.ChiyoConfigBootstrap;
import io.github.chiyomeow.chiyogram.settings.backup.BackupConfigRegistry;

/**
 * Step 7.0b unit tests for {@link ChiyoConfigBootstrap}: fresh install, legacy upgrade migrations,
 * cross-store {@code SendHighQualityPhoto -> mainconfig.photoHighQualityDefault} precedence,
 * valid vs invalid LLM URL normalization write-back, logs-disabled RPC error guard, repeated
 * startup idempotency, and {@link GeneralConfig#fixDriftingForGoogleMaps()} parity.
 */
public class ChiyoConfigBootstrapTest {

    private ConfigStores.InMemoryConfigStore chiyoMainStore;
    private ConfigStores.InMemoryConfigStore tgMainConfigStore;

    @Before
    public void setUp() {
        chiyoMainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        tgMainConfigStore = new ConfigStores.InMemoryConfigStore(ChiyoConfigBootstrap.STORE_TELEGRAM_MAIN_CONFIG);
        ConfigStores.setFactoryForTesting(name -> {
            if (ConfigStores.STORE_MAIN.equals(name)) {
                return chiyoMainStore;
            }
            if (ChiyoConfigBootstrap.STORE_TELEGRAM_MAIN_CONFIG.equals(name)) {
                return tgMainConfigStore;
            }
            return new ConfigStores.InMemoryConfigStore(name);
        });
        ConfigRegistry.clearForTesting();
        ChiyoConfigBootstrap.resetForTesting();
    }

    @After
    public void tearDown() {
        ChiyoConfigBootstrap.resetForTesting();
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void freshInstallRegistersDomainsAndLeavesUnsetLegacyTargetsUntouched() {
        AtomicInteger photoCallbackCount = new AtomicInteger(0);
        ChiyoConfigBootstrap.runStartupMigrations(
                true,
                true,
                tgMainConfigStore,
                v -> photoCallbackCount.incrementAndGet()
        );

        assertFalse("Fresh install without legacy SendHighQualityPhoto must not write mainconfig",
                tgMainConfigStore.contains(ChiyoConfigBootstrap.KEY_TELEGRAM_PHOTO_HIGH_QUALITY_DEFAULT));
        assertEquals(0, photoCallbackCount.get());
        assertFalse(ConfigRegistry.getKeysForStore(ConfigStores.STORE_MAIN).isEmpty());
        assertEquals(GeneralConfig.ID_TYPE_API, GeneralConfig.ID_DC_TYPE.get().intValue());
    }

    @Test
    public void legacyUpgradeMigratesAllDomainsCrossStorePhotoValidUrlAndLogsGuard() {
        // Seed legacy keys across multiple domains before first boot on Phase 7.
        chiyoMainStore.edit(e -> {
            e.putBoolean(GeneralConfig.KEY_LEGACY_SHOW_ID_AND_DC, false);
            e.putBoolean(MediaConfig.KEY_LEGACY_REAR_VIDEO_MESSAGES, true);
            e.putBoolean(GhostConfig.KEY_SILENT_MESSAGE_BY_DEFAULT, true);
            e.putBoolean(ChiyoConfigBootstrap.KEY_LEGACY_SEND_HIGH_QUALITY_PHOTO, false);
            e.putString(LlmConfig.KEY_LLM_API_URL, "api.example.com/v1/chat/completions/");
            e.putBoolean(ExperimentalConfig.KEY_SHOW_RPC_ERROR, true);
            e.putBoolean(DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE, true);
        });

        AtomicReference<Boolean> appliedHighQuality = new AtomicReference<>();
        ChiyoConfigBootstrap.runStartupMigrations(
                false, // Low-performance device
                false, // BuildVars.LOGS_ENABLED == false -> must force SHOW_RPC_ERROR = false
                tgMainConfigStore,
                appliedHighQuality::set
        );

        assertEquals(GeneralConfig.ID_TYPE_HIDDEN, GeneralConfig.ID_DC_TYPE.get().intValue());
        assertEquals(MediaConfig.CAMERA_VIDEO_REAR, MediaConfig.CAMERA_IN_VIDEO_MESSAGES.get().intValue());
        assertEquals(GhostConfig.SILENT_SEND_ALWAYS, GhostConfig.SILENT_MESSAGE_BY_DEFAULT_MODE.get().intValue());
        assertTrue(tgMainConfigStore.contains(ChiyoConfigBootstrap.KEY_TELEGRAM_PHOTO_HIGH_QUALITY_DEFAULT));
        assertFalse(tgMainConfigStore.getBoolean(ChiyoConfigBootstrap.KEY_TELEGRAM_PHOTO_HIGH_QUALITY_DEFAULT, true));
        assertEquals(Boolean.FALSE, appliedHighQuality.get());
        assertEquals("https://api.example.com/v1", LlmConfig.LLM_API_URL.get());
        assertFalse("Disabled logs must force SHOW_RPC_ERROR off", ExperimentalConfig.SHOW_RPC_ERROR.get());
    }

    @Test
    public void existingTargetValueTakesPrecedenceAndInvalidPersistedUrlIsNeverWiped() {
        // Target already set to true in mainconfig -> legacy SendHighQualityPhoto=false MUST NOT overwrite it!
        tgMainConfigStore.edit(e -> e.putBoolean(ChiyoConfigBootstrap.KEY_TELEGRAM_PHOTO_HIGH_QUALITY_DEFAULT, true));
        chiyoMainStore.edit(e -> {
            e.putBoolean(ChiyoConfigBootstrap.KEY_LEGACY_SEND_HIGH_QUALITY_PHOTO, false);
            // Invalid persisted URL containing embedded credentials -> MUST NOT be rewritten or cleared!
            e.putString(LlmConfig.KEY_LLM_API_URL, "https://user:secret@private.example.com/v1");
        });

        AtomicInteger photoCallbackCount = new AtomicInteger(0);
        ChiyoConfigBootstrap.runStartupMigrations(
                true,
                true,
                tgMainConfigStore,
                v -> photoCallbackCount.incrementAndGet()
        );

        assertTrue("Existing mainconfig.photoHighQualityDefault must take precedence",
                tgMainConfigStore.getBoolean(ChiyoConfigBootstrap.KEY_TELEGRAM_PHOTO_HIGH_QUALITY_DEFAULT, false));
        assertEquals(0, photoCallbackCount.get());
        assertEquals("Invalid persisted URL must remain untouched for fail-closed blocking",
                "https://user:secret@private.example.com/v1",
                chiyoMainStore.getString(LlmConfig.KEY_LLM_API_URL, ""));

        // Repeated run after user updates values must remain idempotent and never revert user changes.
        GeneralConfig.ID_DC_TYPE.set(GeneralConfig.ID_TYPE_BOT_API);
        chiyoMainStore.edit(e -> e.putBoolean(GeneralConfig.KEY_LEGACY_SHOW_ID_AND_DC, false));
        ChiyoConfigBootstrap.runStartupMigrations(true, true, tgMainConfigStore, v -> {});
        assertEquals("Repeated startup must not overwrite already-migrated IdDcType",
                GeneralConfig.ID_TYPE_BOT_API, GeneralConfig.ID_DC_TYPE.get().intValue());
    }

    @Test
    public void fixDriftingForGoogleMapsCombinesOsmAndGoogleFixFlagsIdentically() {
        GeneralConfig.USE_OSMDROID_MAP.set(false);
        GeneralConfig.MAP_DRIFTING_FIX_FOR_GOOGLE_MAPS.set(true);
        assertTrue(GeneralConfig.fixDriftingForGoogleMaps());

        GeneralConfig.USE_OSMDROID_MAP.set(true);
        assertFalse(GeneralConfig.fixDriftingForGoogleMaps());

        GeneralConfig.USE_OSMDROID_MAP.set(false);
        GeneralConfig.MAP_DRIFTING_FIX_FOR_GOOGLE_MAPS.set(false);
        assertFalse(GeneralConfig.fixDriftingForGoogleMaps());
    }

    @Test
    public void startupOrderAndDevicePerformanceMatrixMigratesAllLegacyKeysIdempotently() {
        Set<String> expectedCompatOnlyKeys = new HashSet<>(Arrays.asList(
                "sort_by_user",
                "sort_by_contacts",
                "sort_by_unread",
                "sort_by_unmuted",
                "useCustomEmoji"
        ));

        for (boolean fastDevice : new boolean[]{false, true}) {
            for (boolean backupFirst : new boolean[]{false, true}) {
                ChiyoConfigBootstrap.resetForTesting();
                ConfigRegistry.clearForTesting();
                ConfigStores.resetForTesting();
                chiyoMainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
                tgMainConfigStore = new ConfigStores.InMemoryConfigStore(
                        ChiyoConfigBootstrap.STORE_TELEGRAM_MAIN_CONFIG);
                ConfigStores.setFactoryForTesting(name -> {
                    if (ConfigStores.STORE_MAIN.equals(name)) {
                        return chiyoMainStore;
                    }
                    if (ChiyoConfigBootstrap.STORE_TELEGRAM_MAIN_CONFIG.equals(name)) {
                        return tgMainConfigStore;
                    }
                    return new ConfigStores.InMemoryConfigStore(name);
                });

                // Seed legacy translator mode (0 -> 1) and legacy spring animation (true -> BackAnimationStyle=1).
                chiyoMainStore.putInt(TranslatorConfig.KEY_TRANSLATOR_MODE, 0);
                chiyoMainStore.putBoolean("SpringAnimation", true);

                if (backupFirst) {
                    BackupConfigRegistry.registerAll();
                }

                ChiyoConfigBootstrap.runStartupMigrations(fastDevice, false, tgMainConfigStore, v -> {});

                Map<String, ConfigKey<?>> domainKeys = new HashMap<>(
                        ConfigRegistry.getKeysForStore(ConfigStores.STORE_MAIN));
                BackupConfigRegistry.registerAll();
                Map<String, ConfigKey<?>> fullKeys = new HashMap<>(
                        ConfigRegistry.getKeysForStore(ConfigStores.STORE_MAIN));

                Set<String> diff = new TreeSet<>(fullKeys.keySet());
                diff.removeAll(domainKeys.keySet());
                if (backupFirst) {
                    assertEquals("fast=" + fastDevice + " backupFirst=true", 346, domainKeys.size());
                    assertTrue("fast=" + fastDevice + " backupFirst=true diff=" + diff, diff.isEmpty());
                } else {
                    assertEquals("fast=" + fastDevice + " backupFirst=false", 341, domainKeys.size());
                    assertEquals("fast=" + fastDevice + " backupFirst=false", expectedCompatOnlyKeys, diff);
                }
                assertEquals(346, fullKeys.size());

                // Verify appearance, translator, and experimental migrations all executed cleanly.
                assertEquals("StrokeOnViews must match device performance flag on first boot",
                        fastDevice, chiyoMainStore.getBoolean(ThemeConfig.KEY_STROKE_ON_VIEWS, !fastDevice));
                assertEquals("Legacy TranslatorMode=0 must migrate to 1",
                        1, chiyoMainStore.getInt(TranslatorConfig.KEY_TRANSLATOR_MODE, -1));
                assertTrue("TranslatorModeWithOriginalMigrated marker must be set",
                        chiyoMainStore.getBoolean("TranslatorModeWithOriginalMigrated", false));
                assertEquals("Legacy SpringAnimation=true must migrate to BackAnimationStyle=1",
                        1, chiyoMainStore.getInt(ExperimentalConfig.KEY_BACK_ANIMATION_STYLE, -1));
                assertFalse("Legacy SpringAnimation key must be removed after migration",
                        chiyoMainStore.contains("SpringAnimation"));

                // Re-running startup migrations with the opposite performance flag must remain a no-op.
                Map<String, Object> snapshotBeforeRepeat = new HashMap<>(chiyoMainStore.getAll());
                ChiyoConfigBootstrap.runStartupMigrations(!fastDevice, false, tgMainConfigStore, v -> {});
                assertEquals("Repeat startup with opposite performance class must not mutate persisted config",
                        snapshotBeforeRepeat, chiyoMainStore.getAll());
            }
        }
    }
}
