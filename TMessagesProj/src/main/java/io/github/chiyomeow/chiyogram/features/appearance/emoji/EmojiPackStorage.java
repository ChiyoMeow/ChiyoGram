package io.github.chiyomeow.chiyogram.features.appearance.emoji;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import io.github.chiyomeow.chiyogram.utils.FileUtils;

/**
 * Pure-Java filesystem layout, path-safety, and cache management for custom emoji packs.
 *
 * <p>Preserves the exact on-disk directory structure {@code <root>/<packName>_v<md5>/}
 * containing {@code <packName>.ttf} and {@code preview.png}, while defending against
 * untrusted TTF font names attempting path traversal or leaving partial directories on failure.
 */
public final class EmojiPackStorage {

    public static final String VERSION_SEPARATOR = "_v";
    public static final String PREVIEW_FILE_NAME = "preview.png";
    private static final String FALLBACK_FONT_NAME = "EmojiFont";
    private static final int MAX_PACK_NAME_LENGTH = 80;

    public record PackDescriptor(
            String packName,
            String packId,
            String fileLocation,
            String previewLocation,
            long fileSize
    ) {
    }

    @FunctionalInterface
    public interface InstallStep {
        void writePackContents(File packDir, File targetFontFile, File targetPreviewFile) throws IOException;
    }

    private EmojiPackStorage() {
    }

    /**
     * Sanitizes an untrusted font or file name so it can safely be used as a single path segment
     * inside the emoji packs directory without traversal or {@code _v} version-delimiter collisions.
     */
    public static String sanitizeFontName(@Nullable String rawName) {
        if (rawName == null) {
            return FALLBACK_FONT_NAME;
        }
        StringBuilder cleaned = new StringBuilder();
        for (int i = 0; i < rawName.length(); i++) {
            char c = rawName.charAt(i);
            if (c < 0x20 || c == 0x7F || c == '/' || c == '\\' || c == ':'
                    || c == '*' || c == '?' || c == '"' || c == '<' || c == '>' || c == '|') {
                cleaned.append('_');
            } else {
                cleaned.append(c);
            }
        }
        String result = cleaned.toString().trim();
        while (result.contains("..")) {
            result = result.replace("..", "_");
        }
        while (result.startsWith(".") || result.startsWith("_")) {
            result = result.substring(1).trim();
        }
        while (result.endsWith(".")) {
            result = result.substring(0, result.length() - 1).trim();
        }
        // Prevent embedded "_v" from breaking lastIndexOf("_v") pack-name recovery on reload.
        if (result.contains(VERSION_SEPARATOR)) {
            result = result.replace(VERSION_SEPARATOR, "_V");
        }
        if (result.length() > MAX_PACK_NAME_LENGTH) {
            result = result.substring(0, MAX_PACK_NAME_LENGTH).trim();
        }
        return result.isEmpty() ? FALLBACK_FONT_NAME : result;
    }

    public static String stripFileExtension(@Nullable String fileName) {
        if (fileName == null || fileName.isEmpty()) {
            return FALLBACK_FONT_NAME;
        }
        int dotIndex = fileName.lastIndexOf('.');
        return dotIndex > 0 ? fileName.substring(0, dotIndex) : fileName;
    }

    /**
     * Computes a safe, canonicalized pack directory guaranteed to be a direct child of {@code rootDir}.
     */
    public static File resolveSafePackDir(File rootDir, @Nullable String rawPackName, String md5Hex) throws IOException {
        if (rootDir == null) {
            throw new IOException("Emoji root directory is null");
        }
        String safeName = sanitizeFontName(rawPackName);
        String safeHash = sanitizeHash(md5Hex);
        File candidate = new File(rootDir, safeName + VERSION_SEPARATOR + safeHash);
        String rootCanonical = rootDir.getCanonicalPath();
        String candidateCanonical = candidate.getCanonicalPath();
        String expectedPrefix = rootCanonical.endsWith(File.separator)
                ? rootCanonical
                : rootCanonical + File.separator;
        if (!candidateCanonical.startsWith(expectedPrefix)
                || !Objects.equals(candidate.getParentFile().getCanonicalPath(), rootCanonical)) {
            throw new IOException("Unsafe emoji pack destination outside root directory");
        }
        return candidate;
    }

