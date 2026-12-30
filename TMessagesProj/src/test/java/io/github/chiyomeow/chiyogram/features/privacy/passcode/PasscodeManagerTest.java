package io.github.chiyomeow.chiyogram.features.privacy.passcode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Step 6B.3 unit tests verifying {@link PasscodeHasher}, {@link PasscodeManager}, authorization
 * context boundaries, legacy {@code Base64.DEFAULT} salt compatibility, multi-account logout and
 * slot reuse, main-lock toggle behavior, and read-only case-sensitive hidden settings links.
 */
public class PasscodeManagerTest {

    private ConfigStores.InMemoryConfigStore passcodeStore;
    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        passcodeStore = new ConfigStores.InMemoryConfigStore(PasscodeConfig.STORE_PASSCODE);
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        ConfigStores.setFactoryForTesting(name -> {
            if (PasscodeConfig.STORE_PASSCODE.equals(name)) {
                return passcodeStore;
            }
            if (ConfigStores.STORE_MAIN.equals(name)) {
                return mainStore;
            }
            return new ConfigStores.InMemoryConfigStore(name);
        });
    }

    @After
    public void tearDown() {
        ConfigStores.resetForTesting();
    }

    @Test
    public void legacyAndroidBase64DefaultNewlineSaltAndUtf8PasscodeVerifyAndCorruptDataFailsClosed() throws Exception {
        byte[] rawSalt = new byte[]{10, 20, 30, 40, 50, 60, 70, 80, 90, 100, 110, 120, -1, -2, -3, -4};
        String legacySaltWithNewline = Base64.getEncoder().encodeToString(rawSalt) + "\n";
        String utf8Passcode = "p@ss🔐密码";
        byte[] pwBytes = utf8Passcode.getBytes(StandardCharsets.UTF_8);
        byte[] buf = new byte[32 + pwBytes.length];
        System.arraycopy(rawSalt, 0, buf, 0, 16);
        System.arraycopy(pwBytes, 0, buf, 16, pwBytes.length);
        System.arraycopy(rawSalt, 0, buf, 16 + pwBytes.length, 16);
        byte[] sha = MessageDigest.getInstance("SHA-256").digest(buf);
        StringBuilder legacyHex = new StringBuilder();
        for (byte b : sha) {
            legacyHex.append(String.format(Locale.US, "%02X", b & 0xFF));
        }

        // Seed legacy stored format directly into nekopasscode store.
        passcodeStore.putString("passcodeHash0", legacyHex.toString());
        passcodeStore.putString("passcodeSalt0", legacySaltWithNewline);

        assertTrue("Legacy Base64.DEFAULT salt with trailing newline must validate",
                PasscodeManager.hasPasscodeForAccount(0));
        assertTrue("Legacy UTF-8 passcode must verify against newline-terminated salt",
                PasscodeHasher.verify(utf8Passcode, legacyHex.toString(), legacySaltWithNewline));
        assertTrue("Lowercase hex stored digest must also verify",
                PasscodeHasher.verify(utf8Passcode, legacyHex.toString().toLowerCase(Locale.US), legacySaltWithNewline));
        assertFalse("Wrong passcode must be rejected",
                PasscodeHasher.verify("wrong", legacyHex.toString(), legacySaltWithNewline));

        // Corrupt salt lengths & malformed Base64 / hex must fail closed without throwing.
        assertFalse(PasscodeHasher.isValidStoredCredential(legacyHex.toString(), ""));
        assertFalse(PasscodeHasher.isValidStoredCredential(legacyHex.toString(), Base64.getEncoder().encodeToString(new byte[8])));
        assertFalse(PasscodeHasher.isValidStoredCredential(legacyHex.toString(), "%%%not-base64%%%"));
        assertFalse(PasscodeHasher.isValidStoredCredential("short-hex", legacySaltWithNewline));
        assertFalse(PasscodeHasher.verify(utf8Passcode, legacyHex.toString(), Base64.getEncoder().encodeToString(new byte[4])));

        passcodeStore.putString("passcodeHash1", legacyHex.toString());
        passcodeStore.putString("passcodeSalt1", Base64.getEncoder().encodeToString(new byte[4]));
        passcodeStore.putBoolean("hide1", true);
        assertFalse("Corrupt salt must report hasPasscodeForAccount=false", PasscodeManager.hasPasscodeForAccount(1));
        assertFalse("Corrupt credential must never hide an account", PasscodeManager.isAccountHidden(1, true));
    }

    @Test
    public void authorizationMatrixRestrictsAccountSwitchAndPanicToAppUnlockOnly() {
        assertTrue(PasscodeManager.setPasscodeForAccount("1111", 0));
        assertTrue(PasscodeManager.setPasscodeForAccount("2222", 1));
        assertTrue(PasscodeManager.setPasscodeForAccount("9999", PasscodeManager.PANIC_ACCOUNT_ID));
        PasscodeManager.setAccountAllowPanic(0, true);
        PasscodeManager.setAccountAllowPanic(1, false);

        RecordingRuntime runtime = new RecordingRuntime(4, 0, 1);

        // 1) MANAGE_SETTINGS: neither account passcode nor panic code has any side effect!
        assertEquals(PasscodeManager.VerificationOutcome.FALLBACK_TO_MAIN,
                PasscodeManager.verify(PasscodeManager.AuthContext.MANAGE_SETTINGS, "2222", runtime));
        assertEquals(PasscodeManager.VerificationOutcome.FALLBACK_TO_MAIN,
                PasscodeManager.verify(PasscodeManager.AuthContext.MANAGE_SETTINGS, "9999", runtime));
        assertTrue("MANAGE_SETTINGS must never switch accounts", runtime.switchedAccounts.isEmpty());
        assertTrue("MANAGE_SETTINGS must never trigger panic logout", runtime.loggedOutAccounts.isEmpty());

        // 2) GRAM_WALLET: neither account passcode nor panic code has any side effect!
        assertEquals(PasscodeManager.VerificationOutcome.FALLBACK_TO_MAIN,
                PasscodeManager.verify(PasscodeManager.AuthContext.GRAM_WALLET, "2222", runtime));
        assertEquals(PasscodeManager.VerificationOutcome.FALLBACK_TO_MAIN,
                PasscodeManager.verify(PasscodeManager.AuthContext.GRAM_WALLET, "9999", runtime));
        assertTrue("GRAM_WALLET must never switch accounts", runtime.switchedAccounts.isEmpty());
        assertTrue("GRAM_WALLET must never trigger panic logout", runtime.loggedOutAccounts.isEmpty());

        // 3) APP_UNLOCK: account passcode switches account; panic code logs out ONLY allowPanic accounts!
        assertEquals(PasscodeManager.VerificationOutcome.UNLOCKED_ACCOUNT,
                PasscodeManager.verify(PasscodeManager.AuthContext.APP_UNLOCK, "2222", runtime));
        assertEquals(List.of(1), runtime.switchedAccounts);
        assertTrue(runtime.loggedOutAccounts.isEmpty());

        assertEquals(PasscodeManager.VerificationOutcome.PANIC_TRIGGERED,
                PasscodeManager.verify(PasscodeManager.AuthContext.APP_UNLOCK, "9999", runtime));
        assertEquals("Panic must log out only accounts with allowPanic=true",
                List.of(0), runtime.loggedOutAccounts);
    }

    @Test
    public void logoutClearsSlotCredentialsAndLastAccountLogoutClearsGlobalPanicAndHiddenState() {
        assertTrue(PasscodeManager.setPasscodeForAccount("alphaPass", 0));
        PasscodeManager.setHideAccount(0, true);
        PasscodeManager.setAccountAllowPanic(0, false);

        assertTrue(PasscodeManager.setPasscodeForAccount("betaPass", 1));
        PasscodeManager.setHideAccount(1, true);

        assertTrue(PasscodeManager.setPasscodeForAccount("panicPass", PasscodeManager.PANIC_ACCOUNT_ID));
        PasscodeManager.setHideSettings(true);

        // Single account logout clears ONLY slot 0 (including allowPanic -> back to default true),
        // leaving slot 1 and global panic code intact.
        PasscodeManager.onAccountLogout(0);
        assertFalse(PasscodeManager.hasPasscodeForAccount(0));
        assertFalse(PasscodeManager.isAccountHidden(0, true));
        assertTrue("allowPanic must reset to default true after logout", PasscodeManager.isAccountAllowPanic(0));
        assertTrue(PasscodeManager.hasPasscodeForAccount(1));
        assertTrue(PasscodeManager.isAccountHidden(1, true));
        assertTrue(PasscodeManager.hasPanicCode());

        // Disabling main Telegram passcode reveals hidden accounts immediately; re-enabling restores them.
        assertFalse("Disabled main lock must not hide accounts", PasscodeManager.isAccountHidden(1, false));
        assertTrue("Re-enabled main lock restores hidden flag", PasscodeManager.isAccountHidden(1, true));

        // Last account logout wipes global panic code, hidden settings, and remaining slot entries.
        PasscodeManager.onAllAccountsLoggedOut();
        assertFalse(PasscodeManager.hasPasscodeForAccount(1));
        assertFalse(PasscodeManager.hasPanicCode());
        assertFalse(PasscodeManager.isSettingsHidden());
        assertEquals("", PasscodeManager.findExistingSettingsKey());
        assertFalse(PasscodeManager.isEnabled(4));
    }

    @Test
    public void hiddenSettingsKeyIsReadOnlyCaseSensitiveAndDoesNotMarkPasscodeEnabled() {
        // Fresh store: matching random segments MUST NOT write settingsHash!
        assertEquals("", PasscodeManager.findExistingSettingsKey());
        assertFalse(PasscodeManager.matchesSettingsKey("general"));
        assertFalse(PasscodeManager.matchesSettingsKey(""));
        assertFalse(PasscodeManager.matchesSettingsKey(null));
        assertTrue("Normal deep-link lookups must leave nekopasscode store untouched",
                passcodeStore.getAll().isEmpty());
        assertFalse(PasscodeManager.isEnabled(4));

        // Creating the settings key and hiding settings still does NOT count as enabled passcode.
        String key = PasscodeManager.getOrCreateSettingsKey();
        assertEquals(11, key.length());
        assertFalse("settingsHash alone must not make isEnabled() true", PasscodeManager.isEnabled(4));
        PasscodeManager.setHideSettings(true);
        assertFalse("hideSettings alone must not make isEnabled() true", PasscodeManager.isEnabled(4));

        // Exact case-sensitive match succeeds; altered case fails!
        assertTrue(PasscodeManager.matchesSettingsKey(key));
        String flipped = flipCase(key);
        assertNotEquals(key, flipped);
        assertFalse("Hidden settings link must require exact case match",
                PasscodeManager.matchesSettingsKey(flipped));
    }

    private static String flipCase(String input) {
        char[] chars = input.toCharArray();
        boolean flippedAny = false;
        for (int i = 0; i < chars.length; i++) {
            char c = chars[i];
            if (Character.isUpperCase(c)) {
                chars[i] = Character.toLowerCase(c);
                flippedAny = true;
            } else if (Character.isLowerCase(c)) {
                chars[i] = Character.toUpperCase(c);
                flippedAny = true;
            }
        }
        if (!flippedAny) {
            return input + "a";
        }
        return new String(chars);
    }

    private static final class RecordingRuntime implements PasscodeManager.AccountRuntime {
        private final int maxAccounts;
        private final Set<Integer> activeAccounts = new HashSet<>();
        final List<Integer> switchedAccounts = new ArrayList<>();
        final List<Integer> loggedOutAccounts = new ArrayList<>();

        RecordingRuntime(int maxAccounts, int... active) {
            this.maxAccounts = maxAccounts;
            for (int a : active) {
                activeAccounts.add(a);
            }
        }

        @Override
        public int getMaxAccountCount() {
            return maxAccounts;
        }

        @Override
        public boolean isAccountActivated(int account) {
            return activeAccounts.contains(account);
        }

        @Override
        public void performLogout(int account) {
            loggedOutAccounts.add(account);
            activeAccounts.remove(account);
        }

        @Override
        public boolean switchToAccount(int account) {
            switchedAccounts.add(account);
            return true;
        }
    }
}
