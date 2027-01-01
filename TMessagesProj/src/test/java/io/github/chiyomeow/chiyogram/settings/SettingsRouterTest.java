package io.github.chiyomeow.chiyogram.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.privacy.passcode.PasscodeConfig;
import io.github.chiyomeow.chiyogram.features.privacy.passcode.PasscodeManager;
import io.github.chiyomeow.chiyogram.settings.navigation.SettingsRouter;
import io.github.chiyomeow.chiyogram.settings.screens.AppearanceSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.ChiyoSettingsRegistry;
import io.github.chiyomeow.chiyogram.settings.screens.ExperimentalSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.GeneralSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.history.AyuSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.history.SpySettingsActivity;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;

/**
 * Step 6C.2 unit tests for {@link SettingsRouter}: all root/alias URI forms (with and without
 * trailing slash), {@code r/row} and {@code v/value} precedence, legacy General->Appearance and
 * Experimental->Ayu/Spy row fallbacks, hidden Passcode key read-only case-sensitive matching,
 * {@code send_logs}, and unknown path handling.
 */
public class SettingsRouterTest {

    private ConfigStores.InMemoryConfigStore mainStore;
    private ConfigStores.InMemoryConfigStore passcodeStore;

    @Before
    public void setUp() {
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        passcodeStore = new ConfigStores.InMemoryConfigStore(PasscodeConfig.STORE_PASSCODE);
        ConfigStores.setFactoryForTesting(name -> {
            if (PasscodeConfig.STORE_PASSCODE.equals(name)) {
                return passcodeStore;
            }
            if (ConfigStores.STORE_MAIN.equals(name)) {
                return mainStore;
            }
            return new ConfigStores.InMemoryConfigStore(name);
        });
        SettingsSearchIndex.clearForTesting();
        ChiyoSettingsRegistry.registerAll();
    }

