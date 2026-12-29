package io.github.chiyomeow.chiyogram.features.messages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

import io.github.chiyomeow.chiyogram.settings.components.chat.StickerSizeControlView;
import io.github.chiyomeow.chiyogram.settings.components.chat.StickerSizePreviewView;

/**
 * Unit tests for Step 07 of Phase 5C.1: shared {@link MessageTimeHintFormatter} entry building
 * and sticker-size slider / preview threshold calculations.
 */
public class MessageTimeHintAndStickerPreviewTest {

    @Test
    public void timeHintFormatterBuildsSentEditedAndForwardedEntriesInExactOrder() {
        // Sent only
        List<MessageTimeHintFormatter.TimeHintEntry> sentOnly =
                MessageTimeHintFormatter.buildEntries(1700000100, 0, 0, ts -> "T:" + ts);
        assertEquals(1, sentOnly.size());
        assertEquals(MessageTimeHintFormatter.EntryType.SENT, sentOnly.get(0).type());
        assertEquals("T:1700000100", sentOnly.get(0).formattedText());

        // Sent + edited
        List<MessageTimeHintFormatter.TimeHintEntry> sentEdited =
                MessageTimeHintFormatter.buildEntries(1700000100, 1700000200, 0, ts -> "T:" + ts);
        assertEquals(2, sentEdited.size());
        assertEquals(MessageTimeHintFormatter.EntryType.SENT, sentEdited.get(0).type());
        assertEquals(MessageTimeHintFormatter.EntryType.EDITED, sentEdited.get(1).type());
        assertEquals("T:1700000200", sentEdited.get(1).formattedText());

        // Sent + forwarded
        List<MessageTimeHintFormatter.TimeHintEntry> sentForwarded =
                MessageTimeHintFormatter.buildEntries(1700000100, 0, 1699999000, ts -> "T:" + ts);
        assertEquals(2, sentForwarded.size());
        assertEquals(MessageTimeHintFormatter.EntryType.SENT, sentForwarded.get(0).type());
        assertEquals(MessageTimeHintFormatter.EntryType.FORWARDED, sentForwarded.get(1).type());
        assertEquals("T:1699999000", sentForwarded.get(1).formattedText());

        // Sent + edited + forwarded
        List<MessageTimeHintFormatter.TimeHintEntry> allThree =
                MessageTimeHintFormatter.buildEntries(1700000100, 1700000200, 1699999000, ts -> "T:" + ts);
        assertEquals(3, allThree.size());
        assertEquals(MessageTimeHintFormatter.EntryType.SENT, allThree.get(0).type());
        assertEquals(MessageTimeHintFormatter.EntryType.EDITED, allThree.get(1).type());
        assertEquals(MessageTimeHintFormatter.EntryType.FORWARDED, allThree.get(2).type());
    }

    @Test
    public void stickerPreviewTextThresholdAndFractionalSliderMathMatchLegacySpec() {
        // Threshold around 9: strictly < 9 uses small sticker message, >= 9 uses big sticker message.
        assertTrue(StickerSizePreviewView.isSmallStickerPreviewSize(2.0f));
        assertTrue(StickerSizePreviewView.isSmallStickerPreviewSize(8.99f));
        assertFalse(StickerSizePreviewView.isSmallStickerPreviewSize(9.0f));
        assertFalse(StickerSizePreviewView.isSmallStickerPreviewSize(14.0f));
        assertFalse(StickerSizePreviewView.isSmallStickerPreviewSize(20.0f));
        assertFalse(StickerSizePreviewView.isSmallStickerPreviewSize(Float.NaN));

        // Linear mapping between progress [0..1] and sticker size [2..20] preserves decimals.
        assertEquals(0.0f, StickerSizeControlView.sizeToProgress(2.0f), 0.0001f);
        assertEquals(1.0f, StickerSizeControlView.sizeToProgress(20.0f), 0.0001f);
        assertEquals(12.0f / 18.0f, StickerSizeControlView.sizeToProgress(14.0f), 0.0001f);

        float fractionalSize = 11.25f;
        float progress = StickerSizeControlView.sizeToProgress(fractionalSize);
        assertEquals(fractionalSize, StickerSizeControlView.progressToSize(progress), 0.0001f);

        // Out-of-bounds progress clamps cleanly.
        assertEquals(2.0f, StickerSizeControlView.progressToSize(-0.5f), 0.0001f);
        assertEquals(20.0f, StickerSizeControlView.progressToSize(1.5f), 0.0001f);
        assertEquals(2.0f, StickerSizeControlView.progressToSize(Float.NaN), 0.0001f);
    }
}
