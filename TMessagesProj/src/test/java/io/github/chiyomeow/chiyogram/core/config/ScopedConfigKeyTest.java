package io.github.chiyomeow.chiyogram.core.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

public class ScopedConfigKeyTest {

    private Map<String, ConfigStores.InMemoryConfigStore> stores;

    @Before
    public void setUp() {
        stores = new HashMap<>();
        ConfigRegistry.clearForTesting();
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
    }

    @After
    public void tearDown() {
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void isolatesPreferencesAcrossUsersDialogsAndMessages() {
        ScopedConfigKey<String> userPref = ScopedConfigKey.stringKey(
                ConfigStores.STORE_MAIN, "preferredLang", "en",
                BackupPolicy.NORMAL, ConfigScope.USER_ID, null);
        ScopedConfigKey<String> dialogPref = ScopedConfigKey.stringKey(
                ConfigStores.STORE_MAIN, "chatLang", "auto",
                BackupPolicy.NORMAL, ConfigScope.USER_DIALOG, null);
        ScopedConfigKey<Boolean> msgFlag = ScopedConfigKey.booleanKey(
                ConfigStores.STORE_MAIN, "msgExpanded", false,
                BackupPolicy.NORMAL, ConfigScope.USER_DIALOG_MESSAGE);

        userPref.setForUser(1001L, "ja");
        userPref.setForUser(2002L, "zh-CN");
        assertEquals("ja", userPref.getForUser(1001L));
        assertEquals("zh-CN", userPref.getForUser(2002L));
        assertEquals("en", userPref.getForUser(3003L));

        // Same negative supergroup dialogId isolated between user 1001 and user 2002.
        long groupDialogId = -1001987654321L;
        dialogPref.setForUserDialog(1001L, groupDialogId, "en");
        dialogPref.setForUserDialog(2002L, groupDialogId, "ko");
        assertEquals("en", dialogPref.getForUserDialog(1001L, groupDialogId));
        assertEquals("ko", dialogPref.getForUserDialog(2002L, groupDialogId));

        msgFlag.setForUserDialogMessage(1001L, groupDialogId, 42, true);
        assertTrue(msgFlag.getForUserDialogMessage(1001L, groupDialogId, 42));
        assertFalse(msgFlag.getForUserDialogMessage(1001L, groupDialogId, 43));
        assertFalse(msgFlag.getForUserDialogMessage(2002L, groupDialogId, 42));
    }

    @Test
    public void logoutAndSlotReuseClearsEphemeralSlotWithoutTouchingDurableUserData() {
        ScopedConfigKey<Boolean> slotDraft = ScopedConfigKey.booleanKey(
                ConfigStores.STORE_MAIN, "draftPending", false,
                BackupPolicy.DEVICE_ONLY, ConfigScope.ACCOUNT_SLOT);
        ScopedConfigKey<Integer> slotCursor = ScopedConfigKey.intKey(
                ConfigStores.STORE_MAIN, "syncCursor", 0,
                BackupPolicy.DEVICE_ONLY, ConfigScope.ACCOUNT_SLOT, v -> v >= 0);
        ScopedConfigKey<String> durableUserLang = ScopedConfigKey.stringKey(
                ConfigStores.STORE_MAIN, "userLang", "en",
                BackupPolicy.NORMAL, ConfigScope.USER_ID, null);

        // User A logs into slot 0; User B is on slot 1.
        slotDraft.setForAccountSlot(0, true);
        slotCursor.setForAccountSlot(0, 77);
        slotDraft.setForAccountSlot(1, true);
        durableUserLang.setForUser(1001L, "fr");

        // User A logs out of slot 0 -> slot 0 ephemeral state is wiped.
        int removed = ScopedConfigKey.clearAllForAccountSlot(ConfigStores.STORE_MAIN, 0);
        assertEquals(2, removed);

        // New User C logs into reused slot 0 -> gets clean defaults; slot 1 & User A durable data intact.
        assertFalse(slotDraft.getForAccountSlot(0));
        assertEquals(Integer.valueOf(0), slotCursor.getForAccountSlot(0));
        assertTrue(slotDraft.getForAccountSlot(1));
        assertEquals("fr", durableUserLang.getForUser(1001L));
    }

    @Test
    public void clearAllForUserRemovesUserDialogAndMessageDataOnlyForTargetUser() {
        ScopedConfigKey<String> userPref = ScopedConfigKey.stringKey(
                ConfigStores.STORE_MAIN, "uPref", "", BackupPolicy.NORMAL, ConfigScope.USER_ID, null);
        ScopedConfigKey<String> dialogPref = ScopedConfigKey.stringKey(
                ConfigStores.STORE_MAIN, "dPref", "", BackupPolicy.NORMAL, ConfigScope.USER_DIALOG, null);
        ScopedConfigKey<Boolean> msgPref = ScopedConfigKey.booleanKey(
                ConfigStores.STORE_MAIN, "mPref", false, BackupPolicy.NORMAL, ConfigScope.USER_DIALOG_MESSAGE);

        userPref.setForUser(10L, "a");
        dialogPref.setForUserDialog(10L, -100500L, "b");
        msgPref.setForUserDialogMessage(10L, -100500L, 99, true);

        // User 100 shares prefix "10" and must NOT be touched when clearing user 10.
        userPref.setForUser(100L, "keep-u");
        dialogPref.setForUserDialog(100L, -100500L, "keep-d");

        int removed = ScopedConfigKey.clearAllForUser(ConfigStores.STORE_MAIN, 10L);
        assertEquals(3, removed);

        assertEquals("", userPref.getForUser(10L));
        assertEquals("", dialogPref.getForUserDialog(10L, -100500L));
        assertFalse(msgPref.getForUserDialogMessage(10L, -100500L, 99));

        assertEquals("keep-u", userPref.getForUser(100L));
        assertEquals("keep-d", dialogPref.getForUserDialog(100L, -100500L));
    }

    @Test
    public void rejectsScopeMismatchAndInvalidIdentifiers() {
        ScopedConfigKey<String> userKey = ScopedConfigKey.stringKey(
                ConfigStores.STORE_MAIN, "onlyUser", "", BackupPolicy.NORMAL, ConfigScope.USER_ID, null);

        assertThrows(IllegalStateException.class, () -> userKey.getForAccountSlot(0));
        assertThrows(IllegalStateException.class, () -> userKey.getForUserDialog(1L, 2L));
        assertThrows(IllegalStateException.class, userKey::getGlobalOrDevice);

        assertThrows(IllegalArgumentException.class, () -> userKey.getForUser(0L));
        assertThrows(IllegalArgumentException.class, () -> userKey.getForUser(-5L));

        ScopedConfigKey<Boolean> slotKey = ScopedConfigKey.booleanKey(
                ConfigStores.STORE_MAIN, "slotFlag", false, BackupPolicy.DEVICE_ONLY, ConfigScope.ACCOUNT_SLOT);
        assertThrows(IllegalArgumentException.class, () -> slotKey.getForAccountSlot(-1));

        ScopedConfigKey<Boolean> msgKey = ScopedConfigKey.booleanKey(
                ConfigStores.STORE_MAIN, "msgFlag", false, BackupPolicy.NORMAL, ConfigScope.USER_DIALOG_MESSAGE);
        assertThrows(IllegalArgumentException.class, () -> msgKey.getForUserDialogMessage(1L, -100L, 0));
    }

    @Test
    public void enforcesValidatorOnWriteAndCorruptRead() {
        ScopedConfigKey<Integer> bounded = ScopedConfigKey.intKey(
                ConfigStores.STORE_MAIN, "ctxIndex", 2,
                BackupPolicy.NORMAL, ConfigScope.USER_ID, v -> v >= 0 && v <= 4);

        bounded.setForUser(42L, 3);
        assertEquals(Integer.valueOf(3), bounded.getForUser(42L));

        assertThrows(IllegalArgumentException.class, () -> bounded.setForUser(42L, 9));

        // Corrupt persisted value falls back to default.
        ConfigStores.main().putInt(bounded.keyForUser(42L), 99);
        assertEquals(Integer.valueOf(2), bounded.getForUser(42L));
    }

    @Test
    public void dynamicKeyRuleMatchesValidScopedKeysAndRejectsMalformedKeys() {
        ScopedConfigKey<String> dialogKey = ScopedConfigKey.stringKey(
                ConfigStores.STORE_MAIN, "perChatLang", "",
                BackupPolicy.NORMAL, ConfigScope.USER_DIALOG, null);
        ConfigRegistry.DynamicKeyRule rule = ConfigRegistry.registerDynamicRule(
                dialogKey.asDynamicKeyRule("perChatLangRule"));

        assertTrue(rule.keyMatcher.test("perChatLang_u12345_d-100999"));
        assertTrue(rule.keyMatcher.test("perChatLang_u1_d0"));
        assertFalse(rule.keyMatcher.test("perChatLang_u0_d123"));
        assertFalse(rule.keyMatcher.test("perChatLang_u-1_d123"));
        assertFalse(rule.keyMatcher.test("perChatLang_u123_d+5"));
        assertFalse(rule.keyMatcher.test("perChatLang_u123_dabc"));
        assertFalse(rule.keyMatcher.test("perChatLang_u123"));
    }
}
