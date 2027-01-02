package io.github.chiyomeow.chiyogram.features.translator.messages;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_iv;
import org.telegram.tlgen.*;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure-JVM tests for Step 11b: {@link MessageTranslationContextBuilder} and
 * {@link MessageTranslationPlanner}.
 */
public class MessageTranslationPlannerAndContextTest {

    private Map<String, ConfigStores.InMemoryConfigStore> stores;

    @Before
    public void setUp() {
        stores = new HashMap<>();
        ConfigRegistry.clearForTesting();
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        TranslatorConfig.registerAll();
        LlmConfig.registerAll();
    }

    @After
    public void tearDown() {
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void manualContextOrdersReplyChainAndSurroundingMessagesChronologicallyAndExcludesAyuDeleted() {
        MessageTranslationContextBuilder.ContextEntry directReply =
                new MessageTranslationContextBuilder.ContextEntry(-100L, 10, "Second reply", false);
        MessageTranslationContextBuilder.ContextEntry olderReply =
                new MessageTranslationContextBuilder.ContextEntry(-100L, 8, "First reply", false);

        // Surrounding messages list (newest first, as in ChatActivity chatAdapter.messages):
        MessageTranslationContextBuilder.ContextEntry dupReply =
                new MessageTranslationContextBuilder.ContextEntry(-100L, 10, "Second reply", false);
        MessageTranslationContextBuilder.ContextEntry deletedMsg =
                new MessageTranslationContextBuilder.ContextEntry(-100L, 9, "Deleted secret", true);
        MessageTranslationContextBuilder.ContextEntry urlOnly =
                new MessageTranslationContextBuilder.ContextEntry(-100L, 7, "https://example.com @user", false);
        MessageTranslationContextBuilder.ContextEntry validRecent =
                new MessageTranslationContextBuilder.ContextEntry(-100L, 6, "Recent context", false);
        MessageTranslationContextBuilder.ContextEntry validOlder =
                new MessageTranslationContextBuilder.ContextEntry(-100L, 5, "Older context", false);

        String ctx = MessageTranslationContextBuilder.buildManualContextFromEntries(
                "Chiyo Group",
                true,
                Arrays.asList(directReply, olderReply),
                Arrays.asList(dupReply, deletedMsg, urlOnly, validRecent, validOlder),
                4
        );

        assertNotNull(ctx);
        assertTrue(ctx.startsWith("Chat: Chiyo Group\n\nReply chain"));
        assertTrue(ctx.contains("R1: First reply\nR2: Second reply\n"));
        assertTrue(ctx.contains("Message to translate replies to: R2"));
        assertTrue(ctx.contains("C1: Older context\nC2: Recent context"));
        assertFalse("Deleted anti-recall messages must never enter LLM context", ctx.contains("Deleted secret"));
        assertFalse("URL/mention-only messages must be skipped", ctx.contains("https://example.com"));
    }

    @Test
    public void autoAndInputContextsHonorTogglesAndFormatting() {
        String autoCtx = MessageTranslationContextBuilder.buildAutoTranslateContextFromReplies(
                "Dev Chat",
                Arrays.asList("Latest reply", "https://skip.me", "Earlier reply"),
                5
        );
        assertEquals("Chat: Dev Chat\n\nMessages:\n\nEarlier reply\n\nLatest reply", autoCtx);

        LlmConfig.LLM_USE_CONTEXT.set(true);
        TranslatorConfig.setDefaultProvider(TranslationProviderId.GOOGLE);
        assertNull("Non-LLM default with AUTO provider must not attach input context",
                MessageTranslationContextBuilder.buildInputReplyContext("Dev Chat", "Hello", TranslationProviderId.AUTO));
        assertEquals(
                "Chat: Dev Chat\n\nReplying to message:\nHello",
                MessageTranslationContextBuilder.buildInputReplyContext("Dev Chat", "Hello", TranslationProviderId.LLM)
        );

        LlmConfig.LLM_USE_CONTEXT.set(false);
        assertNull(MessageTranslationContextBuilder.buildInputReplyContext("Dev Chat", "Hello", TranslationProviderId.LLM));
    }

    @Test
    public void plannerDetectsPostEditStalenessLanguageChangeAndSummaryNeeds() {
        TLRPC.TL_message msg = new TLRPC.TL_message();
        msg.message = "Hello original";
        msg.edit_date = 100;
        msg.translatedToLanguage = "zh-cn";
        msg.translatedText = new TLRPC.TL_textWithEntities();
        msg.translatedText.text = "你好原文";

        MessageTranslationPlanner.MessageSnapshot snap =
                MessageTranslationPlanner.MessageSnapshot.capture(-100L, 42, msg, false);
        assertTrue(snap.isContentUnchanged(msg));

        // Message edited while translation is in flight -> snapshot detects staleness immediately!
        msg.message = "Hello edited";
        msg.edit_date = 200;
        assertFalse(snap.isContentUnchanged(msg));

        // Target language switch invalidates cached language match.
        RichMessageTranslationCoordinator rich = new RichMessageTranslationCoordinator();
        assertTrue(MessageTranslationPlanner.matchesCachedLanguage(msg, "zh-CN"));
        assertFalse(MessageTranslationPlanner.matchesCachedLanguage(msg, "ja"));
        assertFalse(MessageTranslationPlanner.needsOriginalTranslation(
                msg, false, true, "zh-CN", 1L, TranslationProviderId.GOOGLE, "", true, rich));
        assertTrue(MessageTranslationPlanner.needsOriginalTranslation(
                msg, false, true, "ja", 1L, TranslationProviderId.GOOGLE, "", true, rich));

        // Summary open without matching translated summary language requires summary translation.
        msg.summarizedOpen = true;
        msg.summaryText = new TLRPC.TL_textWithEntities();
        msg.summaryText.text = "Summary text";
        assertTrue(MessageTranslationPlanner.needsSummaryTranslation(msg, true, "zh-CN"));

        msg.translatedSummaryText = new TLRPC.TL_textWithEntities();
        msg.translatedSummaryText.text = "摘要译文";
        msg.translatedSummaryLanguage = "zh-cn";
        assertFalse(MessageTranslationPlanner.needsSummaryTranslation(msg, true, "zh-CN"));
        assertTrue(MessageTranslationPlanner.needsSummaryTranslation(msg, true, "ja"));
    }

    @Test
    public void plannerRichToggleChecksActiveProviderWhenProviderIsExplicit() {
        TLRPC.TL_message richOwner = new TLRPC.TL_message();
        TLGen_RichMessage rich = new TLGen_RichMessage();
        TL_iv.pageBlockParagraph para = new TL_iv.pageBlockParagraph();
        TL_iv.textPlain plain = new TL_iv.textPlain();
        plain.text = "Rich body";
        para.text = plain;
        rich.blocks.add(para);
        richOwner.rich_message = rich;
        richOwner.translated = true;
        richOwner.translatedToLanguage = "zh-cn";

        RichMessageTranslationCoordinator coordinator = new RichMessageTranslationCoordinator();
        coordinator.putCachedTranslation(rich, 100L, TranslationProviderId.GOOGLE, "", true, "zh-cn", "Rich body", "富文本正文");
        coordinator.setActiveSelection(rich, 100L, TranslationProviderId.GOOGLE, "");

        assertTrue(MessageTranslationPlanner.isAlreadyTranslatedForToggle(
                richOwner, true, true, TranslationProviderId.GOOGLE, coordinator));
        assertTrue(MessageTranslationPlanner.isAlreadyTranslatedForToggle(
                richOwner, true, false, TranslationProviderId.GOOGLE, coordinator));
        assertFalse("Explicitly requesting a different provider must re-translate rather than hide",
                MessageTranslationPlanner.isAlreadyTranslatedForToggle(
                        richOwner, true, false, TranslationProviderId.DEEPL, coordinator));
    }
}
