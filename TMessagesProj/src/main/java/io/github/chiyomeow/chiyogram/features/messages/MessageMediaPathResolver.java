package io.github.chiyomeow.chiyogram.features.messages;

import android.text.TextUtils;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;

import java.io.File;

/**
 * Resolves local filesystem paths for message media across Telegram storage, caches, and
 * pluggable archived history storage without coupling {@code features/messages} to
 * {@code features/history}.
 */
public final class MessageMediaPathResolver {

    public interface ArchivedMediaLookup {
        boolean isArchiveLookupEnabled();

        @Nullable
        File findArchivedByBaseName(String fileName);

        @Nullable
        String extractLocalFileLocationPath(@Nullable TLRPC.FileLocation location);
    }

    private static volatile ArchivedMediaLookup archivedMediaLookup;

    private MessageMediaPathResolver() {
    }

    public static void setArchivedMediaLookup(@Nullable ArchivedMediaLookup lookup) {
        archivedMediaLookup = lookup;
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
            if (f != null && f.isFile() && f.length() > 0 && !f.getAbsolutePath().endsWith("/cache")) {
                path = f.getAbsolutePath();
            }
            if (TextUtils.isEmpty(path)) {
                File cached = fileLoader.getPathToMessage(messageObject.messageOwner, true, true);
                if (cached != null && cached.isFile() && cached.length() > 0 && !cached.getAbsolutePath().endsWith("/cache")) {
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
                if (f != null && f.isFile() && f.length() > 0 && !f.getAbsolutePath().endsWith("/cache")) {
                    path = f.getAbsolutePath();
                } else {
                    f = FileLoader.getInstance(accountId).getPathToAttach(doc);
                    if (f != null && f.isFile() && f.length() > 0 && !f.getAbsolutePath().endsWith("/cache")) {
                        path = f.getAbsolutePath();
                    }
                }
            }
        }
        return path != null && !path.endsWith("/cache") ? path : null;
    }
}
