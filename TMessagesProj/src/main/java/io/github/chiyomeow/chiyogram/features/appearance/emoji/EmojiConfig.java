package io.github.chiyomeow.chiyogram.features.appearance.emoji;

import androidx.annotation.Nullable;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Emoji font preferences spanning TWO legacy physical stores:
 * <ul>
 *     <li>{@code nkmrcfg / EmojiUseDefault}: global system-emoji preference ({@link BackupPolicy#NORMAL}).</li>
 *     <li>{@code nekoemojis / emoji_pack}: device-local selected custom pack ID ({@link BackupPolicy#DEVICE_ONLY}).</li>
 * </ul>
 */
public final class EmojiConfig {

    public static final String DEFAULT_PACK_ID = "default";

    public static final String KEY_USE_SYSTEM_EMOJI = "EmojiUseDefault";
    public static final String KEY_EMOJI_PACK = "emoji_pack";

    public static final ConfigKey.BooleanKey USE_SYSTEM_EMOJI = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_USE_SYSTEM_EMOJI,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.StringKey EMOJI_PACK = ConfigKey.stringKey(
            ConfigStores.STORE_EMOJI_PACKS,
            KEY_EMOJI_PACK,
            DEFAULT_PACK_ID,
            BackupPolicy.DEVICE_ONLY,
            ConfigScope.DEVICE,
            null
    );

    static {
        registerAll();
    }

    private EmojiConfig() {
    }

    public static void registerAll() {
        ConfigRegistry.register(USE_SYSTEM_EMOJI);
        ConfigRegistry.register(EMOJI_PACK);
    }

    public static boolean isUseSystemEmoji() {
        return USE_SYSTEM_EMOJI.get();
    }

    public static void setUseSystemEmoji(boolean useSystemEmoji) {
        USE_SYSTEM_EMOJI.set(useSystemEmoji);
    }

    public static boolean toggleUseSystemEmoji() {
        boolean next = !isUseSystemEmoji();
        USE_SYSTEM_EMOJI.set(next);
        return next;
    }

    public static String getSelectedPackIdRaw() {
        String stored = EMOJI_PACK.get();
        return (stored == null || stored.isEmpty()) ? DEFAULT_PACK_ID : stored;
    }

    /**
     * Persists the active custom emoji pack ID into {@code nekoemojis/emoji_pack}. When selected
     * manually by the user while system emoji is enabled, clears {@code EmojiUseDefault} so the
     * selected pack takes effect immediately.
     */
    public static String selectEmojiPack(@Nullable String packId, boolean manually) {
        String normalized = (packId == null || packId.isEmpty()) ? DEFAULT_PACK_ID : packId;
        EMOJI_PACK.set(normalized);
        if (manually && isUseSystemEmoji()) {
            setUseSystemEmoji(false);
        }
        return normalized;
    }
}
