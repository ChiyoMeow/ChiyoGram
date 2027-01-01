package io.github.chiyomeow.chiyogram.features.translator.providers;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import io.github.chiyomeow.chiyogram.features.translator.TranslationCallback;
import io.github.chiyomeow.chiyogram.features.translator.TranslationEngine;
import io.github.chiyomeow.chiyogram.features.translator.TranslationException;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslationRequest;
import io.github.chiyomeow.chiyogram.features.translator.TranslationResult;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;

/**
 * Unified router for provider #1 ({@link TranslationProviderId#GOOGLE}) preserving exact legacy
 * priority across its three implementations:
 * <ol>
 *     <li>{@code GoogleTranslateExp == true} → {@link GoogleWebProvider} (with leaf fallback to
 *     {@link GoogleFallbackProvider} on non-cancelled, non-terminal failure).</li>
 *     <li>{@code GoogleCloudTransKey} non-empty → {@link GoogleCloudProvider}.</li>
 *     <li>Otherwise → {@link GoogleAppProvider}.</li>
 * </ol>
 */
public final class GoogleProvider implements TranslationEngine {

    private static final class Holder {
        static final GoogleProvider INSTANCE = new GoogleProvider(
                () -> TranslatorConfig.GOOGLE_TRANSLATE_EXP.get(),
                () -> TranslatorConfig.GOOGLE_CLOUD_TRANSLATE_KEY.get(),
                GoogleWebProvider.getInstance(),
                GoogleCloudProvider.getInstance(),
                GoogleAppProvider.getInstance()
        );
    }

    private final BooleanSupplier experimentalEnabledSupplier;
    private final Supplier<String> cloudApiKeySupplier;
    private final TranslationEngine webExpProvider;
    private final TranslationEngine cloudProvider;
    private final TranslationEngine standardAppProvider;

    public GoogleProvider(
            BooleanSupplier experimentalEnabledSupplier,
            Supplier<String> cloudApiKeySupplier,
            TranslationEngine webExpProvider,
            TranslationEngine cloudProvider,
            TranslationEngine standardAppProvider
    ) {
        this.experimentalEnabledSupplier = experimentalEnabledSupplier != null ? experimentalEnabledSupplier : () -> true;
        this.cloudApiKeySupplier = cloudApiKeySupplier != null ? cloudApiKeySupplier : () -> "";
        this.webExpProvider = webExpProvider != null ? webExpProvider : GoogleWebProvider.getInstance();
        this.cloudProvider = cloudProvider != null ? cloudProvider : GoogleCloudProvider.getInstance();
        this.standardAppProvider = standardAppProvider != null ? standardAppProvider : GoogleAppProvider.getInstance();
    }

    public static GoogleProvider getInstance() {
        return Holder.INSTANCE;
    }

    @Override
    public int getProviderId() {
        return TranslationProviderId.GOOGLE;
    }

    public TranslationEngine resolveActiveRoute() {
        if (experimentalEnabledSupplier.getAsBoolean()) {
            return webExpProvider;
        }
        String cloudKey = cloudApiKeySupplier.get();
        if (cloudKey != null && !cloudKey.trim().isEmpty()) {
            return cloudProvider;
        }
        return standardAppProvider;
    }

    @Override
    public boolean supportsTargetLanguage(String canonicalTargetLang) {
        return resolveActiveRoute().supportsTargetLanguage(canonicalTargetLang);
    }

    @Override
    public TranslationResult translate(TranslationRequest request) throws TranslationException {
        return resolveActiveRoute().translate(request);
    }

    @Override
    public void translateAsync(TranslationRequest request, TranslationCallback callback) {
        resolveActiveRoute().translateAsync(request, callback);
    }
}
