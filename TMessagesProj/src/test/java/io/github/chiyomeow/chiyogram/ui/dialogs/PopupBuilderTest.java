package io.github.chiyomeow.chiyogram.ui.dialogs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class PopupBuilderTest {

    @Test
    public void collectNonNullEntriesSkipsNullsWhilePreservingOriginalIndices() {
        List<PopupBuilder.Entry> entries = PopupBuilder.collectNonNullEntries(
                Arrays.asList("First", null, "Third", null, "Fifth")
        );

        assertEquals(3, entries.size());
        assertEquals(0, entries.get(0).index);
        assertEquals("First", entries.get(0).text);
        assertEquals(2, entries.get(1).index);
        assertEquals("Third", entries.get(1).text);
        assertEquals(4, entries.get(2).index);
        assertEquals("Fifth", entries.get(2).text);

        assertTrue(PopupBuilder.collectNonNullEntries(null).isEmpty());
        assertTrue(PopupBuilder.collectNonNullEntries(Collections.emptyList()).isEmpty());
    }
}
