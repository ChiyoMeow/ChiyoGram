package io.github.chiyomeow.chiyogram.features.translator.messages;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_iv;
import org.telegram.tlgen.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;

import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.formatting.TranslationDisplayPolicy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure-JVM tests for Step 11a: {@link TranslationDisplayPolicy#shouldSkipTranslation},
 * {@link RichMessageTextCollector}, and {@link RichMessageTranslationCoordinator}.
 */
public class RichMessageTranslationCoordinatorTest {

    @Test
    public void shouldSkipTranslationMatchesLegacyRulesWithoutAndroidDependencies() {
        assertTrue(TranslationDisplayPolicy.shouldSkipTranslation(null));
        assertTrue(TranslationDisplayPolicy.shouldSkipTranslation(""));
        assertTrue(TranslationDisplayPolicy.shouldSkipTranslation("   \n\t  "));
        assertTrue(TranslationDisplayPolicy.shouldSkipTranslation("@chiyo #news /start https://example.com http://a.b ftp://c.d"));
        assertFalse(TranslationDisplayPolicy.shouldSkipTranslation("@chiyo hello"));
        assertFalse(TranslationDisplayPolicy.shouldSkipTranslation("http"));
        assertTrue(TranslationDisplayPolicy.shouldSkipTranslation("ftp://"));
        assertFalse(TranslationDisplayPolicy.shouldSkipTranslation("ftp:"));
        assertFalse(TranslationDisplayPolicy.shouldSkipTranslation("你好世界"));
    }

    @Test
    public void richMessageTextCollectorExtractsTranslatableBlocksAndSkipsPreformattedAndMentions() {
        TLGen_RichMessage rich = new TLGen_RichMessage();

        // 1) Paragraph with mixed plain + mention + bold plain
        TL_iv.pageBlockParagraph p = new TL_iv.pageBlockParagraph();
        TL_iv.textConcat concat = new TL_iv.textConcat();
        TL_iv.textPlain t1 = new TL_iv.textPlain();
        t1.text = "Hello";
        TL_iv.textMention mention = new TL_iv.textMention();
        mention.text = t1;
        TL_iv.textPlain t2 = new TL_iv.textPlain();
        t2.text = "World";
        TL_iv.textBold bold = new TL_iv.textBold();
        bold.text = t2;
        concat.texts.add(t1);
        concat.texts.add(mention);
        concat.texts.add(bold);
        p.text = concat;
        rich.blocks.add(p);

        // 2) Preformatted block -> MUST be skipped
        TL_iv.pageBlockPreformatted code = new TL_iv.pageBlockPreformatted();
        TL_iv.textPlain codeText = new TL_iv.textPlain();
        codeText.text = "int x = 42;";
        code.text = codeText;
        rich.blocks.add(code);

        // 3) Table with title and cell
        TL_iv.pageBlockTable table = new TL_iv.pageBlockTable();
        TL_iv.textPlain title = new TL_iv.textPlain();
        title.text = "Summary";
        table.title = title;
        TLGen_PageTableRow row = new TLGen_PageTableRow();
        TLGen_PageTableCell cell = new TLGen_PageTableCell();
        TL_iv.textPlain cellText = new TL_iv.textPlain();
        cellText.text = "Value";
        cell.text = cellText;
        row.cells.add(cell);
        table.rows.add(row);
        rich.blocks.add(table);

        // 4) List item
        TL_iv.pageBlockList list = new TL_iv.pageBlockList();
        TLGen_PageListItem_pageListItemText item = new TLGen_PageListItem_pageListItemText();
        TL_iv.textPlain itemText = new TL_iv.textPlain();
        itemText.text = "Bullet";
        item.text = itemText;
        list.items.add(item);
        rich.blocks.add(list);

        LinkedHashSet<String> collected = RichMessageTextCollector.collectPlainTexts(rich);
        assertEquals(Arrays.asList("Hello", "World", "Summary", "Value", "Bullet"), new ArrayList<>(collected));
    }

    @Test
    public void coordinatorTracksAccountScopedActiveSelectionAndClearsOnHide() {
        RichMessageTranslationCoordinator coordinator = new RichMessageTranslationCoordinator();
        TLGen_RichMessage rich = new TLGen_RichMessage();
        TL_iv.pageBlockParagraph p = new TL_iv.pageBlockParagraph();
        TL_iv.textPlain t = new TL_iv.textPlain();
        t.text = "Hello";
        p.text = t;
        rich.blocks.add(p);

        TLRPC.TL_message msg = new TLRPC.TL_message();
        msg.rich_message = rich;
        msg.translated = true;
        msg.translatedToLanguage = "zh-cn";

        long scopeAcc0 = RichMessageTranslationCoordinator.resolveAccountScopeId(0, 1001L);
        long scopeAcc1 = RichMessageTranslationCoordinator.resolveAccountScopeId(1, 2002L);
        assertEquals(1001L, scopeAcc0);
        assertEquals(-3L, RichMessageTranslationCoordinator.resolveAccountScopeId(2, 0L));

        coordinator.putCachedTranslation(rich, scopeAcc0, TranslationProviderId.GOOGLE, "", true, "zh-CN", "Hello", "你好");
        coordinator.setActiveSelection(rich, scopeAcc0, TranslationProviderId.GOOGLE, "");

        assertTrue(RichMessageTranslationCoordinator.isTranslated(msg));
        assertTrue(coordinator.hasActiveTranslation(msg));
        assertTrue(coordinator.hasFullCache(rich, scopeAcc0, TranslationProviderId.GOOGLE, "", true, "zh-cn"));
        assertFalse(coordinator.hasFullCache(rich, scopeAcc1, TranslationProviderId.GOOGLE, "", true, "zh-cn"));
        assertTrue(coordinator.matchesActiveSelection(rich, scopeAcc0, TranslationProviderId.GOOGLE, ""));
        assertNotNull(coordinator.getCachedTranslation(rich, scopeAcc0, TranslationProviderId.GOOGLE, "", true, "zh-CN", "Hello"));

        coordinator.clearActiveProvider(rich);
        assertFalse(coordinator.hasActiveTranslation(msg));
        assertNull(coordinator.getCachedTranslation(rich, scopeAcc1, TranslationProviderId.GOOGLE, "", true, "zh-CN", "Hello"));
    }
}
