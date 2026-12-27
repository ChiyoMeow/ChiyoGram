package io.github.chiyomeow.chiyogram.features.translator;

/**
 * Synchronous, cancellation-aware pure-Java contract for translation provider implementations.
 */
public interface TranslationEngine {

    int getProviderId();

    boolean supportsTargetLanguage(String canonicalTargetLang);

    TranslationResult translate(TranslationRequest request) throws TranslationException;
}
