package io.github.chiyomeow.chiyogram.features.appearance;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.appearance.emoji.EmojiConfig;
import io.github.chiyomeow.chiyogram.features.appearance.emoji.EmojiPackStorage;
import io.github.chiyomeow.chiyogram.utils.FileUtils;

/**
 * Pure-JVM tests for {@link EmojiConfig} (dual-store preservation & toggle linkage) and
 * {@link EmojiPackStorage} (path traversal defense, transactional cleanup, cache sizing, and
 * legacy pack-ID resolution).
 */
public class EmojiPackStorageAndConfigTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private Map<String, ConfigStores.InMemoryConfigStore> stores;

    @Before
    public void setUp() {
        stores = new HashMap<>();
        ConfigRegistry.clearForTesting();
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        EmojiConfig.registerAll();
    }

    @After
    public void tearDown() {
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void emojiConfigPreservesBothPhysicalStoresAndLinksManualSelection() {
        assertEquals(ConfigStores.STORE_MAIN, EmojiConfig.USE_SYSTEM_EMOJI.getStoreName());
        assertEquals("EmojiUseDefault", EmojiConfig.USE_SYSTEM_EMOJI.getKey());
        assertEquals(BackupPolicy.NORMAL, EmojiConfig.USE_SYSTEM_EMOJI.getBackupPolicy());

        assertEquals(ConfigStores.STORE_EMOJI_PACKS, EmojiConfig.EMOJI_PACK.getStoreName());
        assertEquals("emoji_pack", EmojiConfig.EMOJI_PACK.getKey());
        assertEquals(BackupPolicy.DEVICE_ONLY, EmojiConfig.EMOJI_PACK.getBackupPolicy());
        assertFalse(ConfigRegistry.isStoreAllowedForBackupImport(ConfigStores.STORE_EMOJI_PACKS));

        EmojiConfig.setUseSystemEmoji(true);
        assertTrue(EmojiConfig.isUseSystemEmoji());
        assertTrue(stores.get(ConfigStores.STORE_MAIN).getBoolean("EmojiUseDefault", false));

        // Non-manual update keeps system-emoji toggle untouched.
        EmojiConfig.selectEmojiPack("Twemoji", false);
        assertTrue(EmojiConfig.isUseSystemEmoji());
        assertEquals("Twemoji", stores.get(ConfigStores.STORE_EMOJI_PACKS).getString("emoji_pack", ""));

        // Manual pack selection disables system emoji so the chosen pack takes effect.
        EmojiConfig.selectEmojiPack("NotoColor", true);
        assertFalse(EmojiConfig.isUseSystemEmoji());
        assertEquals("NotoColor", EmojiConfig.getSelectedPackIdRaw());
    }

    @Test
    public void pathSanitizationPreventsTraversalAndDelimiterCollisions() throws Exception {
        File root = tempFolder.newFolder("emojis");

        String evil = "../../etc/passwd_v1";
        File safeDir = EmojiPackStorage.resolveSafePackDir(root, evil, "abc123def456");
        assertEquals(root.getCanonicalPath(), safeDir.getParentFile().getCanonicalPath());
        assertFalse(safeDir.getName().contains(".."));
        assertFalse(safeDir.getName().contains("/"));
        assertFalse(safeDir.getName().contains("\\"));
        assertTrue(safeDir.getName().endsWith("_vabc123def456"));
        assertEquals("EmojiFont", EmojiPackStorage.sanitizeFontName("...///\\\\"));
    }

    @Test
    public void transactionalInstallCleansUpOrphanDirectoryOnFailureAndDeduplicatesOnSuccess() throws Exception {
        File root = tempFolder.newFolder("emojis");

        try {
            EmojiPackStorage.installPackTransactionally(root, "BrokenFont", "deadbeef", true,
                    (packDir, fontFile, previewFile) -> {
                        FileUtils.writeUtf8String("corrupt", fontFile);
                        throw new IOException("Invalid font");
                    });
            fail("Expected IOException");
        } catch (IOException expected) {
            // Orphan directory must be cleaned up.
            assertTrue(EmojiPackStorage.listPackDirectories(root).isEmpty());
        }

        EmojiPackStorage.PackDescriptor first = EmojiPackStorage.installPackTransactionally(
                root, "Blobmoji", "0123456789abcdef", true,
                (packDir, fontFile, previewFile) -> {
                    FileUtils.writeUtf8String("ttf-bytes", fontFile);
                    FileUtils.writeUtf8String("png-bytes", previewFile);
                });
        assertNotNull(first);
        assertEquals("Blobmoji", first.packName());
        assertEquals("Blobmoji_v0123456789abcdef", first.packId());
        assertTrue(new File(first.fileLocation()).isFile());
        assertTrue(new File(first.previewLocation()).isFile());

        // Duplicate MD5 returns null when skipIfInstalled=true, descriptor when false.
        assertNull(EmojiPackStorage.installPackTransactionally(
                root, "Blobmoji", "0123456789abcdef", true,
                (d, f, p) -> fail("Should not re-install duplicate pack")));
        EmojiPackStorage.PackDescriptor existing = EmojiPackStorage.installPackTransactionally(
                root, "Blobmoji", "0123456789abcdef", false,
                (d, f, p) -> fail("Should not re-install duplicate pack"));
        assertNotNull(existing);
        assertEquals("Blobmoji_v0123456789abcdef", existing.packId());
    }

    @Test
    public void sameNameEmojiPacksWithDifferentContentReceiveDistinctStablePackIds() throws Exception {
        File root = tempFolder.newFolder("emojis_same_name");

        EmojiPackStorage.PackDescriptor packA = EmojiPackStorage.installPackTransactionally(
                root, "Custom Emoji", "1111111111111111", true,
                (dir, font, preview) -> {
                    FileUtils.writeUtf8String("font-a", font);
                    FileUtils.writeUtf8String("preview-a", preview);
                });
        EmojiPackStorage.PackDescriptor packB = EmojiPackStorage.installPackTransactionally(
                root, "Custom Emoji", "2222222222222222", true,
                (dir, font, preview) -> {
                    FileUtils.writeUtf8String("font-b", font);
                    FileUtils.writeUtf8String("preview-b", preview);
                });

        assertNotNull(packA);
        assertNotNull(packB);
        assertEquals("Custom Emoji", packA.packName());
        assertEquals("Custom Emoji", packB.packName());
        assertNotEquals("Distinct content packs with same display name must have unique packIds",
                packA.packId(), packB.packId());
        assertNotEquals(packA.fileLocation(), packB.fileLocation());

        List<EmojiPackStorage.PackDescriptor> loaded = EmojiPackStorage.loadValidCustomPacks(root);
        assertEquals(2, loaded.size());
        assertNotEquals(loaded.get(0).packId(), loaded.get(1).packId());

        // Exact selection resolves unambiguously to the chosen pack ID.
        assertEquals(packA.packId(), EmojiPackStorage.resolveInstalledPackId(root, packA.packId()));
        assertEquals(packB.packId(), EmojiPackStorage.resolveInstalledPackId(root, packB.packId()));
    }

    @Test
    public void resolvesLegacyNameAndHashIdsAndDeletesOnlyUnusedInvalidCacheDirectories() throws Exception {
        File root = tempFolder.newFolder("emojis");

        // Valid custom pack
        EmojiPackStorage.installPackTransactionally(
                root, "Fluent", "aabbcc", true,
                (packDir, fontFile, previewFile) -> {
                    FileUtils.writeUtf8String("font", fontFile);
                    FileUtils.writeUtf8String("preview", previewFile);
                });

        // Legacy/stale incomplete cache directory (no preview.png)
        File staleDir = new File(root, "OldDownload_v999");
        assertTrue(staleDir.mkdirs());
        FileUtils.writeUtf8String("1234567890", new File(staleDir, "partial.tmp"));

        String expectedStableId = "Fluent_vaabbcc";
        assertEquals(expectedStableId, EmojiPackStorage.resolveInstalledPackId(root, expectedStableId));
        assertEquals(expectedStableId, EmojiPackStorage.resolveInstalledPackId(root, "aabbcc"));
        assertEquals(expectedStableId, EmojiPackStorage.resolveInstalledPackId(root, "Fluent"));
        assertEquals(EmojiConfig.DEFAULT_PACK_ID, EmojiPackStorage.resolveInstalledPackId(root, "Flu"));
        assertEquals(EmojiConfig.DEFAULT_PACK_ID, EmojiPackStorage.resolveInstalledPackId(root, "MissingPack"));

        assertEquals(10L, EmojiPackStorage.calculateUnusedCacheSize(root, expectedStableId));
        EmojiPackStorage.deleteUnusedCache(root, expectedStableId);
        assertFalse(staleDir.exists());

        List<EmojiPackStorage.PackDescriptor> remaining = EmojiPackStorage.loadValidCustomPacks(root);
        assertEquals(1, remaining.size());
        assertEquals(expectedStableId, remaining.get(0).packId());
        assertEquals("Fluent", remaining.get(0).packName());
    }
}
