package io.github.chiyomeow.chiyogram.features.messages;

import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Resolves local filesystem paths for message media across Telegram storage, caches, and
 * pluggable archived history storage without coupling {@code features/messages} to
 * {@code features/history}. Also provides cached-photo fallback selection, downloaded-file
 * listing/clearing, and file-eligibility checks.
 */
public final class MessageMediaPathResolver {

    public interface ArchivedMediaLookup {
        boolean isArchiveLookupEnabled();

        @Nullable
        File findArchivedByBaseName(String fileName);

        @Nullable
        String extractLocalFileLocationPath(@Nullable TLRPC.FileLocation location);
    }

    /**
     * Pure-Java photo candidate descriptor used for deterministic JVM verification of
     * {@link #selectBestPhotoCandidatePath(List)}.
     */
    public static final class PhotoCandidate {
        public final int width;
        public final int height;
        public final boolean strippedOrPathOnly;
        @Nullable
        public final File file;

        public PhotoCandidate(int width, int height, boolean strippedOrPathOnly, @Nullable File file) {
            this.width = width;
            this.height = height;
            this.strippedOrPathOnly = strippedOrPathOnly;
            this.file = file;
        }
    }

    private static volatile ArchivedMediaLookup archivedMediaLookup;

    private MessageMediaPathResolver() {
    }

    public static void setArchivedMediaLookup(@Nullable ArchivedMediaLookup lookup) {
        archivedMediaLookup = lookup;
    }

    @Nullable
    public static ArchivedMediaLookup getArchivedMediaLookupForTesting() {
        return archivedMediaLookup;
    }

    @Nullable
    public static String resolvePath(@Nullable MessageObject messageObject) {
        if (messageObject == null) {
            return null;
        }
        return resolvePath(messageObject, messageObject.currentAccount);
    }

