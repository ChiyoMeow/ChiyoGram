package io.github.chiyomeow.chiyogram.features.media.download;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Security policy and preference keys blocking automatic download of executable and archive files.
 */
public final class DownloadFilterPolicy {

    public static final String KEY_WIN32_EXECUTABLE_FILES = "Win32ExecutableFiles";
    public static final String KEY_ARCHIVE_FILES = "ArchiveFiles";

    public static final ConfigKey.BooleanKey DISABLE_AUTO_DOWNLOAD_WIN32_EXECUTABLE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_WIN32_EXECUTABLE_FILES,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_AUTO_DOWNLOAD_ARCHIVE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_ARCHIVE_FILES,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    private static final Set<String> WIN32_EXECUTABLE_EXTENSIONS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "cmd", "bat", "com", "exe", "lnk", "msi", "ps1", "reg", "vb", "vbe", "vbs", "vbscript"
    )));

    private static final Set<String> ARCHIVE_EXTENSIONS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "apk", "zip", "7z", "tar", "gz", "zst", "iso", "xz", "lha", "lzh"
    )));

    private DownloadFilterPolicy() {
    }

    public static void registerAll() {
        ConfigRegistry.register(DISABLE_AUTO_DOWNLOAD_WIN32_EXECUTABLE);
        ConfigRegistry.register(DISABLE_AUTO_DOWNLOAD_ARCHIVE);
    }

    public static boolean isAutoDownloadDisabledFor(String documentName) {
        return isAutoDownloadDisabledFor(
                documentName,
                DISABLE_AUTO_DOWNLOAD_WIN32_EXECUTABLE.get(),
                DISABLE_AUTO_DOWNLOAD_ARCHIVE.get()
        );
    }

    public static boolean isAutoDownloadDisabledFor(
            String documentName,
            boolean blockWin32Executables,
            boolean blockArchives
    ) {
        if (documentName == null || documentName.isEmpty()) {
            return false;
        }
        int dotIndex = documentName.lastIndexOf('.');
        if (dotIndex < 0 || dotIndex >= documentName.length() - 1) {
            return false;
        }
        String extension = documentName.substring(dotIndex + 1).toLowerCase(Locale.ROOT);
        boolean isExecutable = blockWin32Executables && WIN32_EXECUTABLE_EXTENSIONS.contains(extension);
        boolean isArchive = blockArchives && ARCHIVE_EXTENSIONS.contains(extension);
        return isExecutable || isArchive;
    }
}
