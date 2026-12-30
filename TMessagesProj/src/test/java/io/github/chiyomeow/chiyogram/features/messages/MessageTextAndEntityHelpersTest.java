package io.github.chiyomeow.chiyogram.features.messages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.chiyomeow.chiyogram.features.translator.formatting.TranslatedEntityMerger;
import io.github.chiyomeow.chiyogram.features.translator.formatting.TranslationDisplayPolicy;
import io.github.chiyomeow.chiyogram.utils.text.MessageEntityUtils;

/**
 * Step 6C.3.2 unit tests covering {@link MessageTextHelper}, {@link MessageEntityUtils}, and
 * {@link TranslatedEntityMerger}: explicit multi-account {@code containsMarkdown}, surrogate-pair
 * emoji offsets in appended translations, custom-emoji document preservation during entity deep
 * copy, Markdown entity stripping vs keeping, Zalgo sanitization, forward-date formatting, and
 * dice eligibility.
 */
public class MessageTextAndEntityHelpersTest {

    @Test
    public void containsMarkdownUsesExplicitAccountEvenIfSelectedAccountDiffers() {
        AtomicInteger capturedAccount = new AtomicInteger(-1);
        boolean hasMarkdown = MessageTextHelper.containsMarkdown(
                2,
                new CharSequence[]{"**bold**"},
                (account, msg) -> {
                    capturedAccount.set(account);
                    return Collections.singletonList(new TLRPC.TL_messageEntityBold());
                }
        );
        assertTrue(hasMarkdown);
        assertEquals("containsMarkdown must query the caller's explicit account", 2, capturedAccount.get());

        boolean noMarkdown = MessageTextHelper.containsMarkdown(
                1,
                new CharSequence[]{"plain text"},
                (account, msg) -> {
                    capturedAccount.set(account);
                    return Collections.emptyList();
                }
        );
        assertFalse(noMarkdown);
        assertEquals(1, capturedAccount.get());
    }

    @Test
    public void appendedTranslationEntitiesPreserveEmojiSurrogateOffsetsAndCustomEmojiDocument() {
        // Original contains multi-code-unit emoji (surrogate pairs + ZWJ)
        String original = "Hello 👨‍👩‍👧‍👦🎉";
        String translated = "你好 😀世界";
        String fullText = TranslationDisplayPolicy.buildTranslatedDisplayText(original, translated, true);

        TLRPC.TL_messageEntityBold origBold = new TLRPC.TL_messageEntityBold();
        origBold.offset = 0;
        origBold.length = 5;
        ArrayList<TLRPC.MessageEntity> baseEntities = new ArrayList<>();
        baseEntities.add(origBold);

        // Translated text has a custom emoji covering "😀" (UTF-16 offset 3, length 2)
        // and a bold entity covering "世界" (UTF-16 offset 5, length 2).
        TLRPC.TL_document mockDoc = new TLRPC.TL_document();
        mockDoc.id = 987654321L;
        TLRPC.TL_messageEntityCustomEmoji ce = new TLRPC.TL_messageEntityCustomEmoji();
        ce.offset = 3;
        ce.length = 2;
        ce.document_id = mockDoc.id;
        ce.document = mockDoc;

        TLRPC.TL_messageEntityBold transBold = new TLRPC.TL_messageEntityBold();
        transBold.offset = 5;
        transBold.length = 2;

        // Also include an overflowing entity that must be clamped to fullText.length().
        TLRPC.TL_messageEntityTextUrl overflowingUrl = new TLRPC.TL_messageEntityTextUrl();
        overflowingUrl.offset = 5;
        overflowingUrl.length = 50;
        overflowingUrl.url = "https://example.com";

        TLRPC.TL_textWithEntities translatedWithEntities = new TLRPC.TL_textWithEntities();
        translatedWithEntities.text = translated;
        translatedWithEntities.entities = new ArrayList<>(Arrays.asList(ce, transBold, overflowingUrl));

        // 1) keepMarkdown = true -> keeps bold, custom emoji (with document!), and clamped URL
        ArrayList<TLRPC.MessageEntity> mergedKeep = TranslatedEntityMerger.mergeAppendTranslatedEntities(
                baseEntities,
                translatedWithEntities,
                fullText,
                true,
                MessageEntityUtils::copyEntityPureJava
        );
        assertNotNull(mergedKeep);
        assertEquals(4, mergedKeep.size());

        int expectedTranslatedStart = fullText.length() - translated.length();
        // Verify exact UTF-16 slice alignment for custom emoji "😀"
        TLRPC.TL_messageEntityCustomEmoji mergedCe = (TLRPC.TL_messageEntityCustomEmoji) mergedKeep.get(1);
        assertNotSame("Translated entities must be deep-copied so original objects stay immutable", ce, mergedCe);
        assertSame("Custom emoji document must survive entity copy", mockDoc, mergedCe.document);
        assertEquals(expectedTranslatedStart + 3, mergedCe.offset);
        assertEquals(2, mergedCe.length);
        assertEquals("😀", fullText.substring(mergedCe.offset, mergedCe.offset + mergedCe.length));

        // Verify bold entity aligns exactly to "世界"
        TLRPC.TL_messageEntityBold mergedBold = (TLRPC.TL_messageEntityBold) mergedKeep.get(2);
        assertEquals("世界", fullText.substring(mergedBold.offset, mergedBold.offset + mergedBold.length));

        // Verify overflowing URL entity is clamped to fullText.length()
        TLRPC.TL_messageEntityTextUrl mergedUrl = (TLRPC.TL_messageEntityTextUrl) mergedKeep.get(3);
        assertEquals(fullText.length(), mergedUrl.offset + mergedUrl.length);
        assertEquals("https://example.com", mergedUrl.url);

        // Original translated entity offsets must NOT have been mutated!
        assertEquals(3, ce.offset);
        assertEquals(5, transBold.offset);

        // 2) keepMarkdown = false -> strips bold/italic/code/strike/underline/spoiler, keeps custom emoji + URL
        ArrayList<TLRPC.MessageEntity> mergedStrip = TranslatedEntityMerger.mergeAppendTranslatedEntities(
                baseEntities,
                translatedWithEntities,
                fullText,
                false,
                MessageEntityUtils::copyEntityPureJava
        );
        assertNotNull(mergedStrip);
        assertEquals(3, mergedStrip.size());
        assertTrue(mergedStrip.get(0) instanceof TLRPC.TL_messageEntityBold); // original base entity kept
        assertTrue(mergedStrip.get(1) instanceof TLRPC.TL_messageEntityCustomEmoji);
        assertTrue(mergedStrip.get(2) instanceof TLRPC.TL_messageEntityTextUrl);
    }