    @Nullable
    public static String resolvePath(@Nullable MessageObject messageObject, int accountId) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return null;
        }
        ArchivedMediaLookup lookup = archivedMediaLookup;
        String path = messageObject.messageOwner.attachPath;
        if (!TextUtils.isEmpty(path)) {
            File f = new File(path);
            if (!f.isFile() || f.length() == 0) {
                path = null;
            }
        }
        if (TextUtils.isEmpty(path)) {
            FileLoader fileLoader = FileLoader.getInstance(accountId);
            File f = fileLoader.getPathToMessage(messageObject.messageOwner);
            if (isUsableMediaFile(f)) {
                path = f.getAbsolutePath();
            }
            if (TextUtils.isEmpty(path)) {
                File cached = fileLoader.getPathToMessage(messageObject.messageOwner, true, true);
                if (isUsableMediaFile(cached)) {
                    path = cached.getAbsolutePath();
                }
            }
            if (TextUtils.isEmpty(path) && f != null && lookup != null && lookup.isArchiveLookupEnabled()) {
                String fileName = f.getName();
                if (!TextUtils.isEmpty(fileName)) {
                    File found = lookup.findArchivedByBaseName(fileName);
                    if (found == null || !found.isFile()) {
                        fileName = "ttl_" + messageObject.getDialogId() + "_" + messageObject.getId() + "_" + fileName;
                        found = lookup.findArchivedByBaseName(fileName);
                    }
                    if (found != null && found.isFile() && found.length() > 0) {
                        path = found.getAbsolutePath();
                    }
                }
            }
        }
        if (TextUtils.isEmpty(path) && lookup != null) {
            TLRPC.MessageMedia media = MessageObject.getMedia(messageObject.messageOwner);
            if (media instanceof TLRPC.TL_messageMediaPhoto && media.photo != null && media.photo.sizes != null && !media.photo.sizes.isEmpty()) {
                TLRPC.PhotoSize sizeFull = FileLoader.getClosestPhotoSizeWithSize(media.photo.sizes, AndroidUtilities.getPhotoSize(true), false, null, true);
                String localPath = sizeFull != null ? lookup.extractLocalFileLocationPath(sizeFull.location) : null;
                if (!TextUtils.isEmpty(localPath)) {
                    File localFile = new File(localPath);
                    if (localFile.isFile() && localFile.length() > 0) {
                        path = localFile.getAbsolutePath();
                    }
                }
            }
        }
        if (TextUtils.isEmpty(path) && messageObject.getDocument() != null) {
            TLRPC.Document doc = messageObject.getDocument();
            if (!TextUtils.isEmpty(doc.localPath)) {
                File localDoc = new File(doc.localPath);
                if (localDoc.isFile() && localDoc.length() > 0) {
                    path = localDoc.getAbsolutePath();
                }
            }
            if (TextUtils.isEmpty(path)) {
                File f = FileLoader.getInstance(accountId).getPathToAttach(doc, true);
                if (isUsableMediaFile(f)) {
                    path = f.getAbsolutePath();
                } else {
                    f = FileLoader.getInstance(accountId).getPathToAttach(doc);
                    if (isUsableMediaFile(f)) {
                        path = f.getAbsolutePath();
                    }
                }
            }
        }
        return path != null && !path.endsWith("/cache") ? path : null;
    }

    /**
     * Scans all non-stripped {@link TLRPC.PhotoSize} entries for a photo message across archived
     * local paths (via {@link ArchivedMediaLookup}) and Telegram cache/storage paths, returning
     * the largest existing non-empty file path.
     */
    @Nullable
    public static String findBestCachedPhotoFallback(@Nullable MessageObject messageObject, int accountId) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return null;
        }
        TLRPC.MessageMedia media = MessageObject.getMedia(messageObject.messageOwner);
        if (!(media instanceof TLRPC.TL_messageMediaPhoto) || media.photo == null || media.photo.sizes == null) {
            return null;
        }
        ArchivedMediaLookup lookup = archivedMediaLookup;
        FileLoader fileLoader = FileLoader.getInstance(accountId);
        List<PhotoCandidate> candidates = new ArrayList<>(media.photo.sizes.size());
        for (int i = 0; i < media.photo.sizes.size(); i++) {
            TLRPC.PhotoSize size = media.photo.sizes.get(i);
            if (size == null) {
                continue;
            }
            boolean stripped = size instanceof TLRPC.TL_photoStrippedSize || size instanceof TLRPC.TL_photoPathSize;
            if (stripped) {
                candidates.add(new PhotoCandidate(size.w, size.h, true, null));
                continue;
            }
            File f = null;
            if (lookup != null) {
                String archivedPath = lookup.extractLocalFileLocationPath(size.location);
                if (archivedPath != null && !archivedPath.isEmpty()) {
                    f = new File(archivedPath);
                }
            }
            if (!isUsableMediaFile(f)) {
                f = fileLoader.getPathToAttach(size, false);
            }
            if (!isUsableMediaFile(f)) {
                f = fileLoader.getPathToAttach(size, true);
            }
            candidates.add(new PhotoCandidate(size.w, size.h, false, f));
        }
        return selectBestPhotoCandidatePath(candidates);
    }

    @Nullable
    public static String selectBestPhotoCandidatePath(@Nullable List<PhotoCandidate> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        String bestPath = null;
        int bestArea = -1;
        for (PhotoCandidate candidate : candidates) {
            if (candidate == null || candidate.strippedOrPathOnly) {
                continue;
            }
            if (isUsableMediaFile(candidate.file)) {
                int area = Math.max(candidate.width, 1) * Math.max(candidate.height, 1);
                if (area > bestArea) {
                    bestArea = area;
                    bestPath = candidate.file.getAbsolutePath();
                }
            }
        }
        return bestPath;
    }

    public static boolean isUsableMediaFile(@Nullable File file) {
        if (file == null || !file.isFile() || file.length() == 0L) {
            return false;
        }
        String path = file.getAbsolutePath();
        return !path.endsWith("/cache") && !path.endsWith("\\cache");
    }

    public static boolean isMessageObjectFile(int type, @Nullable MessageObject messageObject) {
        if (messageObject == null) {
            return false;
        }
        boolean canSave = (type == 4 || type == 5 || type == 6 || type == 10);
        boolean downloading = messageObject.loadedFileSize > 0;
        if (type == 4 && messageObject.getDocument() == null) {
            return false;
        }
        return canSave || downloading;
    }

    @NonNull
    public static ArrayList<File> getFilesToMessage(int account, @Nullable MessageObject messageObject) {
        ArrayList<File> files = new ArrayList<>();
        if (messageObject == null || messageObject.messageOwner == null) {
            return files;
        }
        FileLoader fileLoader = FileLoader.getInstance(account);
        if (messageObject.messageOwner.attachPath != null && !messageObject.messageOwner.attachPath.isEmpty()) {
            files.add(new File(messageObject.messageOwner.attachPath));
        }
        files.add(fileLoader.getPathToMessage(messageObject.messageOwner));
        TLRPC.Document document = messageObject.getDocument();
        if (document != null) {
            files.add(fileLoader.getPathToAttach(document, false));
            files.add(fileLoader.getPathToAttach(document, true));
        }
        TLRPC.MessageMedia media = messageObject.messageOwner.media;
        if (media != null && media.alt_documents != null && !media.alt_documents.isEmpty()) {
            for (TLRPC.Document doc : media.alt_documents) {
                files.add(fileLoader.getPathToAttach(doc, false));
                files.add(fileLoader.getPathToAttach(doc, true));
            }
        }
        return files;
    }

    public static void clearMessageFiles(int account, @Nullable MessageObject messageObject, @Nullable Runnable done) {
        if (messageObject == null) {
            if (done != null) {
                AndroidUtilities.runOnUIThread(done);
            }
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            try {
                ArrayList<File> files = getFilesToMessage(account, messageObject);
                for (File file : files) {
                    if (file != null && file.exists() && !file.delete()) {
                        file.deleteOnExit();
                    }
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
            messageObject.checkMediaExistance();
            if (done != null) {
                AndroidUtilities.runOnUIThread(done);
            }
        });
    }
}
