package io.github.chiyomeow.chiyogram.features.translator;

/**
 * Immutable translation output returned by a {@link TranslationEngine}.
 */
public record TranslationResult(String translatedText, String detectedSourceLanguage, int providerId) {

    public TranslationResult {
        translatedText = translatedText != null ? translatedText : "";
    }
}