    public static String computeMd5Hex(File file) throws IOException, NoSuchAlgorithmException {
        MessageDigest md = MessageDigest.getInstance("MD5");
        try (FileInputStream inputStream = new FileInputStream(file)) {
            byte[] buffer = new byte[4 * 1024];
            int read;
            while ((read = inputStream.read(buffer)) != -1) {
                md.update(buffer, 0, read);
            }
        }
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(Integer.toString((b & 0xff) + 0x100, 16).substring(1));
        }
        return sb.toString();
    }

    public static List<File> listPackDirectories(@Nullable File rootDir) {
        List<File> dirs = new ArrayList<>();
        if (rootDir == null || !rootDir.isDirectory()) {
            return dirs;
        }
        File[] files = rootDir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file != null && file.isDirectory()) {
                    dirs.add(file);
                }
            }
        }
        return dirs;
    }

    public static boolean isValidCustomPack(@Nullable File packDir) {
        if (packDir == null || !packDir.isDirectory()) {
            return false;
        }
        String dirName = packDir.getName();
        int versionIdx = dirName.lastIndexOf(VERSION_SEPARATOR);
        if (versionIdx <= 0) {
            return false;
        }
        String packName = dirName.substring(0, versionIdx);
        return new File(packDir, packName + ".ttf").isFile()
                && new File(packDir, PREVIEW_FILE_NAME).isFile();
    }

    public static PackDescriptor describePackDir(File packDir) {
        String dirName = packDir.getName();
        int versionIdx = dirName.lastIndexOf(VERSION_SEPARATOR);
        String packName = versionIdx <= 0 ? dirName : dirName.substring(0, versionIdx);
        File fontFile = new File(packDir, packName + ".ttf");
        File previewFile = new File(packDir, PREVIEW_FILE_NAME);
        return new PackDescriptor(
                packName,
                dirName,
                fontFile.getAbsolutePath(),
                previewFile.getAbsolutePath(),
                fontFile.length()
        );
    }

    public static List<PackDescriptor> loadValidCustomPacks(@Nullable File rootDir) {
        List<File> validDirs = new ArrayList<>();
        for (File dir : listPackDirectories(rootDir)) {
            if (isValidCustomPack(dir)) {
                validDirs.add(dir);
            }
        }
        validDirs.sort(Comparator.comparingLong(File::lastModified));
        List<PackDescriptor> result = new ArrayList<>(validDirs.size());
        for (File dir : validDirs) {
            result.add(describePackDir(dir));
        }
        return result;
    }

    @Nullable
    public static File findInstalledPackByMd5(@Nullable File rootDir, String md5Hex) {
        String suffix = VERSION_SEPARATOR + sanitizeHash(md5Hex);
        for (File dir : listPackDirectories(rootDir)) {
            if (isValidCustomPack(dir) && dir.getName().endsWith(suffix)) {
                return dir;
            }
        }
        return null;
    }

    /**
     * Resolves a configured pack ID against installed directories on disk.
     *
     * <p>Prefers an exact match on the content-addressed {@link PackDescriptor#packId()}
     * ({@code <safeName>_v<md5>}), then falls back to legacy pack-name or hash-suffix IDs for
     * seamless migration. Returns {@link EmojiConfig#DEFAULT_PACK_ID} when no matching pack exists.
     */
    public static String resolveInstalledPackId(@Nullable File rootDir, @Nullable String configuredPackId) {
        if (configuredPackId == null || configuredPackId.isEmpty()
                || EmojiConfig.DEFAULT_PACK_ID.equals(configuredPackId)) {
            return EmojiConfig.DEFAULT_PACK_ID;
        }
        List<PackDescriptor> packs = loadValidCustomPacks(rootDir);
        for (PackDescriptor pack : packs) {
            if (Objects.equals(pack.packId(), configuredPackId)) {
                return pack.packId();
            }
        }
        // Legacy migration fallback: match former name-only ID or hash-only ID on delimiter boundaries.
        String legacyPrefix = configuredPackId + VERSION_SEPARATOR;
        String legacyHashSuffix = VERSION_SEPARATOR + sanitizeHash(configuredPackId);
        for (PackDescriptor pack : packs) {
            String dirId = pack.packId();
            if (Objects.equals(pack.packName(), configuredPackId)
                    || dirId.startsWith(legacyPrefix)
                    || dirId.endsWith(legacyHashSuffix)) {
                return dirId;
            }
        }
        return EmojiConfig.DEFAULT_PACK_ID;
    }

    /**
     * Installs a pack transactionally into a sanitized child directory under {@code rootDir}.
     * If {@code step} throws (e.g., corrupted font file or preview rendering failure), the newly
     * created pack directory is deleted so no orphaned files remain on disk.
     */
    @Nullable
    public static PackDescriptor installPackTransactionally(
            File rootDir,
            @Nullable String rawPackName,
            String md5Hex,
            boolean skipIfInstalled,
            InstallStep step
    ) throws IOException {
        File existing = findInstalledPackByMd5(rootDir, md5Hex);
        if (existing != null) {
            return skipIfInstalled ? null : describePackDir(existing);
        }

        if (!rootDir.exists() && !rootDir.mkdirs() && !rootDir.isDirectory()) {
            throw new IOException("Failed to create emoji root directory: " + rootDir.getAbsolutePath());
        }

        File packDir = resolveSafePackDir(rootDir, rawPackName, md5Hex);
        String safePackName = sanitizeFontName(rawPackName);
        if (!packDir.exists() && !packDir.mkdirs() && !packDir.isDirectory()) {
            throw new IOException("Failed to create emoji pack directory: " + packDir.getAbsolutePath());
        }

        File fontFile = new File(packDir, safePackName + ".ttf");
        File previewFile = new File(packDir, PREVIEW_FILE_NAME);
        try {
            step.writePackContents(packDir, fontFile, previewFile);
            if (!isValidCustomPack(packDir)) {
                throw new IOException("Installed emoji pack is incomplete");
            }
            return describePackDir(packDir);
        } catch (IOException | RuntimeException e) {
            FileUtils.deleteDirectory(packDir);
            throw e;
        }
    }

    public static long calculateUnusedCacheSize(@Nullable File rootDir, @Nullable String currentPackId) {
        long total = 0L;
        for (File dir : findUnusedNonCustomDirectories(rootDir, currentPackId)) {
            total += calculateFolderSize(dir);
        }
        return total;
    }

    public static void deleteUnusedCache(@Nullable File rootDir, @Nullable String currentPackId) {
        for (File dir : findUnusedNonCustomDirectories(rootDir, currentPackId)) {
            FileUtils.deleteDirectory(dir);
        }
    }

    public static boolean deletePackDirectory(@Nullable File packDir) {
        return packDir != null && FileUtils.deleteDirectory(packDir);
    }

    private static List<File> findUnusedNonCustomDirectories(@Nullable File rootDir, @Nullable String currentPackId) {
        String current = (currentPackId == null || currentPackId.isEmpty())
                ? EmojiConfig.DEFAULT_PACK_ID
                : currentPackId;
        String legacyPrefix = current + VERSION_SEPARATOR;
        String legacySuffix = VERSION_SEPARATOR + sanitizeHash(current);
        List<File> unused = new ArrayList<>();
        for (File dir : listPackDirectories(rootDir)) {
            String dirName = dir.getName();
            boolean matchesCurrent = !EmojiConfig.DEFAULT_PACK_ID.equals(current)
                    && (dirName.equals(current)
                            || dirName.startsWith(legacyPrefix)
                            || dirName.endsWith(legacySuffix));
            if (!matchesCurrent && !isValidCustomPack(dir)) {
                unused.add(dir);
            }
        }
        return unused;
    }

    private static long calculateFolderSize(File directory) {
        long length = 0L;
        File[] files = directory.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isFile()) {
                    length += file.length();
                } else if (file.isDirectory()) {
                    length += calculateFolderSize(file);
                }
            }
        }
        return length;
    }

    private static String sanitizeHash(@Nullable String hash) {
        if (hash == null || hash.isEmpty()) {
            return "0";
        }
        StringBuilder sb = new StringBuilder(hash.length());
        for (int i = 0; i < hash.length(); i++) {
            char c = hash.charAt(i);
            if ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')) {
                sb.append(c);
            }
        }
        return sb.length() == 0 ? "0" : sb.toString();
    }
}
