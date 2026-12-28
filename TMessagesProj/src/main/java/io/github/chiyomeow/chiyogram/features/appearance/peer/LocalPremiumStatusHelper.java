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
 * Pure-Java per-user local emoji status helper, replacing legacy
 * {@code LocalPremiumStatusHelper.kt}. Uses explicit JSON field mapping (immune to R8 field
 * renaming) and thread-safe per-user caching.
 */
public final class LocalPremiumStatusHelper {

    public static final String KEY_PREFIX = LocalPeerAppearanceConfig.PREFIX_LOCAL_EMOJI_STATUS;

    public record LocalEmojiStatusData(
            @Nullable Long documentId,
            @Nullable Integer until
    ) {
        public String toJson() {
            JsonObject obj = new JsonObject();
            if (documentId != null) {
                obj.addProperty("documentId", documentId);
            }
            if (until != null) {
                obj.addProperty("until", until);
            }
            return obj.toString();
        }

        @Nullable
        public static LocalEmojiStatusData fromJson(@Nullable String json) {
            if (json == null || json.isEmpty()) {
                return null;
            }
            try {
                JsonElement el = JsonParser.parseString(json);
                if (el == null || !el.isJsonObject()) {
                    return null;
                }
                JsonObject obj = el.getAsJsonObject();
                return new LocalEmojiStatusData(
                        readNullableLong(obj, "documentId"),
                        readNullableInt(obj, "until")
                );
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    private static final ConcurrentHashMap<Long, Optional<LocalEmojiStatusData>> DATA_CACHE =
            new ConcurrentHashMap<>();

    private LocalPremiumStatusHelper() {
    }

    @Nullable
    public static Long getDocumentId(@Nullable TLRPC.User user) {
        if (!LocalPeerAppearanceConfig.LOCAL_PREMIUM.get()) {
            return null;
        }
        if (user == null || !isLocalUser(user.id)) {
            return null;
        }
        return getActiveDocumentIdForUser(user.id, System.currentTimeMillis() / 1000L);
    }

    @Nullable
    public static Long getActiveDocumentIdForUser(long userId, long nowEpochSeconds) {
        LocalEmojiStatusData data = getDataForUser(userId);
        if (data == null) {
            return null;
        }
        int until = data.until() != null ? data.until() : 0;
        if (until != 0 && until <= (int) nowEpochSeconds) {
            return null;
        }
        return data.documentId();
    }

    @Nullable
    public static LocalEmojiStatusData getDataForUser(long userId) {
        if (userId == 0L) {
            return null;
        }
        initForUser(userId, false);
        Optional<LocalEmojiStatusData> cached = DATA_CACHE.get(userId);
        return cached != null ? cached.orElse(null) : null;
    }

    public static void initForUser(long userId) {
        initForUser(userId, false);
    }

    public static void initForUser(long userId, boolean force) {
        if (userId == 0L) {
            return;
        }
        if (!force && DATA_CACHE.containsKey(userId)) {
            return;
        }
        ConfigStore store = ConfigStores.main();
        String userKey = KEY_PREFIX + userId;
        String jsonStr = store.getString(userKey, null);
        if (jsonStr == null || jsonStr.isEmpty()) {
            String legacyJson = LocalPeerAppearanceConfig.LEGACY_LOCAL_EMOJI_STATUS_DATA.get();
            if (legacyJson != null && !legacyJson.isEmpty()) {
                jsonStr = legacyJson;
                store.putString(userKey, jsonStr);
            }
        }
        LocalEmojiStatusData parsed = LocalEmojiStatusData.fromJson(jsonStr);
        DATA_CACHE.put(userId, Optional.ofNullable(parsed));
    }

    public static void saveForUser(long userId, @Nullable TLRPC.EmojiStatus status) {
        if (userId == 0L) {
            return;
        }
        String userKey = KEY_PREFIX + userId;
        if (status == null || status instanceof TLRPC.TL_emojiStatusEmpty) {
            DATA_CACHE.put(userId, Optional.empty());
            ConfigStores.main().putString(userKey, "");
            return;
        }

        Long documentId = null;
        Integer until = null;
        if (status instanceof TLRPC.TL_emojiStatus emojiStatus) {
            documentId = emojiStatus.document_id;
            until = (emojiStatus.flags & 1) != 0 ? emojiStatus.until : null;
        } else if (status instanceof TLRPC.TL_emojiStatusCollectible collectible) {
            documentId = collectible.document_id;
            until = (collectible.flags & 1) != 0 ? collectible.until : null;
        }

        LocalEmojiStatusData localData = new LocalEmojiStatusData(documentId, until);
        DATA_CACHE.put(userId, Optional.of(localData));
        ConfigStores.main().putString(userKey, localData.toJson());
    }

    public static void apply(@Nullable TLRPC.EmojiStatus status) {
        if (!LocalPeerAppearanceConfig.LOCAL_PREMIUM.get()) {
            return;
        }
        long userId = getCurrentUserId();
        if (userId == 0L) {
            return;
        }
        saveForUser(userId, status);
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
