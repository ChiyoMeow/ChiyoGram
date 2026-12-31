package io.github.chiyomeow.chiyogram.features.privacy.passcode;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.SharedConfig;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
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

    @Test
    public void pinSwitchDetectsIncompatibleTextAndLegacyCredentialsWhilePreservingFourDigitPins() {
        // Account 0 has a 4-digit PIN (compatible with both PIN and Password main lock).
        assertTrue(PasscodeManager.setPasscodeForAccount("1234", 0));
        PasscodeManager.setHideAccount(0, true);
        assertEquals(PasscodeManager.CREDENTIAL_TYPE_PIN, PasscodeManager.getCredentialType(0));

        // Account 1 has an alphanumeric text passcode and is hidden.
        assertTrue(PasscodeManager.setPasscodeForAccount("Secret99", 1));
        PasscodeManager.setHideAccount(1, true);
        assertEquals(PasscodeManager.CREDENTIAL_TYPE_PASSWORD, PasscodeManager.getCredentialType(1));

        // Panic code is alphanumeric.
        assertTrue(PasscodeManager.setPasscodeForAccount("panic-now", PasscodeManager.PANIC_ACCOUNT_ID));
        assertEquals(PasscodeManager.CREDENTIAL_TYPE_PASSWORD,
                PasscodeManager.getCredentialType(PasscodeManager.PANIC_ACCOUNT_ID));

        // Switching to text password is always compatible (4-digit PINs can still be typed on text keyboard).
        assertFalse(PasscodeManager.hasCredentialsIncompatibleWithMainPasscodeType(
                PasscodeManager.MAIN_TYPE_PASSWORD, 4));
        assertEquals(0, PasscodeManager.removeCredentialsIncompatibleWithMainPasscodeType(
                PasscodeManager.MAIN_TYPE_PASSWORD, 4));

        // Switching to 4-digit PIN (or re-enabling main lock as PIN after disabling) detects incompatibility
        // AND detects that hidden accounts will be affected.
        assertTrue(PasscodeManager.hasCredentialsIncompatibleWithMainPasscodeType(
                PasscodeManager.MAIN_TYPE_PIN, 4));
        assertTrue(PasscodeManager.hasHiddenAccountsIncompatibleWithPin(4));

        // User-confirmed selective cleanup removes ONLY incompatible entries (account 1 + panic),
        // revealing account 1 while preserving PIN-typed account 0 and its hidden state.
        int removed = PasscodeManager.removeCredentialsIncompatibleWithMainPasscodeType(
                PasscodeManager.MAIN_TYPE_PIN, 4);
        assertEquals(2, removed);
        assertTrue("Compatible 4-digit PIN account must be preserved",
                PasscodeManager.hasPasscodeForAccount(0));
        assertTrue("Compatible hidden PIN account must remain hidden",
                PasscodeManager.isAccountHidden(0, true));
        assertFalse("Incompatible text account passcode must be cleared",
                PasscodeManager.hasPasscodeForAccount(1));
        assertFalse("Cleared incompatible account must no longer be hidden",
                PasscodeManager.isAccountHidden(1, true));
        assertFalse("Incompatible text panic code must be cleared",
                PasscodeManager.hasPanicCode());
        assertFalse(PasscodeManager.hasCredentialsIncompatibleWithMainPasscodeType(
                PasscodeManager.MAIN_TYPE_PIN, 4));

        // Legacy credentials lacking passcodeType metadata must conservatively be treated as incompatible with PIN.
        passcodeStore.putString("passcodeHash2", "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF");
        passcodeStore.putString("passcodeSalt2", Base64.getEncoder().encodeToString(new byte[16]) + "\n");
        passcodeStore.putBoolean("hide2", true);
        assertEquals(PasscodeManager.CREDENTIAL_TYPE_UNKNOWN, PasscodeManager.getCredentialType(2));
        assertTrue(PasscodeManager.hasCredentialsIncompatibleWithMainPasscodeType(
                PasscodeManager.MAIN_TYPE_PIN, 4));
        assertTrue(PasscodeManager.hasHiddenAccountsIncompatibleWithPin(4));
        assertEquals(1, PasscodeManager.removeCredentialsIncompatibleWithMainPasscodeType(
                PasscodeManager.MAIN_TYPE_PIN, 4));
        assertFalse(PasscodeManager.hasPasscodeForAccount(2));
    }

    @Test
    public void setPasscodeForAccountReturnsFalseOnInvalidInputAndStoreFailure() {
        assertFalse(PasscodeManager.setPasscodeForAccount(null, 0));
        assertFalse(PasscodeManager.setPasscodeForAccount("", 0));
        assertFalse(PasscodeManager.hasPasscodeForAccount(0));

        // Inject a failing ConfigStore editor to verify write failures return false without throwing.
        ConfigStores.setFactoryForTesting(name -> new io.github.chiyomeow.chiyogram.core.config.ConfigStore() {
            @Override public String getName() { return name; }
            @Override public boolean contains(String key) { return false; }
            @Override public boolean getBoolean(String key, boolean defaultValue) { return defaultValue; }
            @Override public int getInt(String key, int defaultValue) { return defaultValue; }
            @Override public long getLong(String key, long defaultValue) { return defaultValue; }
            @Override public float getFloat(String key, float defaultValue) { return defaultValue; }
            @Override public String getString(String key, String defaultValue) { return defaultValue; }
            @Override public java.util.Map<String, ?> getAll() { return java.util.Collections.emptyMap(); }
            @Override public void putBoolean(String key, boolean value) { throw new IllegalStateException("disk full"); }
            @Override public void putInt(String key, int value) { throw new IllegalStateException("disk full"); }
            @Override public void putLong(String key, long value) { throw new IllegalStateException("disk full"); }
            @Override public void putFloat(String key, float value) { throw new IllegalStateException("disk full"); }
            @Override public void putString(String key, String value) { throw new IllegalStateException("disk full"); }
            @Override public void remove(String key) { throw new IllegalStateException("disk full"); }
            @Override public void removeAll(java.util.Collection<String> keys) { throw new IllegalStateException("disk full"); }
            @Override public void edit(java.util.function.Consumer<BatchEditor> editor) {
                throw new IllegalStateException("disk full");
            }
        });
        assertFalse("Store write exception must return false cleanly",
                PasscodeManager.setPasscodeForAccount("1234", 0));
    }

    @Test
    public void failedMainPasscodePreparationPreservesOriginalMainLockAccountsHiddenFlagsAndPanic() {
        // Seed a compatible PIN account (0), an incompatible hidden text account (1), and an incompatible panic code.
        assertTrue(PasscodeManager.setPasscodeForAccount("1234", 0));
        PasscodeManager.setHideAccount(0, true);
        assertTrue(PasscodeManager.setPasscodeForAccount("AlphaSecret99", 1));
        PasscodeManager.setHideAccount(1, true);
        assertTrue(PasscodeManager.setPasscodeForAccount("panic-alpha", PasscodeManager.PANIC_ACCOUNT_ID));

        String[] mainHash = {"ORIG_MAIN_HASH"};
        int[] mainType = {PasscodeManager.MAIN_TYPE_PASSWORD};
        int[] commitCalls = {0};

        // 1) Injected preparation exception during confirmed switch to PIN ->
        //    MUST abort cleanly without modifying main lock, account passcodes, hidden flags, or panic!
        boolean appliedOnThrow = PasscodeManager.applyMainPasscodeChange(
                "5678",
                PasscodeManager.MAIN_TYPE_PIN,
                4,
                true,
                pass -> {
                    throw new IllegalStateException("simulated SHA-256 / RNG failure");
                },
                (prepared, targetType) -> {
                    commitCalls[0]++;
                    mainHash[0] = prepared.hashHex;
                    mainType[0] = targetType;
                    return true;
                }
        );
        assertFalse(appliedOnThrow);
        assertEquals(0, commitCalls[0]);
        assertEquals("ORIG_MAIN_HASH", mainHash[0]);
        assertEquals(PasscodeManager.MAIN_TYPE_PASSWORD, mainType[0]);
        assertTrue("Account 0 PIN must remain intact", PasscodeManager.hasPasscodeForAccount(0));
        assertTrue("Account 0 hidden flag must remain intact", PasscodeManager.isAccountHidden(0, true));
        assertTrue("Account 1 text passcode must remain intact on failed preparation",
                PasscodeManager.hasPasscodeForAccount(1));
        assertTrue("Account 1 hidden flag must remain intact on failed preparation",
                PasscodeManager.isAccountHidden(1, true));
        assertTrue("Panic code must remain intact on failed preparation",
                PasscodeManager.hasPanicCode());

        // 2) Injected null prepared payload or failed commit -> STILL leaves everything untouched!
        assertFalse(PasscodeManager.applyMainPasscodeChange(
                "5678", PasscodeManager.MAIN_TYPE_PIN, 4, true, pass -> null,
                (prepared, targetType) -> {
                    commitCalls[0]++;
                    return true;
                }));
        assertFalse(PasscodeManager.applyMainPasscodeChange(
                "5678", PasscodeManager.MAIN_TYPE_PIN, 4, true,
                (prepared, targetType) -> false));
        assertEquals(0, commitCalls[0]);
        assertTrue(PasscodeManager.hasPasscodeForAccount(1));
        assertTrue(PasscodeManager.isAccountHidden(1, true));
        assertTrue(PasscodeManager.hasPanicCode());
    }

    @Test
    public void confirmedPinSwitchPreparesAndCommitsMainLockBeforeClearingIncompatibleCredentials() {
        assertTrue(PasscodeManager.setPasscodeForAccount("1234", 0));
        PasscodeManager.setHideAccount(0, true);
        assertTrue(PasscodeManager.setPasscodeForAccount("AlphaSecret99", 1));
        PasscodeManager.setHideAccount(1, true);
        assertTrue(PasscodeManager.setPasscodeForAccount("panic-alpha", PasscodeManager.PANIC_ACCOUNT_ID));

        List<String> events = new ArrayList<>();
        PasscodeHasher.PreparedMainPasscode[] committedPayload = new PasscodeHasher.PreparedMainPasscode[1];
        int[] committedType = {-1};

        boolean applied = PasscodeManager.applyMainPasscodeChange(
                "4321",
                PasscodeManager.MAIN_TYPE_PIN,
                4,
                true,
                (prepared, targetType) -> {
                    // During commit, incompatible credentials MUST STILL EXIST (not cleared prematurely!).
                    assertTrue("Incompatible account must not be removed before main lock commits",
                            PasscodeManager.hasPasscodeForAccount(1));
                    assertTrue("Incompatible panic must not be removed before main lock commits",
                            PasscodeManager.hasPanicCode());
                    events.add("committed_main");
                    committedPayload[0] = prepared;
                    committedType[0] = targetType;
                    return true;
                }
        );

        assertTrue(applied);
        assertEquals(List.of("committed_main"), events);
        assertEquals(PasscodeManager.MAIN_TYPE_PIN, committedType[0]);
        assertEquals(PasscodeHasher.computeHashHex("4321", committedPayload[0].salt), committedPayload[0].hashHex);
        // Compatible 4-digit PIN account & hidden state preserved; incompatible text account & panic cleared!
        assertTrue(PasscodeManager.hasPasscodeForAccount(0));
        assertTrue(PasscodeManager.isAccountHidden(0, true));
        assertFalse(PasscodeManager.hasPasscodeForAccount(1));
        assertFalse(PasscodeManager.isAccountHidden(1, true));
        assertFalse(PasscodeManager.hasPanicCode());
        assertFalse("Pending cleanup marker must be cleared after atomic commit",
                passcodeStore.contains(PasscodeManager.KEY_PENDING_PIN_CLEANUP_HASH));
    }

    @Test
    public void preparationSucceededButProductionStoreIsUnavailable() {
        assertNull(ApplicationLoader.applicationContext);
        assertTrue(PasscodeManager.setPasscodeForAccount("legacy-example", 1));
        PasscodeManager.setHideAccount(1, true);
        assertTrue(PasscodeManager.setPasscodeForAccount("panic-example", PasscodeManager.PANIC_ACCOUNT_ID));

        byte[] previousSalt = SharedConfig.passcodeSalt;
        String previousHash = SharedConfig.passcodeHash;
        int previousType = SharedConfig.passcodeType;
        boolean previousCapture = SharedConfig.allowScreenCapture;
        try {
            boolean applied = PasscodeManager.applyMainPasscodeChange(
                    "4321",
                    PasscodeManager.MAIN_TYPE_PIN,
                    4,
                    true,
                    PasscodeManager::commitProductionMainPasscode
            );
            assertFalse("unavailable store, applied=" + applied
                    + ", previous credential present=" + PasscodeManager.hasPasscodeForAccount(1), applied);
            assertTrue("Original incompatible account passcode must survive failed production commit",
                    PasscodeManager.hasPasscodeForAccount(1));
            assertTrue("Original hidden account flag must survive failed production commit",
                    PasscodeManager.isAccountHidden(1, true));
            assertTrue("Original panic code must survive failed production commit",
                    PasscodeManager.hasPanicCode());
            assertArrayEquals("SharedConfig.passcodeSalt must remain untouched", previousSalt, SharedConfig.passcodeSalt);
            assertEquals("SharedConfig.passcodeHash must remain untouched", previousHash, SharedConfig.passcodeHash);
            assertEquals("SharedConfig.passcodeType must remain untouched", previousType, SharedConfig.passcodeType);
            assertEquals("SharedConfig.allowScreenCapture must remain untouched",
                    previousCapture, SharedConfig.allowScreenCapture);
            assertFalse("Pending cleanup marker must be removed when production commit fails",
                    passcodeStore.contains(PasscodeManager.KEY_PENDING_PIN_CLEANUP_HASH));
        } finally {
            SharedConfig.passcodeSalt = previousSalt;
            SharedConfig.passcodeHash = previousHash;
            SharedConfig.passcodeType = previousType;
            SharedConfig.allowScreenCapture = previousCapture;
        }
    }

    @Test
    public void twoStoreCrashRecoveryReconcilesOnlyWhenNewMainPinCommitted() {
        assertTrue(PasscodeManager.setPasscodeForAccount("1234", 0));
        PasscodeManager.setHideAccount(0, true);
        assertTrue(PasscodeManager.setPasscodeForAccount("AlphaSecret99", 1));
        PasscodeManager.setHideAccount(1, true);
        assertTrue(PasscodeManager.setPasscodeForAccount("panic-alpha", PasscodeManager.PANIC_ACCOUNT_ID));

        String candidatePinHash = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF";
        String oldPasswordHash = "FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210";

        // Case 1: Crash BEFORE userconfing persisted the new PIN -> marker exists, but loaded main
        // hash is still the old password hash. Startup recovery MUST drop stale marker and KEEP credentials!
        passcodeStore.putString(PasscodeManager.KEY_PENDING_PIN_CLEANUP_HASH, candidatePinHash);
        assertFalse(PasscodeManager.reconcilePendingPinCleanup(
                oldPasswordHash, PasscodeManager.MAIN_TYPE_PASSWORD, 4));
        assertFalse(passcodeStore.contains(PasscodeManager.KEY_PENDING_PIN_CLEANUP_HASH));
        assertTrue("Uncommitted switch must preserve incompatible account credential",
                PasscodeManager.hasPasscodeForAccount(1));
        assertTrue(PasscodeManager.isAccountHidden(1, true));
        assertTrue("Uncommitted switch must preserve panic code", PasscodeManager.hasPanicCode());

        // Case 2: Crash AFTER userconfing persisted the new PIN, BEFORE nekopasscode finished cleanup ->
        // loaded main hash matches marker & type is PIN. Startup recovery finishes removing incompatible
        // credentials while keeping compatible 4-digit PIN account intact!
        passcodeStore.putString(PasscodeManager.KEY_PENDING_PIN_CLEANUP_HASH, candidatePinHash);
        assertTrue(PasscodeManager.reconcilePendingPinCleanup(
                candidatePinHash, PasscodeManager.MAIN_TYPE_PIN, 4));
        assertFalse(passcodeStore.contains(PasscodeManager.KEY_PENDING_PIN_CLEANUP_HASH));
        assertTrue("Compatible 4-digit PIN account must stay intact after crash recovery",
                PasscodeManager.hasPasscodeForAccount(0));
        assertTrue(PasscodeManager.isAccountHidden(0, true));
        assertFalse("Incompatible account must be cleared by crash recovery",
                PasscodeManager.hasPasscodeForAccount(1));
        assertFalse(PasscodeManager.isAccountHidden(1, true));
        assertFalse("Incompatible panic code must be cleared by crash recovery",
                PasscodeManager.hasPanicCode());
    }

    @Test
    public void mainCommitSuccessWithCleanupFailureReportsPendingAndRecoversIdempotentlyOnRetry() {
        var allowCleanupCommit = new java.util.concurrent.atomic.AtomicBoolean(false);
        var local = new ConfigStores.InMemoryConfigStore(PasscodeConfig.STORE_PASSCODE);
        io.github.chiyomeow.chiyogram.core.config.ConfigStore flakyPasscodeStore =
                (io.github.chiyomeow.chiyogram.core.config.ConfigStore) java.lang.reflect.Proxy.newProxyInstance(
                        io.github.chiyomeow.chiyogram.core.config.ConfigStore.class.getClassLoader(),
                        new Class<?>[]{io.github.chiyomeow.chiyogram.core.config.ConfigStore.class},
                        (proxy, method, args) -> {
                            if ("editCommit".equals(method.getName()) && !allowCleanupCommit.get()) {
                                return false;
                            }
                            return method.invoke(local, args);
                        }
                );
        ConfigStores.setFactoryForTesting(name -> PasscodeConfig.STORE_PASSCODE.equals(name) ? flakyPasscodeStore : mainStore);

        assertTrue(PasscodeManager.setPasscodeForAccount("1234", 0));
        PasscodeManager.setHideAccount(0, true);
        assertTrue(PasscodeManager.setPasscodeForAccount("test-password", 1));
        PasscodeManager.setHideAccount(1, true);

        String[] savedHash = new String[1];
        PasscodeManager.MainPasscodeChangeResult outcome = PasscodeManager.applyMainPasscodeChangeDetailed(
                "4321",
                PasscodeManager.MAIN_TYPE_PIN,
                4,
                true,
                (prepared, type) -> {
                    savedHash[0] = prepared.hashHex;
                    return true;
                }
        );

        assertEquals("Main commit succeeded but cleanup failed -> must report APPLIED_CLEANUP_PENDING",
                PasscodeManager.MainPasscodeChangeResult.APPLIED_CLEANUP_PENDING, outcome);
        assertTrue("Pending marker must remain persisted for retry/recovery",
                PasscodeManager.hasPendingPinCleanup());
        assertTrue("Incompatible credential remains until cleanup succeeds",
                PasscodeManager.hasPasscodeForAccount(1));
        assertTrue(PasscodeManager.isAccountHidden(1, true));

        // Now allow cleanup commit -> retry succeeds cleanly and preserves compatible PIN account 0!
        allowCleanupCommit.set(true);
        assertTrue(PasscodeManager.reconcilePendingPinCleanup(savedHash[0], PasscodeManager.MAIN_TYPE_PIN, 4));
        assertFalse(PasscodeManager.hasPendingPinCleanup());
        assertFalse(PasscodeManager.hasPasscodeForAccount(1));
        assertFalse(PasscodeManager.isAccountHidden(1, true));
        assertTrue(PasscodeManager.hasPasscodeForAccount(0));
        assertTrue(PasscodeManager.isAccountHidden(0, true));

        // Repeated reconciliation is strictly idempotent with zero side effects!
        assertEquals(PasscodeManager.CleanupRetryResult.NOTHING_PENDING,
                PasscodeManager.reconcilePendingPinCleanupDetailed(savedHash[0], PasscodeManager.MAIN_TYPE_PIN, 4));
        assertFalse(PasscodeManager.reconcilePendingPinCleanup(savedHash[0], PasscodeManager.MAIN_TYPE_PIN, 4));
        assertTrue(PasscodeManager.hasPasscodeForAccount(0));
    }

    @Test
    public void memoryFirstDiskFailureStillKeepsCleanupPendingAndExecutesRealRetryCommit() {
        // Simulates Android SharedPreferencesImpl mutating in-memory map BEFORE writeToDisk() fails.
        for (boolean mutateMemoryBeforeFail : new boolean[]{false, true}) {
            var local = new ConfigStores.InMemoryConfigStore(PasscodeConfig.STORE_PASSCODE);
            int[] editCommitAttempts = {0};
            var failRemoveMarkerOnce = new java.util.concurrent.atomic.AtomicBoolean(false);
            io.github.chiyomeow.chiyogram.core.config.ConfigStore store =
                    (io.github.chiyomeow.chiyogram.core.config.ConfigStore) java.lang.reflect.Proxy.newProxyInstance(
                            io.github.chiyomeow.chiyogram.core.config.ConfigStore.class.getClassLoader(),
                            new Class<?>[]{io.github.chiyomeow.chiyogram.core.config.ConfigStore.class},
                            (proxy, method, args) -> {
                                if ("editCommit".equals(method.getName()) && ++editCommitAttempts[0] == 1) {
                                    if (mutateMemoryBeforeFail) {
                                        method.invoke(local, args);
                                    }
                                    return false;
                                }
                                if ("removeCommit".equals(method.getName())
                                        && failRemoveMarkerOnce.compareAndSet(true, false)) {
                                    if (mutateMemoryBeforeFail) {
                                        method.invoke(local, args);
                                    }
                                    return false;
                                }
                                return method.invoke(local, args);
                            }
                    );
            ConfigStores.setFactoryForTesting(name -> PasscodeConfig.STORE_PASSCODE.equals(name) ? store : mainStore);

            assertTrue(PasscodeManager.setPasscodeForAccount("1234", 0));
            assertTrue(PasscodeManager.setPasscodeForAccount("demo-word", 1));
            PasscodeManager.setHideAccount(1, true);

            String[] hash = new String[1];
            var result = PasscodeManager.applyMainPasscodeChangeDetailed(
                    "4321",
                    PasscodeManager.MAIN_TYPE_PIN,
                    4,
                    true,
                    (prepared, type) -> {
                        hash[0] = prepared.hashHex;
                        return true;
                    }
            );
            assertEquals("mutateMemoryBeforeFail=" + mutateMemoryBeforeFail,
                    PasscodeManager.MainPasscodeChangeResult.APPLIED_CLEANUP_PENDING, result);
            assertTrue("Pending state must remain visible for immediate retry even when memory mutated first",
                    PasscodeManager.hasPendingPinCleanup());

            // Also verify Step 2 (removeCommit marker failure) keeps pending state and succeeds on next retry!
            failRemoveMarkerOnce.set(true);
            assertEquals(PasscodeManager.CleanupRetryResult.RETRY_NEEDED,
                    PasscodeManager.reconcilePendingPinCleanupDetailed(hash[0], PasscodeManager.MAIN_TYPE_PIN, 4));
            assertTrue("Failed marker removal must keep pending state retryable",
                    PasscodeManager.hasPendingPinCleanup());
            assertTrue("Retry must have issued a real second editCommit", editCommitAttempts[0] >= 2);

            // Final retry completes cleanly and clears marker!
            assertEquals(PasscodeManager.CleanupRetryResult.COMPLETED,
                    PasscodeManager.reconcilePendingPinCleanupDetailed(hash[0], PasscodeManager.MAIN_TYPE_PIN, 4));
            assertFalse(PasscodeManager.hasPendingPinCleanup());
            assertFalse(PasscodeManager.hasPasscodeForAccount(1));
            assertTrue("Compatible 4-digit PIN account must stay intact", PasscodeManager.hasPasscodeForAccount(0));
            assertEquals(PasscodeManager.CleanupRetryResult.NOTHING_PENDING,
                    PasscodeManager.reconcilePendingPinCleanupDetailed(hash[0], PasscodeManager.MAIN_TYPE_PIN, 4));
        }
    }

    @Test
    public void asyncMainPasscodeChangeStillDispatchesGlobalNotificationsOnceWhenUiFinishesMidCommit() {
        java.util.Queue<Runnable> bg = new java.util.ArrayDeque<>();
        java.util.Queue<Runnable> ui = new java.util.ArrayDeque<>();
        var uiActive = new java.util.concurrent.atomic.AtomicBoolean(true);
        var globalNotifyCount = new java.util.concurrent.atomic.AtomicInteger();
        var uiResultCount = new java.util.concurrent.atomic.AtomicInteger();
        List<PasscodeManager.MainPasscodeChangeResult> deliveredUiResults = new ArrayList<>();

        PasscodeManager.applyMainPasscodeChangeAsync(
                "4321",
                PasscodeManager.MAIN_TYPE_PIN,
                4,
                false,
                (prepared, type) -> true,
                bg::add,
                ui::add,
                uiActive::get,
                new PasscodeManager.MainPasscodeUiCallbacks() {
                    @Override
                    public void onGlobalPasscodeChanged() {
                        globalNotifyCount.incrementAndGet();
                    }

                    @Override
                    public void onUiResult(PasscodeManager.MainPasscodeChangeResult result) {
                        uiResultCount.incrementAndGet();
                        deliveredUiResults.add(result);
                    }
                }
        );

        // Background commit finishes, then user exits PasscodeActivity BEFORE UI callback runs!
        bg.remove().run();
        uiActive.set(false);
        Runnable uiTask = ui.remove();
        uiTask.run();
        // Re-running a duplicate/late UI delivery must be ignored!
        uiTask.run();

        assertEquals("Global notifications (mainUserInfoChanged + didSetPasscode) MUST fire once even after UI exit",
                1, globalNotifyCount.get());
        assertEquals("UI-only animation/navigation callback must NOT fire after fragment destroyed",
                0, uiResultCount.get());

        // Verify NOT_APPLIED fires 0 global notifications and delivers NOT_APPLIED to active UI.
        uiActive.set(true);
        PasscodeManager.applyMainPasscodeChangeAsync(
                "4321",
                PasscodeManager.MAIN_TYPE_PIN,
                4,
                false,
                (prepared, type) -> false,
                bg::add,
                ui::add,
                uiActive::get,
                new PasscodeManager.MainPasscodeUiCallbacks() {
                    @Override
                    public void onGlobalPasscodeChanged() {
                        globalNotifyCount.incrementAndGet();
                    }

                    @Override
                    public void onUiResult(PasscodeManager.MainPasscodeChangeResult result) {
                        uiResultCount.incrementAndGet();
                        deliveredUiResults.add(result);
                    }
                }
        );
        bg.remove().run();
        ui.remove().run();
        assertEquals(1, globalNotifyCount.get());
        assertEquals(1, uiResultCount.get());
        assertEquals(List.of(PasscodeManager.MainPasscodeChangeResult.NOT_APPLIED), deliveredUiResults);
    }

    @Test
    public void pendingPinCleanupRetryPreservesReplacementPinReusedSlotAndSurvivesMarkerRetry() {
        // Test all 3 combinations: (replace=false, reuse=false), (replace=true, reuse=false), (replace=true, reuse=true)
        boolean[][] cases = {
                {false, false},
                {true, false},
                {true, true}
        };
        for (boolean[] scenario : cases) {
            boolean replace = scenario[0];
            boolean reuseSlot = scenario[1];
            ConfigStores.InMemoryConfigStore backing = new ConfigStores.InMemoryConfigStore(PasscodeConfig.STORE_PASSCODE);
            AtomicInteger editCommitAttempts = new AtomicInteger(0);
            ConfigStore flakyStore = (ConfigStore) java.lang.reflect.Proxy.newProxyInstance(
                    ConfigStore.class.getClassLoader(),
                    new Class<?>[]{ConfigStore.class},
                    (proxy, method, args) -> {
                        if ("editCommit".equals(method.getName()) && editCommitAttempts.incrementAndGet() == 1) {
                            // Memory mutated first, then disk write fails.
                            method.invoke(backing, args);
                            return false;
                        }
                        return method.invoke(backing, args);
                    }
            );
            ConfigStores.setFactoryForTesting(name -> flakyStore);
            int slot = 1;
            assertTrue(PasscodeManager.setPasscodeForAccount("sample-old-text", slot));
            assertTrue(PasscodeManager.setPasscodeForAccount("panic-old-text", PasscodeManager.PANIC_ACCOUNT_ID));
            String[] mainHash = new String[1];
            PasscodeManager.MainPasscodeChangeResult result = PasscodeManager.applyMainPasscodeChangeDetailed(
                    "4321", PasscodeManager.MAIN_TYPE_PIN, 4, true,
                    (prepared, type) -> {
                        mainHash[0] = prepared.hashHex;
                        return true;
                    });
            assertEquals(PasscodeManager.MainPasscodeChangeResult.APPLIED_CLEANUP_PENDING, result);
            if (reuseSlot) {
                PasscodeManager.onAccountLogout(slot);
            }
            if (replace) {
                assertTrue(PasscodeManager.setPasscodeForAccount("1234", slot));
                PasscodeManager.setHideAccount(slot, true);
                assertTrue(PasscodeManager.setPasscodeForAccount("9876", PasscodeManager.PANIC_ACCOUNT_ID));
                assertTrue(PasscodeManager.isAccountHidden(slot, true));
            }
            PasscodeManager.CleanupRetryResult retry =
                    PasscodeManager.reconcilePendingPinCleanupDetailed(mainHash[0], PasscodeManager.MAIN_TYPE_PIN, 4);
            assertEquals(PasscodeManager.CleanupRetryResult.COMPLETED, retry);
            assertEquals("replace=" + replace + " reuse=" + reuseSlot,
                    replace, PasscodeManager.hasPasscodeForAccount(slot));
            assertEquals("replace=" + replace + " reuse=" + reuseSlot,
                    replace, PasscodeManager.isAccountHidden(slot, true));
            assertEquals("replace=" + replace + " reuse=" + reuseSlot,
                    replace, PasscodeManager.hasPanicCode());
            if (!replace) {
                assertTrue("Unreplaced memory-first failure must still execute real retry editCommit",
                        editCommitAttempts.get() >= 2);
            }
            assertFalse(PasscodeManager.hasPendingPinCleanup());
        }

        // Step-2 removeCommit failure followed by setting a new compatible PIN before Step-2 retry:
        // retry MUST clear marker while preserving the newly added PIN & hidden flag.
        ConfigStores.InMemoryConfigStore backing2 = new ConfigStores.InMemoryConfigStore(PasscodeConfig.STORE_PASSCODE);
        AtomicInteger removeMarkerAttempts = new AtomicInteger(0);
        ConfigStore flakyMarkerStore = (ConfigStore) java.lang.reflect.Proxy.newProxyInstance(
                ConfigStore.class.getClassLoader(),
                new Class<?>[]{ConfigStore.class},
                (proxy, method, args) -> {
                    if ("removeCommit".equals(method.getName()) && removeMarkerAttempts.incrementAndGet() == 1) {
                        return false;
                    }
                    return method.invoke(backing2, args);
                }
        );
        ConfigStores.setFactoryForTesting(name -> flakyMarkerStore);
        assertTrue(PasscodeManager.setPasscodeForAccount("legacy-word", 1));
        String[] mainHash2 = new String[1];
        PasscodeManager.MainPasscodeChangeResult res2 = PasscodeManager.applyMainPasscodeChangeDetailed(
                "4321", PasscodeManager.MAIN_TYPE_PIN, 4, true,
                (prepared, type) -> {
                    mainHash2[0] = prepared.hashHex;
                    return true;
                });
        assertEquals(PasscodeManager.MainPasscodeChangeResult.APPLIED_CLEANUP_PENDING, res2);
        assertTrue(PasscodeManager.setPasscodeForAccount("2468", 1));
        PasscodeManager.setHideAccount(1, true);

        PasscodeManager.CleanupRetryResult retry2 =
                PasscodeManager.reconcilePendingPinCleanupDetailed(mainHash2[0], PasscodeManager.MAIN_TYPE_PIN, 4);
        assertEquals(PasscodeManager.CleanupRetryResult.COMPLETED, retry2);
        assertTrue("New PIN set after Step-1 committed must survive Step-2 marker retry",
                PasscodeManager.hasPasscodeForAccount(1));
        assertTrue("Hidden flag on new PIN must survive Step-2 marker retry",
                PasscodeManager.isAccountHidden(1, true));
        assertFalse(PasscodeManager.hasPendingPinCleanup());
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