    @After
    public void tearDown() {
        SettingsSearchIndex.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void webAndTgSchemePrefixesCoverTrailingSlashNoSlashAndRejectUnrelatedUrls() {
        assertTrue(SettingsRouter.isSettingsWebPath("nasettings"));
        assertTrue(SettingsRouter.isSettingsWebPath("nasettings/"));
        assertTrue(SettingsRouter.isSettingsWebPath("nasettings/general"));
        assertTrue(SettingsRouter.isSettingsWebPath("n-settings"));
        assertTrue(SettingsRouter.isSettingsWebPath("n-settings/"));
        assertTrue(SettingsRouter.isSettingsWebPath("chiyo-settings"));
        assertTrue(SettingsRouter.isSettingsWebPath("chiyo-settings/"));
        assertTrue(SettingsRouter.isSettingsWebPath("chiyo-settings/translator"));

        assertFalse(SettingsRouter.isSettingsWebPath("nasettings_other"));
        assertFalse(SettingsRouter.isSettingsWebPath("chiyo-settings2"));
        assertFalse(SettingsRouter.isSettingsWebPath("settings"));
        assertFalse(SettingsRouter.isSettingsWebPath(""));

        assertEquals("tg://t.me/nasettings", SettingsRouter.normalizeTgSchemeUrl("tg:neko"));
        assertEquals("tg://t.me/nasettings", SettingsRouter.normalizeTgSchemeUrl("tg://neko"));
        assertEquals("tg://t.me/nasettings/", SettingsRouter.normalizeTgSchemeUrl("tg://neko/"));
        assertEquals("tg://t.me/nasettings/general?r=foo", SettingsRouter.normalizeTgSchemeUrl("tg:neko/general?r=foo"));
        assertEquals("tg://t.me/n-settings/ayu", SettingsRouter.normalizeTgSchemeUrl("tg://n-settings/ayu"));
        assertEquals("tg://t.me/chiyo-settings", SettingsRouter.normalizeTgSchemeUrl("tg://chiyo-settings"));
        assertEquals("tg://t.me/chiyo-settings/chats?r=bar", SettingsRouter.normalizeTgSchemeUrl("tg:chiyo-settings/chats?r=bar"));

        assertNull("Must NOT hijack unrelated tg://nekobot links",
                SettingsRouter.normalizeTgSchemeUrl("tg://nekobot"));
        assertNull("Must NOT hijack unrelated tg:neko_chan links",
                SettingsRouter.normalizeTgSchemeUrl("tg:neko_chan"));
        assertNull(SettingsRouter.normalizeTgSchemeUrl("https://t.me/nasettings"));
    }

    @Test
    public void rootAndSubScreenRoutesParseWithAndWithoutTrailingSlash() {
        for (String rootUrl : new String[]{
                "https://t.me/nasettings",
                "https://t.me/nasettings/",
                "https://t.me/n-settings",
                "https://t.me/n-settings/",
                "https://t.me/chiyo-settings",
                "https://t.me/chiyo-settings/",
                "tg:neko",
                "tg://neko",
                "tg://neko/",
                "tg://chiyo-settings",
                "tg://chiyo-settings/"
        }) {
            SettingsRouter.ParsedRoute route = SettingsRouter.parseUrl(rootUrl);
            assertEquals("Expected ROOT for " + rootUrl, SettingsRouter.RouteKind.ROOT, route.kind);
        }

        SettingsRouter.ParsedRoute general = SettingsRouter.parseUrl("https://t.me/chiyo-settings/g?r=ipv6&v=true");
        assertEquals(SettingsRouter.RouteKind.SCREEN, general.kind);
        assertNotNull(general.screen);
        assertEquals(GeneralSettingsActivity.SCREEN_KEY, general.screen.screenKey);
        assertEquals("ipv6", general.rowKey);
        assertEquals("true", general.value);

        SettingsRouter.ParsedRoute logs = SettingsRouter.parseUrl("tg://neko/send_logs");
        assertEquals(SettingsRouter.RouteKind.SEND_LOGS, logs.kind);

        assertEquals(SettingsRouter.RouteKind.UNKNOWN,
                SettingsRouter.parseUrl("https://t.me/nasettings/does_not_exist").kind);
        assertEquals(SettingsRouter.RouteKind.UNKNOWN,
                SettingsRouter.parseUrl("https://t.me/nasettings/general/extra").kind);
        assertEquals(SettingsRouter.RouteKind.UNKNOWN,
                SettingsRouter.parseUrl("https://t.me/other/general").kind);
    }

    @Test
    public void queryParameterPrecedencePrefersShortKeysOverLongAliases() {
        SettingsRouter.ParsedRoute both = SettingsRouter.parseUrl(
                "https://t.me/nasettings/general?r=shortRow&row=longRow&v=shortVal&value=longVal");
        assertEquals("shortRow", both.rowKey);
        assertEquals("shortVal", both.value);

        SettingsRouter.ParsedRoute longOnly = SettingsRouter.parseUrl(
                "https://t.me/nasettings/general?row=longRow&value=longVal");
        assertEquals("longRow", longOnly.rowKey);
        assertEquals("longVal", longOnly.value);

        SettingsRouter.ParsedRoute emptyShortFallsBackToLong = SettingsRouter.parseUrl(
                "https://t.me/nasettings/general?r=&row=fallbackRow&v=&value=fallbackVal");
        assertEquals("fallbackRow", emptyShortFallsBackToLong.rowKey);
        assertEquals("fallbackVal", emptyShortFallsBackToLong.value);
    }

    @Test
    public void legacyGeneralToAppearanceAndExperimentalToAyuSpyFallbacksWork() {
        SettingsSearchIndex.ScreenDescriptor appearance =
                SettingsSearchIndex.findByKey(AppearanceSettingsActivity.SCREEN_KEY);
        assertNotNull(appearance);
        String appearanceRowKey = appearance.rows.get(0).rowKey;

        SettingsRouter.ParsedRoute redirectedApp = SettingsRouter.parseUrl(
                "https://t.me/nasettings/general?r=" + appearanceRowKey);
        assertEquals(SettingsRouter.RouteKind.SCREEN, redirectedApp.kind);
        assertNotNull(redirectedApp.screen);
        assertEquals(AppearanceSettingsActivity.SCREEN_KEY, redirectedApp.screen.screenKey);
        assertEquals(appearanceRowKey, redirectedApp.rowKey);

        SettingsSearchIndex.ScreenDescriptor ayu =
                SettingsSearchIndex.findByKey(AyuSettingsActivity.SCREEN_KEY);
        SettingsSearchIndex.ScreenDescriptor spy =
                SettingsSearchIndex.findByKey(SpySettingsActivity.SCREEN_KEY);
        assertNotNull(ayu);
        assertNotNull(spy);
        String ayuRowKey = ayu.rows.get(0).rowKey;
        String spyRowKey = spy.rows.get(0).rowKey;

        SettingsRouter.ParsedRoute redirectedAyu = SettingsRouter.parseUrl(
                "https://t.me/nasettings/experimental?r=" + ayuRowKey);
        assertEquals(AyuSettingsActivity.SCREEN_KEY, redirectedAyu.screen.screenKey);

        SettingsRouter.ParsedRoute redirectedSpy = SettingsRouter.parseUrl(
                "https://t.me/nasettings/e?r=" + spyRowKey);
        assertEquals(SpySettingsActivity.SCREEN_KEY, redirectedSpy.screen.screenKey);

        // Unknown row under experimental stays on Experimental so screen-level unknown handling triggers.
        SettingsRouter.ParsedRoute unknownRowOnExp = SettingsRouter.parseUrl(
                "https://t.me/nasettings/e?r=definitely_missing_row");
        assertEquals(ExperimentalSettingsActivity.SCREEN_KEY, unknownRowOnExp.screen.screenKey);
    }

    @Test
    public void hiddenPasscodeKeyMatchesCaseSensitivelyWithoutMutatingStore() {
        // When no passcode key exists, lookup must return UNKNOWN and leave nekopasscode untouched.
        assertEquals(SettingsRouter.RouteKind.UNKNOWN,
                SettingsRouter.parseUrl("https://t.me/nasettings/passcode").kind);
        assertTrue("Routing must never write a passcode settings key", passcodeStore.getAll().isEmpty());

        // Seed an exact mixed-case key and verify case-sensitive match.
        String secretKey = "XyZ9SecretKey";
        passcodeStore.putString("settingsHash", secretKey);
        assertTrue(PasscodeManager.matchesSettingsKey(secretKey));

        SettingsRouter.ParsedRoute exactMatch = SettingsRouter.parseUrl(
                "https://t.me/chiyo-settings/" + secretKey + "?r=hideSettings");
        assertEquals(SettingsRouter.RouteKind.PASSCODE, exactMatch.kind);
        assertEquals("hideSettings", exactMatch.rowKey);

        SettingsRouter.ParsedRoute tgExactMatch = SettingsRouter.parseUrl(
                "tg://neko/" + secretKey);
        assertEquals(SettingsRouter.RouteKind.PASSCODE, tgExactMatch.kind);

        SettingsRouter.ParsedRoute wrongCase = SettingsRouter.parseUrl(
                "https://t.me/chiyo-settings/" + secretKey.toLowerCase());
        assertEquals("Passcode settings key must remain strictly case-sensitive",
                SettingsRouter.RouteKind.UNKNOWN, wrongCase.kind);
    }
}
