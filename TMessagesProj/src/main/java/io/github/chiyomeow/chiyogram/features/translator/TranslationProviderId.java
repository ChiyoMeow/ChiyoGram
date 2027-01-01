package io.github.chiyomeow.chiyogram.features.translator;

/**
 * Stable numeric translation provider identifiers persisted in {@code nkmrcfg}.
 *
 * <p>Numeric values are part of the persisted user configuration and backup wire format.
 * {@link #DEPRECATED_GOOGLE_CN} ({@code 2}) is permanently reserved and must never be reused.
 */
public final class TranslationProviderId {

    public static final int AUTO = 0;
    public static final int GOOGLE = 1;
    @Deprecated
    public static final int DEPRECATED_GOOGLE_CN = 2;
    public static final int YANDEX = 3;
    public static final int LINGO = 4;
    public static final int MICROSOFT = 5;
    public static final int REAL_MICROSOFT = 6;
    public static final int DEEPL = 7;
    public static final int TELEGRAM = 8;
    public static final int TRANSMART = 9;
    public static final int LLM = 10;

    private TranslationProviderId() {
    }

    public static boolean isSupportedProvider(int providerId) {
        return providerId == GOOGLE
                || (providerId >= YANDEX && providerId <= LLM);
    }

    public static boolean isValidArticleProvider(int providerId) {
        return isSupportedProvider(providerId) && providerId != LLM;
    }

    public static int resolveEffectiveProvider(int requestedProvider, int configuredDefault) {
        if (requestedProvider != AUTO && isSupportedProvider(requestedProvider)) {
            return requestedProvider;
        }
        return isSupportedProvider(configuredDefault) ? configuredDefault : GOOGLE;
    }
}
