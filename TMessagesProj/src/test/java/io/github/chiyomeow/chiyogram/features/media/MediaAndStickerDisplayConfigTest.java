package io.github.chiyomeow.chiyogram.features.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.stickers.StickerDisplayConfig;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;

/**
 * Unit tests for Step 04 of Phase 5C.1: 13 migrated media and sticker display keys across
 * {@link MediaConfig} and {@link StickerDisplayConfig}, including {@code RearVideoMessages}
 * migration and {@code stickerSize_float} backup round-trip.
 */
public class MediaAndStickerDisplayConfigTest {

    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        Map<String, ConfigStores.InMemoryConfigStore> stores = new HashMap<>();
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        stores.put(ConfigStores.STORE_MAIN, mainStore);
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        MediaConfig.registerAll();
        StickerDisplayConfig.registerAll();
        LegacyConfigPolicies.registerAll();
    }

    @After
    public void tearDown() {
        ConfigStores.resetForTesting();
    }

    @Test
    public void all13KeysAreRegisteredWithExactLegacyDefaults() {
        assertEquals(10, MediaConfig.ALL_KEYS.size());
        assertEquals(6, StickerDisplayConfig.ALL_KEYS.size());
        for (ConfigKey<?> key : MediaConfig.ALL_KEYS) {
            assertNotNull("Missing MediaConfig key: " + key.getKey(),
                    ConfigRegistry.findKey(ConfigStores.STORE_MAIN, key.getKey()));
        }
        for (ConfigKey<?> key : StickerDisplayConfig.ALL_KEYS) {
            assertNotNull("Missing StickerDisplayConfig key: " + key.getKey(),
                    ConfigRegistry.findKey(ConfigStores.STORE_MAIN, key.getKey()));
        }

        assertTrue(MediaConfig.DISABLE_INSTANT_CAMERA.get());
        assertEquals(Integer.valueOf(MediaConfig.CAMERA_VIDEO_REAR), MediaConfig.CAMERA_IN_VIDEO_MESSAGES.getDefaultValue());
        assertFalse(MediaConfig.SHOW_SMALL_GIF.get());
        assertFalse(MediaConfig.TAKE_GIF_AS_VIDEO.get());
        assertFalse(MediaConfig.AUTO_PAUSE_VIDEO.get());
        assertTrue(MediaConfig.KEEP_VIDEO_PLAYING_WHEN_SCREEN_OFF.get());
        assertTrue(MediaConfig.DISABLE_PREVIEW_VIDEO_SOUND_SHORTCUT.get());
        assertFalse(MediaConfig.DONT_AUTO_PLAY_NEXT_VOICE.get());
        assertFalse(MediaConfig.SHOW_SPOILERS_DIRECTLY.get());

        assertFalse(StickerDisplayConfig.HIDE_TIME_FOR_STICKER.get());
        assertEquals(14.0f, StickerDisplayConfig.STICKER_SIZE.get(), 0.0001f);
        assertTrue(StickerDisplayConfig.DONT_SEND_GREETING_STICKER.get());
        assertFalse(StickerDisplayConfig.HIDE_GROUP_STICKER.get());
        assertEquals(Integer.valueOf(20), StickerDisplayConfig.MAX_RECENT_STICKER_COUNT.get());
        assertFalse(StickerDisplayConfig.MINIMIZED_STICKER_CREATOR.get());
    }

    @Test
    public void cameraInVideoMessagesLegacyMigrationDerivesFrontOrRearAndPreservesAsk() {
        // 1. Fresh install (no keys): RearVideoMessages absent -> derives 0 (front).
        MediaConfig.migrateLegacy();
        assertEquals(Integer.valueOf(MediaConfig.CAMERA_VIDEO_FRONT), MediaConfig.CAMERA_IN_VIDEO_MESSAGES.get());

        // 2. Legacy RearVideoMessages=true with absent CameraInVideoMessages -> derives 1 (rear).
        mainStore.remove(MediaConfig.KEY_CAMERA_IN_VIDEO_MESSAGES);
        mainStore.putBoolean(MediaConfig.KEY_LEGACY_REAR_VIDEO_MESSAGES, true);
        MediaConfig.migrateLegacy();
        assertEquals(Integer.valueOf(MediaConfig.CAMERA_VIDEO_REAR), MediaConfig.CAMERA_IN_VIDEO_MESSAGES.get());

        // 3. Explicit CameraInVideoMessages=2 (ask) is preserved even if RearVideoMessages=true.
        MediaConfig.CAMERA_IN_VIDEO_MESSAGES.set(MediaConfig.CAMERA_VIDEO_ASK);
        MediaConfig.migrateLegacy();
        assertEquals(Integer.valueOf(MediaConfig.CAMERA_VIDEO_ASK), MediaConfig.CAMERA_IN_VIDEO_MESSAGES.get());

        // 4. Out-of-range values rejected.
        assertFalse(MediaConfig.CAMERA_IN_VIDEO_MESSAGES.isValidValue(-1));
        assertFalse(MediaConfig.CAMERA_IN_VIDEO_MESSAGES.isValidValue(3));
    }

    @Test
    public void stickerSizePreservesDecimalsClampsRangeAndRespectsRecentStickerServerCap() {
        assertTrue(StickerDisplayConfig.isDefaultStickerSize());

        StickerDisplayConfig.setClampedStickerSize(9.25f);
        assertEquals(9.25f, StickerDisplayConfig.STICKER_SIZE.get(), 0.0001f);
        assertFalse(StickerDisplayConfig.isDefaultStickerSize());

        StickerDisplayConfig.setClampedStickerSize(0.5f);
        assertEquals(StickerDisplayConfig.MIN_STICKER_SIZE, StickerDisplayConfig.STICKER_SIZE.get(), 0.0001f);

        StickerDisplayConfig.setClampedStickerSize(99.0f);
        assertEquals(StickerDisplayConfig.MAX_STICKER_SIZE, StickerDisplayConfig.STICKER_SIZE.get(), 0.0001f);

        StickerDisplayConfig.setClampedStickerSize(Float.NaN);
        assertEquals(StickerDisplayConfig.DEFAULT_STICKER_SIZE, StickerDisplayConfig.STICKER_SIZE.get(), 0.0001f);

        StickerDisplayConfig.setClampedStickerSize(11.75f);
        StickerDisplayConfig.resetStickerSize();
        assertTrue(StickerDisplayConfig.isDefaultStickerSize());

        assertFalse(StickerDisplayConfig.STICKER_SIZE.isValidValue(1.9f));
        assertFalse(StickerDisplayConfig.STICKER_SIZE.isValidValue(20.1f));
        assertFalse(StickerDisplayConfig.STICKER_SIZE.isValidValue(Float.NaN));
        assertFalse(StickerDisplayConfig.STICKER_SIZE.isValidValue(Float.POSITIVE_INFINITY));

        assertEquals(Collections.singletonList(20), StickerDisplayConfig.getAvailableRecentStickerCounts(20));
        assertEquals(Arrays.asList(20, 30, 40, 50, 80, 100),
                StickerDisplayConfig.getAvailableRecentStickerCounts(100));
        assertEquals(10, StickerDisplayConfig.getAvailableRecentStickerCounts(200).size());
    }

    @Test
    public void mediaAndStickerKeysRoundTripBackupWithFloatSuffixViaConfigRegistryOnly() {
        Map<String, Object> neko = new LinkedHashMap<>();
        neko.put("DisableInstantCamera", false);
        neko.put("CameraInVideoMessages", 2);
        neko.put("ShowSmallGIF", true);
        neko.put("TakeGIFasVideo", true);
        neko.put("AutoPauseVideo", true);
        neko.put("KeepVideoPlayingWhenScreenOff", false);
        neko.put("DisablePreviewVideoSoundShortcut", false);
        neko.put("DontAutoPlayNextVoice", true);
        neko.put("showSpoilersDirectly", true);
        neko.put("HideTimeForSticker", true);
        neko.put("stickerSize", 11.25f);
        neko.put("DontSendGreetingSticker", false);
        neko.put("hideGroupSticker", true);
        neko.put("maxRecentStickerCount", 120);

        String exported = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? neko : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                false
        );
        JsonObject root = JsonParser.parseString(exported).getAsJsonObject();
        JsonObject nekoJson = root.getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertTrue("stickerSize must export as stickerSize_float", nekoJson.has("stickerSize_float"));
        assertEquals(11.25f, nekoJson.get("stickerSize_float").getAsFloat(), 0.0001f);

        Map<String, Object> decoded = SettingsBackupCodec.decodeImport(
                root,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType"
        ).get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(decoded);
        assertEquals(14, decoded.size());
        assertEquals(Boolean.FALSE, decoded.get("KeepVideoPlayingWhenScreenOff"));
        assertEquals(Integer.valueOf(2), decoded.get("CameraInVideoMessages"));
        assertEquals(11.25f, (Float) decoded.get("stickerSize"), 0.0001f);
        assertEquals(Integer.valueOf(120), decoded.get("maxRecentStickerCount"));

        // Out-of-range stickerSize_float and CameraInVideoMessages are rejected.
        JsonObject bad = JsonParser.parseString(
                "{\"nkmrcfg\":{\"stickerSize_float\":25.5,\"CameraInVideoMessages\":9,\"maxRecentStickerCount\":999}}"
        ).getAsJsonObject();
        Map<String, Object> decodedBad = SettingsBackupCodec.decodeImport(
                bad,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType"
        ).get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertTrue("Out-of-range values must be rejected", decodedBad.isEmpty());
    }
}
