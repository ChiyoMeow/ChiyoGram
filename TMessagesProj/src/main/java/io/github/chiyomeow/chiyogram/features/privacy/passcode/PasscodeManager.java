package io.github.chiyomeow.chiyogram.features.privacy.passcode;

import android.app.Activity;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.LaunchActivity;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Per-account passcode, hidden-account, panic-code, and hidden-settings-link manager persisted in
 * {@link PasscodeConfig#STORE_PASSCODE} ({@code "nekopasscode"}).
 *
 * <p>Replaces legacy {@code tw.nekomimi.nekogram.helpers.PasscodeHelper} with:
 * <ul>
 *   <li>Explicit {@link AuthContext} separation: account switching and panic logout are allowed
 *       ONLY during {@link AuthContext#APP_UNLOCK}, never during {@link AuthContext#MANAGE_SETTINGS}
 *       or {@link AuthContext#GRAM_WALLET}.</li>
 *   <li>Constant-time SHA-256 verification compatible with legacy {@code Base64.DEFAULT} salts.</li>
 *   <li>Strict fail-closed credential validation and main-passcode gating on hidden accounts.</li>
 *   <li>Read-only, exact case-sensitive hidden settings link matching.</li>
 *   <li>Per-slot cleanup on logout and full wipe when the last account logs out.</li>
 * </ul>
 */
public final class PasscodeManager {

    public static final int PANIC_ACCOUNT_ID = Integer.MAX_VALUE;
    public static final int MAIN_TYPE_PIN = 0;
    public static final int MAIN_TYPE_PASSWORD = 1;
    public static final int CREDENTIAL_TYPE_UNKNOWN = -1;
    public static final int CREDENTIAL_TYPE_PIN = 0;
    public static final int CREDENTIAL_TYPE_PASSWORD = 1;

    private static final String PREFIX_HASH = "passcodeHash";
    private static final String PREFIX_SALT = "passcodeSalt";
    private static final String PREFIX_TYPE = "passcodeType";
    private static final String PREFIX_HIDE = "hide";
    private static final String PREFIX_ALLOW_PANIC = "allowPanic";
    private static final String KEY_SETTINGS_HASH = "settingsHash";
    private static final String KEY_HIDE_SETTINGS = "hideSettings";
    static final String KEY_PENDING_PIN_CLEANUP_HASH = "pendingIncompatiblePinCleanupHash";

    private static final class PendingCleanupRecord {
        final String expectedMainHash;
        final Map<Integer, Long> targetVersions;

        PendingCleanupRecord(@NonNull String expectedMainHash, @NonNull Map<Integer, Long> targetVersions) {
            this.expectedMainHash = expectedMainHash;
            this.targetVersions = new LinkedHashMap<>(targetVersions);
        }
    }

    /**
     * Guards credential slot mutations, per-slot version numbers, and pending PIN-cleanup retry
     * snapshots so an older retry can never delete a replacement PIN or reused account slot.
     */
    private static final Object STORE_LOCK = new Object();
    private static final AtomicLong SLOT_VERSION_SEQ = new AtomicLong(0L);
    private static final Map<ConfigStore, Map<Integer, Long>> SLOT_VERSIONS_BY_STORE = new WeakHashMap<>();

    /**
     * Per-{@link ConfigStore} in-process tracker for unconfirmed PIN-switch cleanup. Guards against
     * Android {@code SharedPreferences.Editor.commit()} mutating the in-memory map before
     * {@code writeToDisk()} returns {@code false}, while binding each target slot (including
     * {@link #PANIC_ACCOUNT_ID}) to its credential version so subsequent replacements, logouts, or
     * clears invalidate stale cleanup targets.
     */
    private static final Map<ConfigStore, PendingCleanupRecord> PENDING_CLEANUP_BY_STORE = new WeakHashMap<>();

    public enum CleanupRetryResult {
        /** No pending cleanup marker exists (or stale marker for an old main lock was discarded). */
        NOTHING_PENDING,
        /** Incompatible credentials were durably cleared and the pending marker was removed. */
        COMPLETED,
        /** Durable persistence failed; pending state remains recorded for retry or next startup. */
        RETRY_NEEDED
    }

    public enum AuthContext {
        /** Lockscreen unlock ({@code PasscodeView}): allows account switch and panic code. */
        APP_UNLOCK,
        /** Opening Passcode management settings: Telegram main passcode ONLY. */
        MANAGE_SETTINGS,
        /** Gram Wallet confirmation: Telegram main passcode ONLY. */
        GRAM_WALLET
    }

    public enum VerificationOutcome {
        /** Lockscreen matched an active account's passcode and switched to that account. */
        UNLOCKED_ACCOUNT,
        /** Lockscreen matched the panic code and triggered logout on allowed accounts. */
        PANIC_TRIGGERED,
        /** Not handled by ChiyoGram passcode layer; caller must evaluate Telegram main passcode. */
        FALLBACK_TO_MAIN
    }

    public interface AccountRuntime {
        int getMaxAccountCount();

        boolean isAccountActivated(int account);

        void performLogout(int account);

        boolean switchToAccount(int account);
    }

    private PasscodeManager() {
    }

    @NonNull
    private static ConfigStore store() {
        return ConfigStores.get(PasscodeConfig.STORE_PASSCODE);
    }

    /**
     * Evaluates {@code passcode} strictly according to {@code context}.
     *
     * <p>For {@link AuthContext#MANAGE_SETTINGS} and {@link AuthContext#GRAM_WALLET}, always
     * returns {@link VerificationOutcome#FALLBACK_TO_MAIN} with zero account-switching or panic
     * side effects.
     */
    @NonNull
    public static VerificationOutcome verify(
            @NonNull AuthContext context,
            @Nullable String passcode,
            @NonNull AccountRuntime runtime
    ) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(runtime, "runtime");
        if (context != AuthContext.APP_UNLOCK) {
            return VerificationOutcome.FALLBACK_TO_MAIN;
        }
        if (passcode == null || passcode.isEmpty()) {
            return VerificationOutcome.FALLBACK_TO_MAIN;
        }

        ConfigStore s = store();
        int maxAccounts = Math.max(0, runtime.getMaxAccountCount());

        if (hasPasscodeForAccount(PANIC_ACCOUNT_ID)) {
            String panicHash = s.getString(PREFIX_HASH + PANIC_ACCOUNT_ID, "");
            String panicSalt = s.getString(PREFIX_SALT + PANIC_ACCOUNT_ID, "");
            if (PasscodeHasher.verify(passcode, panicHash, panicSalt)) {
                for (int a = 0; a < maxAccounts; a++) {
                    if (runtime.isAccountActivated(a) && isAccountAllowPanic(a)) {
                        runtime.performLogout(a);
                    }
                }
                return VerificationOutcome.PANIC_TRIGGERED;
            }
        }

        for (int a = 0; a < maxAccounts; a++) {
            if (runtime.isAccountActivated(a) && hasPasscodeForAccount(a)) {
                String accountHash = s.getString(PREFIX_HASH + a, "");
                String accountSalt = s.getString(PREFIX_SALT + a, "");
                if (PasscodeHasher.verify(passcode, accountHash, accountSalt)) {
                    if (runtime.switchToAccount(a)) {
                        return VerificationOutcome.UNLOCKED_ACCOUNT;
                    }
                }
            }
        }
        return VerificationOutcome.FALLBACK_TO_MAIN;
    }

    /**
     * Production lockscreen entry point for {@code PasscodeView} ({@link AuthContext#APP_UNLOCK}).
     * Returns {@code true} only if an account passcode matched and switched the active account.
     */
    public static boolean checkLockscreenPasscode(@Nullable Activity activity, @Nullable String passcode) {
        AccountRuntime runtime = new AccountRuntime() {
            @Override
            public int getMaxAccountCount() {
                return UserConfig.MAX_ACCOUNT_COUNT;
            }

            @Override
            public boolean isAccountActivated(int account) {
                return UserConfig.getInstance(account).isClientActivated();
            }

            @Override
            public void performLogout(int account) {
                MessagesController.getInstance(account).performLogout(1);
            }

            @Override
            public boolean switchToAccount(int account) {
                if (activity instanceof LaunchActivity launchActivity) {
                    launchActivity.switchToAccount(account, true);
                    return true;
                }
                return false;
            }
        };
        return verify(AuthContext.APP_UNLOCK, passcode, runtime) == VerificationOutcome.UNLOCKED_ACCOUNT;
    }

    public static boolean isFourDigitPin(@Nullable String passcode) {
        if (passcode == null || passcode.length() != 4) {
            return false;
        }
        for (int i = 0; i < 4; i++) {
            char c = passcode.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    public static int getCredentialType(int account) {
        if (!hasPasscodeForAccount(account)) {
            return CREDENTIAL_TYPE_UNKNOWN;
        }
        int stored = store().getInt(PREFIX_TYPE + account, CREDENTIAL_TYPE_UNKNOWN);
        if (stored == CREDENTIAL_TYPE_PIN || stored == CREDENTIAL_TYPE_PASSWORD) {
            return stored;
        }
        return CREDENTIAL_TYPE_UNKNOWN;
    }

    public static boolean isCredentialIncompatibleWithMainPasscodeType(int account, int targetMainPasscodeType) {
        if (!hasPasscodeForAccount(account)) {
            return false;
        }
        if (targetMainPasscodeType != MAIN_TYPE_PIN) {
            return false;
        }
        return getCredentialType(account) != CREDENTIAL_TYPE_PIN;
    }

    public static boolean hasCredentialsIncompatibleWithMainPasscodeType(
            int targetMainPasscodeType,
            int maxAccountCount
    ) {
        if (targetMainPasscodeType != MAIN_TYPE_PIN) {
            return false;
        }
        if (isCredentialIncompatibleWithMainPasscodeType(PANIC_ACCOUNT_ID, targetMainPasscodeType)) {
            return true;
        }
        int limit = Math.max(0, maxAccountCount);
        for (int a = 0; a < limit; a++) {
            if (isCredentialIncompatibleWithMainPasscodeType(a, targetMainPasscodeType)) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasHiddenAccountsIncompatibleWithPin(int maxAccountCount) {
        int limit = Math.max(0, maxAccountCount);
        ConfigStore s = store();
        for (int a = 0; a < limit; a++) {
            if (isCredentialIncompatibleWithMainPasscodeType(a, MAIN_TYPE_PIN)
                    && s.getBoolean(PREFIX_HIDE + a, false)) {
                return true;
            }
        }
        return false;
    }

    @FunctionalInterface
    public interface MainPasscodePreparer {
        @Nullable
        PasscodeHasher.PreparedMainPasscode prepare(@NonNull String passcode) throws Exception;
    }

    @FunctionalInterface
    public interface MainPasscodeCommitter {
        boolean commit(@NonNull PasscodeHasher.PreparedMainPasscode prepared, int targetMainPasscodeType);
    }

    /**
     * Explicit outcome of a main-passcode switch across {@code userconfing} and
     * {@code nekopasscode}.
     */
    public enum MainPasscodeChangeResult {
        /** Preparation, write-ahead marker, or main-lock commit failed; nothing changed. */
        NOT_APPLIED,
        /**
         * New main passcode was durably committed, but clearing incompatible account/panic
         * credentials failed. The recovery marker remains persisted for immediate retry or
         * automatic startup reconciliation.
         */
        APPLIED_CLEANUP_PENDING,
        /** New main passcode was durably committed and all required cleanup completed. */
        APPLIED
    }

    public interface MainPasscodeUiCallbacks {
        /**
         * Invoked on the UI thread EXACTLY ONCE whenever the new main passcode committed
         * ({@link MainPasscodeChangeResult#APPLIED} or
         * {@link MainPasscodeChangeResult#APPLIED_CLEANUP_PENDING}), even if the originating UI
         * fragment already finished, so global observers ({@code mainUserInfoChanged},
         * {@code didSetPasscode}, window {@code FLAG_SECURE}) always refresh.
         */
        void onGlobalPasscodeChanged();

        /**
         * Invoked on the UI thread ONLY if the originating UI fragment is still active.
         */
        void onUiResult(@NonNull MainPasscodeChangeResult result);
    }

    /**
     * Production main-passcode committer used by {@code PasscodeActivity}. Synchronously commits
     * only the four main-passcode fields in {@code userconfing} BEFORE updating {@link SharedConfig}
     * in-memory fields, returning {@code false} cleanly if storage is unavailable or commit fails.
     */
    public static boolean commitProductionMainPasscode(
            @NonNull PasscodeHasher.PreparedMainPasscode prepared,
            int targetMainPasscodeType
    ) {
        if (prepared == null) {
            return false;
        }
        return SharedConfig.commitMainPasscodeSync(
                prepared.salt,
                prepared.hashHex,
                targetMainPasscodeType,
                true
        );
    }

    /**
     * Convenience wrapper returning {@code true} only when both main-lock persistence and any
     * requested incompatible-credential cleanup fully succeeded ({@link MainPasscodeChangeResult#APPLIED}).
     * Callers needing to distinguish partial cleanup should call {@link #applyMainPasscodeChangeDetailed}.
     */
    public static boolean applyMainPasscodeChange(
            @Nullable String passcode,
            int targetMainPasscodeType,
            int maxAccountCount,
            boolean clearIncompatibleOnCommit,
            @NonNull MainPasscodeCommitter committer
    ) {
        return applyMainPasscodeChangeDetailed(
                passcode,
                targetMainPasscodeType,
                maxAccountCount,
                clearIncompatibleOnCommit,
                PasscodeHasher::prepareMainPasscode,
                committer
        ) == MainPasscodeChangeResult.APPLIED;
    }

    public static boolean applyMainPasscodeChange(
            @Nullable String passcode,
            int targetMainPasscodeType,
            int maxAccountCount,
            boolean clearIncompatibleOnCommit,
            @NonNull MainPasscodePreparer preparer,
            @NonNull MainPasscodeCommitter committer
    ) {
        return applyMainPasscodeChangeDetailed(
                passcode,
                targetMainPasscodeType,
                maxAccountCount,
                clearIncompatibleOnCommit,
                preparer,
                committer
        ) == MainPasscodeChangeResult.APPLIED;
    }

    /**
     * Prepares and validates the new main passcode salt/hash BEFORE committing the new main lock
     * and BEFORE removing incompatible account/panic credentials, returning an explicit 3-state
     * {@link MainPasscodeChangeResult}.
     */
    @NonNull
    public static MainPasscodeChangeResult applyMainPasscodeChangeDetailed(
            @Nullable String passcode,
            int targetMainPasscodeType,
            int maxAccountCount,
            boolean clearIncompatibleOnCommit,
            @NonNull MainPasscodeCommitter committer
    ) {
        return applyMainPasscodeChangeDetailed(
                passcode,
                targetMainPasscodeType,
                maxAccountCount,
                clearIncompatibleOnCommit,
                PasscodeHasher::prepareMainPasscode,
                committer
        );
    }

    @NonNull
    public static MainPasscodeChangeResult applyMainPasscodeChangeDetailed(
            @Nullable String passcode,
            int targetMainPasscodeType,
            int maxAccountCount,
            boolean clearIncompatibleOnCommit,
            @NonNull MainPasscodePreparer preparer,
            @NonNull MainPasscodeCommitter committer
    ) {
        if (passcode == null || passcode.isEmpty() || preparer == null || committer == null) {
            return MainPasscodeChangeResult.NOT_APPLIED;
        }
        PasscodeHasher.PreparedMainPasscode prepared;
        try {
            prepared = preparer.prepare(passcode);
        } catch (Exception e) {
            FileLog.e(e);
            return MainPasscodeChangeResult.NOT_APPLIED;
        }
        if (prepared == null
                || prepared.salt.length != PasscodeHasher.SALT_BYTES
                || PasscodeHasher.decodeHex32(prepared.hashHex) == null) {
            return MainPasscodeChangeResult.NOT_APPLIED;
        }

        boolean needsIncompatibleCleanup = clearIncompatibleOnCommit
                && targetMainPasscodeType == MAIN_TYPE_PIN
                && hasCredentialsIncompatibleWithMainPasscodeType(targetMainPasscodeType, maxAccountCount);

        ConfigStore s = store();
        PendingCleanupRecord pendingRecord = null;
        if (needsIncompatibleCleanup) {
            synchronized (STORE_LOCK) {
                pendingRecord = captureIncompatibleTargetsLocked(s, prepared.hashHex, targetMainPasscodeType, maxAccountCount);
                boolean markerCommitted;
                try {
                    markerCommitted = s.putStringCommit(KEY_PENDING_PIN_CLEANUP_HASH, prepared.hashHex);
                } catch (Exception e) {
                    FileLog.e(e);
                    markerCommitted = false;
                }
                if (!markerCommitted) {
                    return MainPasscodeChangeResult.NOT_APPLIED;
                }
                PENDING_CLEANUP_BY_STORE.put(s, pendingRecord);
            }
        }

        boolean committed;
        try {
            committed = committer.commit(prepared, targetMainPasscodeType);
        } catch (Exception e) {
            FileLog.e(e);
            committed = false;
        }
        if (!committed) {
            if (needsIncompatibleCleanup) {
                synchronized (STORE_LOCK) {
                    try {
                        s.removeCommit(KEY_PENDING_PIN_CLEANUP_HASH);
                    } catch (Exception ignore) {
                    }
                    PENDING_CLEANUP_BY_STORE.remove(s);
                }
            }
            return MainPasscodeChangeResult.NOT_APPLIED;
        }
        if (needsIncompatibleCleanup) {
            boolean cleaned;
            synchronized (STORE_LOCK) {
                cleaned = removeIncompatibleCredentialsThenClearMarkerCommitLocked(
                        s, targetMainPasscodeType, maxAccountCount, PENDING_CLEANUP_BY_STORE.get(s));
            }
            if (!cleaned) {
                return MainPasscodeChangeResult.APPLIED_CLEANUP_PENDING;
            }
        }
        return MainPasscodeChangeResult.APPLIED;
    }

    /**
     * Runs {@link #applyMainPasscodeChangeDetailed} on {@code backgroundExecutor} and delivers
     * decoupled global notifications and active-UI callbacks on {@code uiExecutor} at most once.
     */
    public static void applyMainPasscodeChangeAsync(
            @Nullable String passcode,
            int targetMainPasscodeType,
            int maxAccountCount,
            boolean clearIncompatibleOnCommit,
            @NonNull MainPasscodeCommitter committer,
            @NonNull Executor backgroundExecutor,
            @NonNull Executor uiExecutor,
            @NonNull BooleanSupplier uiStillActive,
            @NonNull MainPasscodeUiCallbacks callbacks
    ) {
        Objects.requireNonNull(committer, "committer");
        Objects.requireNonNull(backgroundExecutor, "backgroundExecutor");
        Objects.requireNonNull(uiExecutor, "uiExecutor");
        Objects.requireNonNull(uiStillActive, "uiStillActive");
        Objects.requireNonNull(callbacks, "callbacks");
        AtomicBoolean delivered = new AtomicBoolean(false);
        backgroundExecutor.execute(() -> {
            MainPasscodeChangeResult result = applyMainPasscodeChangeDetailed(
                    passcode,
                    targetMainPasscodeType,
                    maxAccountCount,
                    clearIncompatibleOnCommit,
                    committer
            );
            uiExecutor.execute(() -> {
                if (!delivered.compareAndSet(false, true)) {
                    return;
                }
                if (result != MainPasscodeChangeResult.NOT_APPLIED) {
                    callbacks.onGlobalPasscodeChanged();
                }
                if (uiStillActive.getAsBoolean()) {
                    callbacks.onUiResult(result);
                }
            });
        });
    }

    public static boolean hasPendingPinCleanup() {
        ConfigStore s = store();
        synchronized (STORE_LOCK) {
            return PENDING_CLEANUP_BY_STORE.containsKey(s) || s.contains(KEY_PENDING_PIN_CLEANUP_HASH);
        }
    }

    public static boolean retryPendingPinCleanupSync(int maxAccountCount) {
        return retryPendingPinCleanupDetailed(maxAccountCount) == CleanupRetryResult.COMPLETED;
    }

    @NonNull
    public static CleanupRetryResult retryPendingPinCleanupDetailed(int maxAccountCount) {
        return reconcilePendingPinCleanupDetailed(
                SharedConfig.passcodeHash, SharedConfig.passcodeType, maxAccountCount);
    }

    /**
     * Completes or discards an interrupted two-store PIN switch on startup or explicit retry.
     *
     * @return {@code true} only when a matching pending cleanup completed durably ({@link CleanupRetryResult#COMPLETED})
     */
    public static boolean reconcilePendingPinCleanup(
            @Nullable String currentMainPasscodeHash,
            int currentMainPasscodeType,
            int maxAccountCount
    ) {
        return reconcilePendingPinCleanupDetailed(
                currentMainPasscodeHash, currentMainPasscodeType, maxAccountCount) == CleanupRetryResult.COMPLETED;
    }

    @NonNull
    public static CleanupRetryResult reconcilePendingPinCleanupDetailed(
            @Nullable String currentMainPasscodeHash,
            int currentMainPasscodeType,
            int maxAccountCount
    ) {
        ConfigStore s = store();
        synchronized (STORE_LOCK) {
            PendingCleanupRecord inMemory = PENDING_CLEANUP_BY_STORE.get(s);
            boolean inStore = s.contains(KEY_PENDING_PIN_CLEANUP_HASH);
            if (inMemory == null && !inStore) {
                return CleanupRetryResult.NOTHING_PENDING;
            }
            String pendingHash = inMemory != null
                    ? inMemory.expectedMainHash
                    : s.getString(KEY_PENDING_PIN_CLEANUP_HASH, "");
            if (pendingHash == null || pendingHash.isEmpty()) {
                if (safeRemoveMarkerCommit(s)) {
                    PENDING_CLEANUP_BY_STORE.remove(s);
                    return CleanupRetryResult.NOTHING_PENDING;
                }
                return CleanupRetryResult.RETRY_NEEDED;
            }
            if (currentMainPasscodeType == MAIN_TYPE_PIN
                    && currentMainPasscodeHash != null
                    && pendingHash.equals(currentMainPasscodeHash)) {
                boolean done = removeIncompatibleCredentialsThenClearMarkerCommitLocked(
                        s, MAIN_TYPE_PIN, maxAccountCount, inMemory);
                return done ? CleanupRetryResult.COMPLETED : CleanupRetryResult.RETRY_NEEDED;
            }
            // Main PIN switch never committed (or main passcode subsequently changed):
            // drop stale marker while preserving all current credentials.
            if (safeRemoveMarkerCommit(s)) {
                PENDING_CLEANUP_BY_STORE.remove(s);
                return CleanupRetryResult.NOTHING_PENDING;
            }
            return CleanupRetryResult.RETRY_NEEDED;
        }
    }

    private static long getSlotVersionLocked(@NonNull ConfigStore s, int slot) {
        Map<Integer, Long> versions = SLOT_VERSIONS_BY_STORE.get(s);
        if (versions == null) {
            return 0L;
        }
        Long v = versions.get(slot);
        return v != null ? v : 0L;
    }

    private static void bumpSlotVersionAndInvalidatePendingLocked(@NonNull ConfigStore s, int slot) {
        Map<Integer, Long> versions = SLOT_VERSIONS_BY_STORE.computeIfAbsent(s, k -> new HashMap<>());
        versions.put(slot, SLOT_VERSION_SEQ.incrementAndGet());
        PendingCleanupRecord pending = PENDING_CLEANUP_BY_STORE.get(s);
        if (pending != null) {
            pending.targetVersions.remove(slot);
        }
    }

    private static void invalidateAllPendingTargetsLocked(@NonNull ConfigStore s) {
        Map<Integer, Long> versions = SLOT_VERSIONS_BY_STORE.get(s);
        if (versions != null) {
            for (Integer slot : new LinkedHashSet<>(versions.keySet())) {
                versions.put(slot, SLOT_VERSION_SEQ.incrementAndGet());
            }
        }
        PendingCleanupRecord pending = PENDING_CLEANUP_BY_STORE.get(s);
        if (pending != null) {
            pending.targetVersions.clear();
        }
        PENDING_CLEANUP_BY_STORE.remove(s);
    }

    @NonNull
    private static PendingCleanupRecord captureIncompatibleTargetsLocked(
            @NonNull ConfigStore s,
            @NonNull String expectedMainHash,
            int targetMainPasscodeType,
            int maxAccountCount
    ) {
        Map<Integer, Long> targets = new LinkedHashMap<>();
        if (isCredentialIncompatibleWithMainPasscodeType(PANIC_ACCOUNT_ID, targetMainPasscodeType)) {
            targets.put(PANIC_ACCOUNT_ID, getSlotVersionLocked(s, PANIC_ACCOUNT_ID));
        }
        int limit = Math.max(0, maxAccountCount);
        for (int a = 0; a < limit; a++) {
            if (isCredentialIncompatibleWithMainPasscodeType(a, targetMainPasscodeType)) {
                targets.put(a, getSlotVersionLocked(s, a));
            }
        }
        return new PendingCleanupRecord(expectedMainHash, targets);
    }

    private static boolean safeRemoveMarkerCommit(@NonNull ConfigStore s) {
        try {
            return s.removeCommit(KEY_PENDING_PIN_CLEANUP_HASH);
        } catch (Exception e) {
            FileLog.e(e);
            return false;
        }
    }

    /**
     * Two-step idempotent durable cleanup with per-slot version verification:
     * <ol>
     *   <li>Re-evaluates every recorded target slot against its captured version and current store
     *       state. Any slot that was logged out, cleared, or replaced with a compatible PIN is
     *       skipped so new credentials and hidden flags are never erased. Unreplaced slots from a
     *       memory-first failed commit still execute a real {@link ConfigStore#editCommit}.</li>
     *   <li>ONLY after Step 1 returns {@code true} (or no slots require removal), clears recorded
     *       targets and durably removes {@link #KEY_PENDING_PIN_CLEANUP_HASH} via
     *       {@link ConfigStore#removeCommit}.</li>
     * </ol>
     */
    private static boolean removeIncompatibleCredentialsThenClearMarkerCommitLocked(
            @NonNull ConfigStore s,
            int targetMainPasscodeType,
            int maxAccountCount,
            @Nullable PendingCleanupRecord recordedTargets
    ) {
        if (targetMainPasscodeType != MAIN_TYPE_PIN) {
            if (safeRemoveMarkerCommit(s)) {
                PENDING_CLEANUP_BY_STORE.remove(s);
                return true;
            }
            return false;
        }
        Set<Integer> slotsToRemove = new LinkedHashSet<>();
        if (recordedTargets != null) {
            for (Map.Entry<Integer, Long> entry : recordedTargets.targetVersions.entrySet()) {
                int slot = entry.getKey();
                long capturedVersion = entry.getValue();
                if (getSlotVersionLocked(s, slot) != capturedVersion) {
                    continue;
                }
                if (hasPasscodeForAccount(slot)
                        && !isCredentialIncompatibleWithMainPasscodeType(slot, targetMainPasscodeType)) {
                    continue;
                }
                slotsToRemove.add(slot);
            }
        }
        if (isCredentialIncompatibleWithMainPasscodeType(PANIC_ACCOUNT_ID, targetMainPasscodeType)) {
            slotsToRemove.add(PANIC_ACCOUNT_ID);
        }
        int limit = Math.max(0, maxAccountCount);
        for (int a = 0; a < limit; a++) {
            if (isCredentialIncompatibleWithMainPasscodeType(a, targetMainPasscodeType)) {
                slotsToRemove.add(a);
            }
        }
        if (!slotsToRemove.isEmpty()) {
            boolean credentialsCommitted;
            try {
                credentialsCommitted = s.editCommit(batch -> {
                    for (int slot : slotsToRemove) {
                        batch.remove(PREFIX_HASH + slot);
                        batch.remove(PREFIX_SALT + slot);
                        batch.remove(PREFIX_TYPE + slot);
                        batch.remove(PREFIX_HIDE + slot);
                    }
                });
            } catch (Exception e) {
                FileLog.e(e);
                credentialsCommitted = false;
            }
            if (!credentialsCommitted) {
                return false;
            }
            // Step 1 succeeded durably: advance versions and clear pending slot targets so a
            // subsequent Step-2 marker-removal retry can never erase a newly added PIN.
            for (int slot : slotsToRemove) {
                bumpSlotVersionAndInvalidatePendingLocked(s, slot);
            }
        }
        if (!safeRemoveMarkerCommit(s)) {
            return false;
        }
        PENDING_CLEANUP_BY_STORE.remove(s);
        return true;
    }

    /**
     * Removes only account/panic credentials that cannot be entered on {@code targetMainPasscodeType},
     * leaving compatible PIN-typed credentials intact.
     *
     * @return number of removed credentials (accounts + panic code).
     */
    public static int removeCredentialsIncompatibleWithMainPasscodeType(
            int targetMainPasscodeType,
            int maxAccountCount
    ) {
        if (targetMainPasscodeType != MAIN_TYPE_PIN) {
            return 0;
        }
        int removed = 0;
        if (isCredentialIncompatibleWithMainPasscodeType(PANIC_ACCOUNT_ID, targetMainPasscodeType)) {
            removePasscodeForAccount(PANIC_ACCOUNT_ID);
            removed++;
        }
        int limit = Math.max(0, maxAccountCount);
        for (int a = 0; a < limit; a++) {
            if (isCredentialIncompatibleWithMainPasscodeType(a, targetMainPasscodeType)) {
                removePasscodeForAccount(a);
                removed++;
            }
        }
        return removed;
    }

    public static boolean setPasscodeForAccount(@Nullable String passcode, int account) {
        if (passcode == null || passcode.isEmpty()) {
            return false;
        }
        try {
            PasscodeHasher.HashedCredential credential = PasscodeHasher.create(passcode);
            int credentialType = isFourDigitPin(passcode) ? CREDENTIAL_TYPE_PIN : CREDENTIAL_TYPE_PASSWORD;
            ConfigStore s = store();
            synchronized (STORE_LOCK) {
                s.edit(batch -> {
                    batch.putString(PREFIX_HASH + account, credential.hashHex);
                    batch.putString(PREFIX_SALT + account, credential.saltBase64);
                    batch.putInt(PREFIX_TYPE + account, credentialType);
                });
                bumpSlotVersionAndInvalidatePendingLocked(s, account);
            }
            return true;
        } catch (Exception e) {
            FileLog.e(e);
            return false;
        }
    }

    public static void removePasscodeForAccount(int account) {
        ConfigStore s = store();
        synchronized (STORE_LOCK) {
            s.edit(batch -> {
                batch.remove(PREFIX_HASH + account);
                batch.remove(PREFIX_SALT + account);
                batch.remove(PREFIX_TYPE + account);
                batch.remove(PREFIX_HIDE + account);
            });
            bumpSlotVersionAndInvalidatePendingLocked(s, account);
        }
    }

    /**
     * Cleans all per-slot passcode state (hash, salt, type, hide, allowPanic) when an account logs out
     * or is forcibly revoked so a future login on the same slot never inherits old credentials.
     */
    public static void onAccountLogout(int account) {
        ConfigStore s = store();
        synchronized (STORE_LOCK) {
            s.edit(batch -> {
                batch.remove(PREFIX_HASH + account);
                batch.remove(PREFIX_SALT + account);
                batch.remove(PREFIX_TYPE + account);
                batch.remove(PREFIX_HIDE + account);
                batch.remove(PREFIX_ALLOW_PANIC + account);
            });
            bumpSlotVersionAndInvalidatePendingLocked(s, account);
        }
    }

    /**
     * Clears all stored passcodes, panic code, and hidden-settings state when the last activated
     * account logs out (mirroring {@code SharedConfig.clearConfig()}).
     */
    public static void onAllAccountsLoggedOut() {
        clearAll();
    }

    public static boolean hasPasscodeForAccount(int account) {
        ConfigStore s = store();
        String hash = s.getString(PREFIX_HASH + account, "");
        String salt = s.getString(PREFIX_SALT + account, "");
        return PasscodeHasher.isValidStoredCredential(hash, salt);
    }

    public static boolean hasPanicCode() {
        return hasPasscodeForAccount(PANIC_ACCOUNT_ID);
    }

    public static boolean isAccountAllowPanic(int account) {
        return store().getBoolean(PREFIX_ALLOW_PANIC + account, true);
    }

    public static void setAccountAllowPanic(int account, boolean panic) {
        store().putBoolean(PREFIX_ALLOW_PANIC + account, panic);
    }

    public static boolean isMainPasscodeSet() {
        return SharedConfig.passcodeHash != null && !SharedConfig.passcodeHash.isEmpty();
    }

    /**
     * Returns {@code true} only when Telegram's main passcode is active, the account has a valid
     * stored passcode credential, and the hide flag is enabled. Turning off Telegram's main
     * passcode automatically reveals accounts so they can never become unreachable.
     */
    public static boolean isAccountHidden(int account) {
        return isAccountHidden(account, isMainPasscodeSet());
    }

    public static boolean isAccountHidden(int account, boolean mainPasscodeEnabled) {
        return mainPasscodeEnabled
                && hasPasscodeForAccount(account)
                && store().getBoolean(PREFIX_HIDE + account, false);
    }

    public static void setHideAccount(int account, boolean hide) {
        store().putBoolean(PREFIX_HIDE + account, hide);
    }

    /**
     * Read-only lookup of the persisted hidden-settings link token. Never mutates storage.
     */
    @NonNull
    public static String findExistingSettingsKey() {
        String existing = store().getString(KEY_SETTINGS_HASH, "");
        return existing != null ? existing : "";
    }

    /**
     * Case-sensitive, read-only match for {@code https://t.me/nasettings/<settingsKey>}.
     * Never writes {@code settingsHash} on normal deep-link lookups.
     */
    public static boolean matchesSettingsKey(@Nullable String candidateSegment) {
        if (candidateSegment == null || candidateSegment.isEmpty()) {
            return false;
        }
        String existing = findExistingSettingsKey();
        return !existing.isEmpty() && existing.equals(candidateSegment);
    }

    /**
     * Returns the existing hidden-settings link token, or generates and persists a new 8-byte
     * URL-safe Base64 token if absent. Should be called only from Passcode settings UI or when
     * hiding Passcode settings.
     */
    @NonNull
    public static String getOrCreateSettingsKey() {
        String existing = findExistingSettingsKey();
        if (!existing.isEmpty()) {
            return existing;
        }
        String generated = PasscodeHasher.generateSettingsKey();
        store().putString(KEY_SETTINGS_HASH, generated);
        return generated;
    }

    public static boolean isSettingsHidden() {
        return store().getBoolean(KEY_HIDE_SETTINGS, false);
    }

    public static void setHideSettings(boolean hide) {
        if (hide) {
            // Ensure a valid recovery link token exists before hiding the settings entry.
            getOrCreateSettingsKey();
        }
        store().putBoolean(KEY_HIDE_SETTINGS, hide);
    }

    public static boolean isEnabled() {
        return isEnabled(UserConfig.MAX_ACCOUNT_COUNT);
    }

    /**
     * Returns {@code true} only when a valid panic code or at least one valid account passcode
     * exists (ignoring non-credential metadata such as {@code settingsHash} or {@code hideSettings}).
     */
    public static boolean isEnabled(int maxAccountCount) {
        if (hasPanicCode()) {
            return true;
        }
        for (int a = 0; a < maxAccountCount; a++) {
            if (hasPasscodeForAccount(a)) {
                return true;
            }
        }
        return false;
    }

    public static void clearAll() {
        ConfigStore s = store();
        synchronized (STORE_LOCK) {
            java.util.ArrayList<String> keys = new java.util.ArrayList<>(s.getAll().keySet());
            if (!keys.isEmpty()) {
                s.edit(batch -> batch.removeAll(keys));
            }
            invalidateAllPendingTargetsLocked(s);
        }
    }
}
