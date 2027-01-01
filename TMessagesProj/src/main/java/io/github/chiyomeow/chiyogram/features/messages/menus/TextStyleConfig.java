package io.github.chiyomeow.chiyogram.features.messages.menus;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Configuration keys and shared order parser for the text formatting selection menu
 * (13 boolean style toggles + {@code TextStyleOrder} CSV sequence persisted in {@code nkmrcfg}).
 */
public final class TextStyleConfig {

    public static final String STYLE_TRANSLATE = "translate";
    public static final String STYLE_BOLD = "bold";
    public static final String STYLE_ITALIC = "italic";
    public static final String STYLE_MONO = "mono";
    public static final String STYLE_CODE = "code";
    public static final String STYLE_STRIKE = "strike";
    public static final String STYLE_UNDERLINE = "underline";
    public static final String STYLE_QUOTE = "quote";
    public static final String STYLE_SPOILER = "spoiler";
    public static final String STYLE_LINK = "link";
    public static final String STYLE_MENTION = "mention";
    public static final String STYLE_DATE = "date";
    public static final String STYLE_REGULAR = "regular";

    public static final List<String> DEFAULT_ORDER_IDS = Collections.unmodifiableList(Arrays.asList(
            STYLE_TRANSLATE,
            STYLE_BOLD,
            STYLE_ITALIC,
            STYLE_MONO,
            STYLE_CODE,
            STYLE_STRIKE,
            STYLE_UNDERLINE,
            STYLE_QUOTE,
            STYLE_SPOILER,
            STYLE_LINK,
            STYLE_MENTION,
            STYLE_DATE,
            STYLE_REGULAR
    ));

    public static final String DEFAULT_TEXT_STYLE_ORDER =
            "translate,bold,italic,mono,code,strike,underline,quote,spoiler,link,mention,date,regular";

    public static final String KEY_SHOW_TEXT_TRANSLATE = "TextTranslate";
    public static final String KEY_SHOW_TEXT_BOLD = "TextBold";
    public static final String KEY_SHOW_TEXT_ITALIC = "TextItalic";
    public static final String KEY_SHOW_TEXT_MONO = "TextMonospace";
    public static final String KEY_SHOW_TEXT_MONO_CODE = "TextMonoCode";
    public static final String KEY_SHOW_TEXT_STRIKETHROUGH = "TextStrikethrough";
    public static final String KEY_SHOW_TEXT_UNDERLINE = "TextUnderline";
    public static final String KEY_SHOW_TEXT_QUOTE = "TextQuote";
    public static final String KEY_SHOW_TEXT_SPOILER = "TextSpoiler";
    public static final String KEY_SHOW_TEXT_CREATE_LINK = "TextLink";
    public static final String KEY_SHOW_TEXT_CREATE_MENTION = "TextCreateMention";
    public static final String KEY_SHOW_TEXT_CREATE_DATE = "TextCreateDate";
    public static final String KEY_SHOW_TEXT_REGULAR = "TextRegular";
    public static final String KEY_TEXT_STYLE_ORDER = "TextStyleOrder";

    public static final ConfigKey.BooleanKey SHOW_TEXT_TRANSLATE = bool(KEY_SHOW_TEXT_TRANSLATE);
    public static final ConfigKey.BooleanKey SHOW_TEXT_BOLD = bool(KEY_SHOW_TEXT_BOLD);
    public static final ConfigKey.BooleanKey SHOW_TEXT_ITALIC = bool(KEY_SHOW_TEXT_ITALIC);
    public static final ConfigKey.BooleanKey SHOW_TEXT_MONO = bool(KEY_SHOW_TEXT_MONO);
    public static final ConfigKey.BooleanKey SHOW_TEXT_MONO_CODE = bool(KEY_SHOW_TEXT_MONO_CODE);
    public static final ConfigKey.BooleanKey SHOW_TEXT_STRIKETHROUGH = bool(KEY_SHOW_TEXT_STRIKETHROUGH);
    public static final ConfigKey.BooleanKey SHOW_TEXT_UNDERLINE = bool(KEY_SHOW_TEXT_UNDERLINE);
    public static final ConfigKey.BooleanKey SHOW_TEXT_QUOTE = bool(KEY_SHOW_TEXT_QUOTE);
    public static final ConfigKey.BooleanKey SHOW_TEXT_SPOILER = bool(KEY_SHOW_TEXT_SPOILER);
    public static final ConfigKey.BooleanKey SHOW_TEXT_CREATE_LINK = bool(KEY_SHOW_TEXT_CREATE_LINK);
    public static final ConfigKey.BooleanKey SHOW_TEXT_CREATE_MENTION = bool(KEY_SHOW_TEXT_CREATE_MENTION);
    public static final ConfigKey.BooleanKey SHOW_TEXT_CREATE_DATE = bool(KEY_SHOW_TEXT_CREATE_DATE);
    public static final ConfigKey.BooleanKey SHOW_TEXT_REGULAR = bool(KEY_SHOW_TEXT_REGULAR);

