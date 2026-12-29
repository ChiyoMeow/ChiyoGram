package io.github.chiyomeow.chiyogram.features.translator.formatting;

import androidx.core.util.Pair;

import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.TranslateAlert2;

import java.util.ArrayList;

/**
 * Shared HTML-entity encoding and restoration codec used across all ChiyoGram translation
 * providers so entity round-trip behavior ({@link HTMLKeeper} + {@link TranslateAlert2#preprocess})
 * is defined once rather than duplicated per provider.
 */
public final class EntityTranslationCodec {

    public interface HtmlBackend {
        String entitiesToHtml(String text, ArrayList<TLRPC.MessageEntity> entities);

        TLRPC.TL_textWithEntities htmlToEntities(
                String translatedHtml,
                TLRPC.TL_textWithEntities originalText
        );
    }

    private static final EntityTranslationCodec DEFAULT = new EntityTranslationCodec(new DefaultHtmlBackend());

    private final HtmlBackend backend;

    public EntityTranslationCodec(HtmlBackend backend) {
        if (backend == null) {
            throw new IllegalArgumentException("backend must not be null");
        }
        this.backend = backend;
    }

    public static EntityTranslationCodec getDefault() {
        return DEFAULT;
    }

    public String preparePayload(String text, ArrayList<TLRPC.MessageEntity> entities) {
        String safeText = text != null ? text : "";
        if (entities == null || entities.isEmpty()) {
            return safeText;
        }
        return backend.entitiesToHtml(safeText, entities);
    }

    public TLRPC.TL_textWithEntities restoreResult(
            String translatedPayload,
            String originalText,
            ArrayList<TLRPC.MessageEntity> originalEntities
    ) {
        String safeTranslated = translatedPayload != null ? translatedPayload : "";
        if (originalEntities == null || originalEntities.isEmpty()) {
            TLRPC.TL_textWithEntities plain = new TLRPC.TL_textWithEntities();
            plain.text = safeTranslated;
            return plain;
        }
        TLRPC.TL_textWithEntities original = new TLRPC.TL_textWithEntities();
        original.text = originalText != null ? originalText : "";
        original.entities = originalEntities;
        return backend.htmlToEntities(safeTranslated, original);
    }

    private static final class DefaultHtmlBackend implements HtmlBackend {
        @Override
        public String entitiesToHtml(String text, ArrayList<TLRPC.MessageEntity> entities) {
            return HTMLKeeper.entitiesToHtml(text, entities, false);
        }

        @Override
        public TLRPC.TL_textWithEntities htmlToEntities(
                String translatedHtml,
                TLRPC.TL_textWithEntities originalText
        ) {
            Pair<String, ArrayList<TLRPC.MessageEntity>> pair = HTMLKeeper.htmlToEntities(
                    translatedHtml,
                    originalText.entities,
                    false
            );
            TLRPC.TL_textWithEntities restored = new TLRPC.TL_textWithEntities();
            restored.text = pair.first != null ? pair.first : "";
            restored.entities = pair.second != null ? pair.second : new ArrayList<>();
            return TranslateAlert2.preprocess(originalText, restored);
        }
    }
}
