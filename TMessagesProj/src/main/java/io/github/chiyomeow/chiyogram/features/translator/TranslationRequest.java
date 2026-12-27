package io.github.chiyomeow.chiyogram.features.translator;

/**
 * Immutable translation request passed to a {@link TranslationEngine}.
 */
public final class TranslationRequest {

    private final String text;
    private final String sourceLanguage;
    private final String targetLanguage;
    private final boolean html;
    private final TranslationCancellationToken cancellationToken;

    public TranslationRequest(
            String text,
            String sourceLanguage,
            String targetLanguage,
            boolean html,
            TranslationCancellationToken cancellationToken
    ) {
        this.text = text != null ? text : "";
        this.sourceLanguage = (sourceLanguage == null || sourceLanguage.trim().isEmpty())
                ? TranslationLanguageNormalizer.AUTO
                : sourceLanguage.trim();
        this.targetLanguage = targetLanguage != null ? targetLanguage.trim() : "";
        this.html = html;
        this.cancellationToken = cancellationToken != null ? cancellationToken : TranslationCancellationToken.NONE;
    }

    public static TranslationRequest of(String text, String sourceLanguage, String targetLanguage) {
        return new TranslationRequest(text, sourceLanguage, targetLanguage, false, TranslationCancellationToken.NONE);
    }

    public String getText() {
        return text;
    }

    public String getSourceLanguage() {
        return sourceLanguage;
    }

    public String getTargetLanguage() {
        return targetLanguage;
    }

    public boolean isHtml() {
        return html;
    }

    public TranslationCancellationToken getCancellationToken() {
        return cancellationToken;
    }
}