    public static final ConfigKey.StringKey TEXT_STYLE_ORDER = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_TEXT_STYLE_ORDER,
            DEFAULT_TEXT_STYLE_ORDER,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    private static final Map<String, ConfigKey.BooleanKey> TOGGLE_KEYS_BY_ID;

    public static final List<ConfigKey<?>> ALL_KEYS;

    static {
        Map<String, ConfigKey.BooleanKey> byId = new LinkedHashMap<>();
        byId.put(STYLE_TRANSLATE, SHOW_TEXT_TRANSLATE);
        byId.put(STYLE_BOLD, SHOW_TEXT_BOLD);
        byId.put(STYLE_ITALIC, SHOW_TEXT_ITALIC);
        byId.put(STYLE_MONO, SHOW_TEXT_MONO);
        byId.put(STYLE_CODE, SHOW_TEXT_MONO_CODE);
        byId.put(STYLE_STRIKE, SHOW_TEXT_STRIKETHROUGH);
        byId.put(STYLE_UNDERLINE, SHOW_TEXT_UNDERLINE);
        byId.put(STYLE_QUOTE, SHOW_TEXT_QUOTE);
        byId.put(STYLE_SPOILER, SHOW_TEXT_SPOILER);
        byId.put(STYLE_LINK, SHOW_TEXT_CREATE_LINK);
        byId.put(STYLE_MENTION, SHOW_TEXT_CREATE_MENTION);
        byId.put(STYLE_DATE, SHOW_TEXT_CREATE_DATE);
        byId.put(STYLE_REGULAR, SHOW_TEXT_REGULAR);
        TOGGLE_KEYS_BY_ID = Collections.unmodifiableMap(byId);

        List<ConfigKey<?>> all = new ArrayList<>(14);
        all.addAll(TOGGLE_KEYS_BY_ID.values());
        all.add(TEXT_STYLE_ORDER);
        ALL_KEYS = Collections.unmodifiableList(all);
        registerAll();
    }

    private TextStyleConfig() {
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
    }

    public static ConfigKey.BooleanKey getToggleKeyForId(String styleId) {
        return styleId != null ? TOGGLE_KEYS_BY_ID.get(styleId) : null;
    }

    public static boolean isStyleEnabled(String styleId) {
        ConfigKey.BooleanKey key = getToggleKeyForId(styleId);
        return key != null && Boolean.TRUE.equals(key.get());
    }

    /**
     * Parses a persisted CSV style order string using exact full-identifier matching:
     * trims tokens, deduplicates preserving first appearance, skips unknown identifiers,
     * and appends any omitted known identifiers in {@link #DEFAULT_ORDER_IDS} order.
     */
    public static List<String> parseOrder(String rawOrder) {
        LinkedHashSet<String> result = new LinkedHashSet<>(DEFAULT_ORDER_IDS.size());
        if (rawOrder != null && !rawOrder.isEmpty()) {
            String[] tokens = rawOrder.split(",");
            for (String token : tokens) {
                String id = token.trim();
                if (TOGGLE_KEYS_BY_ID.containsKey(id)) {
                    result.add(id);
                }
            }
        }
        result.addAll(DEFAULT_ORDER_IDS);
        return Collections.unmodifiableList(new ArrayList<>(result));
    }

    /**
     * Normalizes an ordered identifier list into a canonical comma-separated string containing
     * each of the 13 known identifiers exactly once.
     */
    public static String formatOrder(List<String> orderedIds) {
        LinkedHashSet<String> normalized = new LinkedHashSet<>(DEFAULT_ORDER_IDS.size());
        if (orderedIds != null) {
            for (String raw : orderedIds) {
                if (raw != null) {
                    String id = raw.trim();
                    if (TOGGLE_KEYS_BY_ID.containsKey(id)) {
                        normalized.add(id);
                    }
                }
            }
        }
        normalized.addAll(DEFAULT_ORDER_IDS);
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (String id : normalized) {
            if (!first) {
                sb.append(',');
            }
            sb.append(id);
            first = false;
        }
        return sb.toString();
    }

    public static List<String> getOrderedStyleIds() {
        return parseOrder(TEXT_STYLE_ORDER.get());
    }

    public static void saveOrder(List<String> orderedIds) {
        TEXT_STYLE_ORDER.set(formatOrder(orderedIds));
    }

    public static void resetOrder() {
        TEXT_STYLE_ORDER.set(DEFAULT_TEXT_STYLE_ORDER);
    }

    private static ConfigKey.BooleanKey bool(String key) {
        return ConfigKey.booleanKey(
                ConfigStores.STORE_MAIN,
                key,
                true,
                BackupPolicy.NORMAL,
                ConfigScope.GLOBAL
        );
    }
}
