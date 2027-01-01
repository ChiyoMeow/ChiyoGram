package io.github.chiyomeow.chiyogram.utils;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;

/**
 * Pure-Java lenient JSON parser replacing legacy {@code GsonUtil.kt}.
 */
public final class JsonUtils {

    private static final Gson LENIENT_GSON = new GsonBuilder()
            .setStrictness(Strictness.LENIENT)
            .create();

    private JsonUtils() {
    }

    public static JsonObject toJsonObject(String json) {
        return LENIENT_GSON.fromJson(json, JsonObject.class);
    }
}
