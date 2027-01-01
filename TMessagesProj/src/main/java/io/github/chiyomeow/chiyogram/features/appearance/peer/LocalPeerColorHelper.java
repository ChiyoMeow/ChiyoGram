package io.github.chiyomeow.chiyogram.features.appearance.peer;

import androidx.annotation.Nullable;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Pure-Java per-user local peer accent color and background emoji helper, replacing legacy
 * {@code LocalPeerColorHelper.kt}. Uses explicit JSON field mapping (immune to R8 field renaming)
 * and thread-safe per-user caching.
 */
public final class LocalPeerColorHelper {

    public static final String KEY_PREFIX = LocalPeerAppearanceConfig.PREFIX_LOCAL_QUOTE_COLOR;

    public record LocalQuoteColorData(
            @Nullable Integer colorId,
            @Nullable Long emojiId,
            @Nullable Integer profileColorId,
            @Nullable Long profileEmojiId
    ) {
        public String toJson() {
            JsonObject obj = new JsonObject();
            if (colorId != null) {
                obj.addProperty("colorId", colorId);
            }
            if (emojiId != null) {
                obj.addProperty("emojiId", emojiId);
            }
            if (profileColorId != null) {
                obj.addProperty("profileColorId", profileColorId);
            }
            if (profileEmojiId != null) {
                obj.addProperty("profileEmojiId", profileEmojiId);
            }
            return obj.toString();
        }

        @Nullable
        public static LocalQuoteColorData fromJson(@Nullable String json) {
            if (json == null || json.isEmpty()) {
                return null;
            }
            try {
                JsonElement el = JsonParser.parseString(json);
                if (el == null || !el.isJsonObject()) {
                    return null;
                }
                JsonObject obj = el.getAsJsonObject();
                return new LocalQuoteColorData(
                        readNullableInt(obj, "colorId"),
                        readNullableLong(obj, "emojiId"),
                        readNullableInt(obj, "profileColorId"),
                        readNullableLong(obj, "profileEmojiId")
                );
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    private static final Object MIGRATION_LOCK = new Object();
    private static final ConcurrentHashMap<Long, Optional<LocalQuoteColorData>> DATA_CACHE =
            new ConcurrentHashMap<>();

    private LocalPeerColorHelper() {
    }

    @Nullable
    public static Integer getColorId(@Nullable TLRPC.User user) {
        if (!LocalPeerAppearanceConfig.LOCAL_PREMIUM.get()) {
            return null;
        }
        if (user == null || !isLocalUser(user.id)) {
            return null;
        }
        LocalQuoteColorData data = getDataForUser(user.id, user.id == getCurrentUserId());
        return data != null ? data.colorId() : null;
    }

    @Nullable
    public static Long getEmojiId(@Nullable TLRPC.User user) {
        if (!LocalPeerAppearanceConfig.LOCAL_PREMIUM.get()) {
            return null;
        }
        if (user == null || !isLocalUser(user.id)) {
            return null;
        }
        LocalQuoteColorData data = getDataForUser(user.id, user.id == getCurrentUserId());
        return data != null ? data.emojiId() : null;
    }

    @Nullable
    public static Integer getProfileColorId(@Nullable TLRPC.User user) {
        if (!LocalPeerAppearanceConfig.LOCAL_PREMIUM.get()) {
            return null;
        }
        if (user == null || !isLocalUser(user.id)) {
            return null;
        }
        LocalQuoteColorData data = getDataForUser(user.id, user.id == getCurrentUserId());
        return data != null ? data.profileColorId() : null;
    }

    @Nullable
    public static Long getProfileEmojiId(@Nullable TLRPC.User user) {
        if (!LocalPeerAppearanceConfig.LOCAL_PREMIUM.get()) {
            return null;
        }
        if (user == null || !isLocalUser(user.id)) {
            return null;
        }
        LocalQuoteColorData data = getDataForUser(user.id, user.id == getCurrentUserId());
        return data != null ? data.profileEmojiId() : null;
    }

    @Nullable
    public static LocalQuoteColorData getDataForUser(long userId) {
        return getDataForUser(userId, true);
    }

    @Nullable
    static LocalQuoteColorData getDataForUser(long userId, boolean allowLegacyMigration) {
        if (userId == 0L) {
            return null;
        }
        initForUser(userId, false, allowLegacyMigration);
        Optional<LocalQuoteColorData> cached = DATA_CACHE.get(userId);
        return cached != null ? cached.orElse(null) : null;
    }

    public static void initForUser(long userId) {
        initForUser(userId, false, true);
    }

    public static void initForUser(long userId, boolean force) {
        initForUser(userId, force, true);
    }

    static void initForUser(long userId, boolean force, boolean allowLegacyMigration) {
        if (userId == 0L) {
            return;
        }
        if (!force && DATA_CACHE.containsKey(userId)) {
            return;
        }
        ConfigStore store = ConfigStores.main();
        String userKey = KEY_PREFIX + userId;
        String jsonStr;
        if (store.contains(userKey)) {
            jsonStr = store.getString(userKey, "");
        } else if (allowLegacyMigration) {
            synchronized (MIGRATION_LOCK) {
                if (store.contains(userKey)) {
                    jsonStr = store.getString(userKey, "");
                } else {
                    String legacyJson = LocalPeerAppearanceConfig.LEGACY_LOCAL_QUOTE_COLOR_DATA.get();
                    if (legacyJson != null && !legacyJson.isEmpty()) {
                        jsonStr = legacyJson;
                        store.edit(editor -> {
                            editor.putString(userKey, legacyJson);
                            editor.putString(LocalPeerAppearanceConfig.KEY_LEGACY_LOCAL_QUOTE_COLOR_DATA, "");
                        });
                    } else {
                        jsonStr = null;
                    }
                }
            }
        } else {
            jsonStr = null;
        }
        LocalQuoteColorData parsed = LocalQuoteColorData.fromJson(jsonStr);
        DATA_CACHE.put(userId, Optional.ofNullable(parsed));
    }

    public static void saveForUser(long userId, @Nullable LocalQuoteColorData localData) {
        if (userId == 0L) {
            return;
        }
        if (localData == null) {
            DATA_CACHE.put(userId, Optional.empty());
            ConfigStores.main().putString(KEY_PREFIX + userId, "");
            return;
        }
        DATA_CACHE.put(userId, Optional.of(localData));
        ConfigStores.main().putString(KEY_PREFIX + userId, localData.toJson());
    }

    public static void apply(int colorId, long emojiId, int profileColorId, long profileEmojiId) {
        if (!LocalPeerAppearanceConfig.LOCAL_PREMIUM.get()) {
            return;
        }
        long userId = getCurrentUserId();
        if (userId == 0L) {
            return;
        }
        saveForUser(userId, new LocalQuoteColorData(colorId, emojiId, profileColorId, profileEmojiId));
    }

    public static void clearCacheForTesting() {
        DATA_CACHE.clear();
    }

    private static boolean isLocalUser(long userId) {
        for (int i = 0; i < UserConfig.MAX_ACCOUNT_COUNT; i++) {
            UserConfig config = UserConfig.getInstance(i);
            if (config.isClientActivated() && config.getClientUserId() == userId) {
                return true;
            }
        }
        return false;
    }

    private static long getCurrentUserId() {
        return UserConfig.getInstance(UserConfig.selectedAccount).getClientUserId();
    }

    @Nullable
    private static Integer readNullableInt(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            return null;
        }
        try {
            return el.getAsInt();
        } catch (Exception ignored) {
            return null;
        }
    }

    @Nullable
    private static Long readNullableLong(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            return null;
        }
        try {
            return el.getAsLong();
        } catch (Exception ignored) {
            return null;
        }
    }
}
