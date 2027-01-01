package io.github.chiyomeow.chiyogram.ui.sheets;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * Verifies {@link BottomSheetBuilder} LTR vs RTL action-bar mirroring so leading (Cancel)
 * and trailing (Confirm) button groups always occupy opposite sides with zero overlap.
 */
public class BottomSheetBuilderTest {

    @Test
    public void actionBarMirrorsLeadingAndTrailingGroupsBetweenLtrAndRtl() {
        assertEquals(
                BottomSheetBuilder.ActionBarOrder.LEADING_LEFT_TRAILING_RIGHT,
                BottomSheetBuilder.resolveActionBarOrder(false)
        );
        assertEquals(
                BottomSheetBuilder.ActionBarOrder.TRAILING_LEFT_LEADING_RIGHT,
                BottomSheetBuilder.resolveActionBarOrder(true)
        );
    }

    @Test
    public void buttonInsertionOrderAppendsInLtrAndPrependsInRtl() {
        assertEquals(0, BottomSheetBuilder.resolveButtonInsertIndex(0, false));
        assertEquals(1, BottomSheetBuilder.resolveButtonInsertIndex(1, false));
        assertEquals(2, BottomSheetBuilder.resolveButtonInsertIndex(2, false));

        assertEquals(0, BottomSheetBuilder.resolveButtonInsertIndex(0, true));
        assertEquals(0, BottomSheetBuilder.resolveButtonInsertIndex(1, true));
        assertEquals(0, BottomSheetBuilder.resolveButtonInsertIndex(2, true));
    }
}
