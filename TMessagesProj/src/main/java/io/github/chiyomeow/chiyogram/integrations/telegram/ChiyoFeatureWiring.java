package io.github.chiyomeow.chiyogram.integrations.telegram;

import java.util.concurrent.atomic.AtomicBoolean;

import io.github.chiyomeow.chiyogram.core.ChiyoUiBridge;
import io.github.chiyomeow.chiyogram.features.appearance.icons.IconConfig;
import io.github.chiyomeow.chiyogram.features.history.HistoryExclusionPolicy;
import io.github.chiyomeow.chiyogram.features.history.MessageHistoryController;
import io.github.chiyomeow.chiyogram.features.messages.ChatInteractionConfig;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedConfig;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedPreferences;
import io.github.chiyomeow.chiyogram.features.privacy.readreceipts.ReadReceiptRepository;

/**
 * Central startup wiring in the {@code integrations} layer that connects independent feature
 * contracts without introducing forbidden cross-feature or {@code ui -> features} dependencies.
 */
public final class ChiyoFeatureWiring {

    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);

    private ChiyoFeatureWiring() {
    }

    public static void initialize() {
        if (!INITIALIZED.compareAndSet(false, true)) {
            return;
        }

        HistoryExclusionPolicy.Holder.set(new HistoryExclusionPolicy() {
            @Override
            public boolean isSaveDeletedEnabled() {
                return SaveDeletedConfig.ENABLE_SAVE_DELETED_MESSAGES.get();
            }

            @Override
            public boolean isExcludedForDialog(int accountId, long userId, long dialogId) {
                return SaveDeletedPreferences.isExcludedForDialog(accountId, userId, dialogId);
            }

            @Override
            public boolean isExcludedForUser(long userId, long targetUserId) {
                return SaveDeletedPreferences.isExcludedForUser(userId, targetUserId);
            }

            @Override
            public boolean shouldSaveDeletedMessage(int accountId, long dialogId, long fromUserId) {
                return SaveDeletedPreferences.shouldSaveDeletedMessage(accountId, dialogId, fromUserId);
            }

            @Override
            public void preloadAsync() {
                SaveDeletedPreferences.preloadAsync();
            }
        });

        MessageHistoryController.setAccountCleanedListener(userId -> {
            ReadReceiptRepository repo = ReadReceiptRepository.getDefaultOrNull();
            if (repo != null) {
                repo.invalidateAccount(userId);
            }
        });

        ChiyoUiBridge.setVibrationDisabledSupplier(ChatInteractionConfig.DISABLE_VIBRATION::get);
        ChiyoUiBridge.setSolarIconsEnabledSupplier(
                () -> IconConfig.getIconReplacements() == IconConfig.ICON_PACK_SOLAR
        );
    }
}
