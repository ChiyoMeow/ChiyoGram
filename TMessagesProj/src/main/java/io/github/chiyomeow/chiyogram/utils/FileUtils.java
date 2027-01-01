package io.github.chiyomeow.chiyogram.utils;

import androidx.annotation.Nullable;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.function.Predicate;

/**
 * Pure-Java file and directory I/O helpers replacing legacy {@code FileUtil.kt}.
 */
public final class FileUtils {

    private FileUtils() {
    }

    public static boolean deleteDirectory(@Nullable File directoryToBeDeleted) {
        if (directoryToBeDeleted == null) {
            return false;
        }
        File[] allContents = directoryToBeDeleted.listFiles();
        if (allContents != null) {
            for (File file : allContents) {
                deleteDirectory(file);
            }
        }
        return directoryToBeDeleted.delete();
    }

    public static void initDir(File dir) {
        File parentDir = dir;
        while (parentDir != null) {
            if (parentDir.isDirectory()) {
                break;
            }
            if (parentDir.isFile()) {
                deleteDirectory(parentDir);
            }
            parentDir = parentDir.getParentFile();
        }
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
    }

    public static void delete(@Nullable File file) {
        delete(file, f -> true);
    }

    public static void delete(@Nullable File file, Predicate<File> filter) {
        if (file == null || filter == null) {
            return;
        }
        try {
            if (filter.test(file)) {
                deleteDirectory(file);
            }
        } catch (Throwable ignore) {
        }
    }

    public static void initFile(File file) {
        File parent = file.getParentFile();
        if (parent != null) {
            initDir(parent);
        }
        if (!file.isFile()) {
            if (file.isDirectory()) {
                deleteDirectory(file);
            }
            if (!file.isFile()) {
                try {
                    if (!file.createNewFile() && !file.isFile()) {
                        throw new IllegalStateException("Unable to create file " + file.getPath());
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException("Unable to create file " + file.getPath(), e);
                }
            }
        }
    }

    public static String readUtf8String(File file) {
        try {
            return Files.readString(file.toPath(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static void writeUtf8String(String text, File save) {
        initFile(save);
        try {
            Files.writeString(save.toPath(), text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static long getDirectorySize(@Nullable File file) {
        if (file == null || !file.exists()) {
            return 0L;
        }
        long size = 0L;
        try {
            if (file.isDirectory()) {
                File[] files = file.listFiles();
                if (files != null) {
                    for (File f : files) {
                        size += getDirectorySize(f);
                    }
                }
            } else {
                size += file.length();
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return size;
    }

    public static boolean hasSameAssetContent(String assetName, @Nullable File file) {
        if (file == null || !file.isFile()) {
            return false;
        }
        try (InputStream assetStream = ApplicationLoader.applicationContext.getAssets().open(assetName);
             InputStream fileStream = new FileInputStream(file)) {
            return contentEquals(assetStream, fileStream);
        } catch (Exception e) {
            FileLog.e(e);
            return false;
        }
    }

    public static boolean contentEquals(InputStream first, InputStream second) throws IOException {
        InputStream firstBuffered = first instanceof BufferedInputStream ? first : new BufferedInputStream(first);
        InputStream secondBuffered = second instanceof BufferedInputStream ? second : new BufferedInputStream(second);
        int firstByte;
        while ((firstByte = firstBuffered.read()) != -1) {
            if (firstByte != secondBuffered.read()) {
                return false;
            }
        }
        return secondBuffered.read() == -1;
    }
}