    @Test
    public void reparseMessageEntitiesFiltersOnlyMarkdownKindsWhenDisabled() {
        ArrayList<TLRPC.MessageEntity> input = new ArrayList<>(Arrays.asList(
                new TLRPC.TL_messageEntityBold(),
                new TLRPC.TL_messageEntityItalic(),
                new TLRPC.TL_messageEntityCode(),
                new TLRPC.TL_messageEntityStrike(),
                new TLRPC.TL_messageEntityUnderline(),
                new TLRPC.TL_messageEntitySpoiler(),
                new TLRPC.TL_messageEntityTextUrl(),
                new TLRPC.TL_messageEntityCustomEmoji()
        ));

        ArrayList<TLRPC.MessageEntity> kept = TranslatedEntityMerger.reparseMessageEntities(input, true);
        assertSame(input, kept);

        ArrayList<TLRPC.MessageEntity> stripped = TranslatedEntityMerger.reparseMessageEntities(input, false);
        assertNotNull(stripped);
        assertEquals(2, stripped.size());
        assertTrue(stripped.get(0) instanceof TLRPC.TL_messageEntityTextUrl);
        assertTrue(stripped.get(1) instanceof TLRPC.TL_messageEntityCustomEmoji);
    }

    @Test
    public void zalgoFilterForwardDateAndDicePolicyMatchLegacyBehavior() {
        // Zalgo: strips combining marks only when enabled and 4+ consecutive marks appear
        String zalgo = "H\u0300\u0301\u0302\u0303ello";
        assertEquals("Hello", MessageTextHelper.zalgoFilter(zalgo, true).toString());
        assertEquals(zalgo, MessageTextHelper.zalgoFilter(zalgo, false).toString());
        String normalAccent = "caf\u0065\u0301";
        assertEquals(normalAccent, MessageTextHelper.zalgoFilter(normalAccent, true).toString());
        assertEquals("", MessageTextHelper.zalgoFilter((CharSequence) null, true).toString());

        // Forward date: omits when disabled or date == 0, avoids duplicate when day == time
        assertEquals("Alice", MessageTextHelper.formatForwardDate(false, 1700000000L, "Alice", d -> "Nov 14", t -> "12:00"));
        assertEquals("Alice", MessageTextHelper.formatForwardDate(true, 0L, "Alice", d -> "Nov 14", t -> "12:00"));
        assertEquals("Alice · 12:00", MessageTextHelper.formatForwardDate(true, 1700000000L, "Alice", d -> "12:00", t -> "12:00"));
        assertEquals("Alice · Nov 14 12:00", MessageTextHelper.formatForwardDate(true, 1700000000L, "Alice", d -> "Nov 14", t -> "12:00"));

        // Dice eligibility strips variation selector U+FE0F and respects canSendGames
        List<String> diceSet = Arrays.asList("🎲", "🎯");
        assertTrue(MessageTextHelper.canSendAsDice("🎲\ufe0f", true, diceSet));
        assertFalse(MessageTextHelper.canSendAsDice("🎲", false, diceSet));
        assertFalse(MessageTextHelper.canSendAsDice("hello", true, diceSet));
    }
}
