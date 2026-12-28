package io.github.chiyomeow.chiyogram.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.util.ArrayList;

import io.github.chiyomeow.chiyogram.utils.text.TextSpacingUtils;

/**
 * Pure-JVM tests for migrated {@code FileUtils}, {@code JsonUtils}, and {@code TextSpacingUtils}.
 */
public class UtilsTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void fileUtilsCreatesReadsWritesAndDeletesRecursivelyWithFilter() throws Exception {
        File nested = new File(tempFolder.getRoot(), "a/b/c.txt");
        FileUtils.writeUtf8String("hello 你好", nested);
        assertTrue(nested.isFile());
        assertEquals("hello 你好", FileUtils.readUtf8String(nested));

        // Filtered delete skips non-matching files.
        FileUtils.delete(nested, f -> false);
        assertTrue(nested.exists());

        File topDir = new File(tempFolder.getRoot(), "a");
        assertTrue(FileUtils.deleteDirectory(topDir));
        assertFalse(topDir.exists());
    }

    @Test
    public void jsonUtilsParsesLenientJsonObjects() {
        JsonObject obj = JsonUtils.toJsonObject("{ /* comment */ key: 'value', num: 42 }");
        assertEquals("value", obj.get("key").getAsString());
        assertEquals(42, obj.get("num").getAsInt());
    }

    @Test
    public void textSpacingUtilsAppliesPanguSkipsCommandsAndShiftsEntities() {
        assertFalse(TextSpacingUtils.canUsePangu("/start测试"));
        assertTrue(TextSpacingUtils.canUsePangu("你好World"));
        assertFalse(TextSpacingUtils.canUsePangu("你好 World"));

        // Slash command is never modified.
        TextSpacingUtils.SpacedText cmd = TextSpacingUtils.spacingText("/cmd测试", null);
        assertEquals("/cmd测试", cmd.text());

        // Entity spanning "World" in "你好World!" shifts right by 1 when space is inserted before 'W'.
        TLRPC.TL_messageEntityBold bold = new TLRPC.TL_messageEntityBold();
        bold.offset = 2;
        bold.length = 5;
        ArrayList<TLRPC.MessageEntity> entities = new ArrayList<>();
        entities.add(bold);

        TextSpacingUtils.SpacedText spaced = TextSpacingUtils.spacingText("你好World!", entities);
        assertEquals("你好\u2009World!", spaced.text());
        assertEquals(3, bold.offset);
        assertEquals(5, bold.length);
    }

    @Test
    public void textSpacingUtilsEllipsisTruncatesLongStrings() {
        assertEquals("short", TextSpacingUtils.ellipsis("short", 10));
        assertEquals("abcdefg...", TextSpacingUtils.ellipsis("abcdefghjkmnopq", 10));
        // Narrow glyphs ('i', 'l') add ceil(2 / 2.0) = 1 extra character budget.
        assertEquals("abcdefgh...", TextSpacingUtils.ellipsis("abcdefghijklmno", 10));
    }
}
