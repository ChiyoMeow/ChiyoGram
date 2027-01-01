package io.github.chiyomeow.chiyogram.features.history;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Decoupled policy contract allowing {@code features/history} to evaluate save/exclusion rules
 * owned by {@code features/privacy} without introducing a direct cross-feature dependency.
 */
public interface HistoryExclusionPolicy {

    boolean isSaveDeletedEnabled();

    boolean isExcludedForDialog(int accountId, long userId, long dialogId);

    boolean isExcludedForUser(long userId, long targetUserId);

    boolean shouldSaveDeletedMessage(int accountId, long dialogId, long fromUserId);

    void preloadAsync();

    final class Holder {
        private static final HistoryExclusionPolicy DEFAULT_POLICY = new HistoryExclusionPolicy() {
            @Override
            public boolean isSaveDeletedEnabled() {
                return false;
            }

            @Override
            public boolean isExcludedForDialog(int accountId, long userId, long dialogId) {
                return true;
            }

            @Override
            public boolean isExcludedForUser(long userId, long targetUserId) {
                return true;
            }

            @Override
            public boolean shouldSaveDeletedMessage(int accountId, long dialogId, long fromUserId) {
                return false;
            }

            @Override
            public void preloadAsync() {
            }
        };

        private static volatile HistoryExclusionPolicy activePolicy = DEFAULT_POLICY;

        private Holder() {
        }

        public static void set(@Nullable HistoryExclusionPolicy policy) {
            activePolicy = policy != null ? policy : DEFAULT_POLICY;
        }

        @NonNull
        public static HistoryExclusionPolicy get() {
            return activePolicy;
        }
    }
}
