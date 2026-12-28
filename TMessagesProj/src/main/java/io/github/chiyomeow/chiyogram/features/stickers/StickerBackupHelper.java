package io.github.chiyomeow.chiyogram.features.stickers;

import static org.telegram.messenger.LocaleController.getString;

import androidx.annotation.Nullable;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure-Java sticker set backup/restore helper replacing legacy coroutine-based {@code StickersUtil.kt}.
 */
public final class StickerBackupHelper {

    public static final String KEY_STICKER_SETS = "stickerSets";
    public static final String KEY_ARCHIVED_STICKERS = "archivedStickers";

    private static final long POLL_INTERVAL_MS = 100L;

    public record StickerEntry(String title, String shortName) {
    }

    private StickerBackupHelper() {
    }

    private static void updateStatus(AlertDialog dialog, CharSequence message) {
        AndroidUtilities.runOnUIThread(() -> dialog.setMessage(message));
    }

    /**
     * Parses a section ({@link #KEY_STICKER_SETS} or {@link #KEY_ARCHIVED_STICKERS}) from a
     * sticker backup JSON object in reverse order to preserve original installation ordering.
     */
    public static List<StickerEntry> parseBackupEntries(@Nullable JsonObject root, String sectionKey) {
        if (root == null || sectionKey == null || !root.has(sectionKey)) {
            return Collections.emptyList();
        }
        JsonElement sectionEl = root.get(sectionKey);
        if (sectionEl == null || !sectionEl.isJsonObject()) {
            return Collections.emptyList();
        }
        JsonObject section = sectionEl.getAsJsonObject();
        List<StickerEntry> entries = new ArrayList<>();
        for (Map.Entry<String, JsonElement> entry : section.entrySet()) {
            JsonElement val = entry.getValue();
            if (val != null && val.isJsonPrimitive() && val.getAsJsonPrimitive().isString()) {
                String shortName = val.getAsString();
                if (!shortName.isEmpty()) {
                    entries.add(new StickerEntry(entry.getKey(), shortName));
                }
            }
        }
        Collections.reverse(entries);
        return entries;
    }

    public static void importStickers(JsonObject stickerObj, BaseFragment fragment, AlertDialog progress) {
        AtomicBoolean cancelled = new AtomicBoolean(false);
        progress.setOnCancelListener(d -> cancelled.set(true));

        List<TLRPC.TL_messages_stickerSet> installed =
                fragment.getMediaDataController().getStickerSets(MediaDataController.TYPE_IMAGE);
        Set<String> existingShortNames = new HashSet<>();
        if (installed != null) {
            for (TLRPC.TL_messages_stickerSet set : installed) {
                if (set != null && set.set != null && set.set.short_name != null) {
                    existingShortNames.add(set.set.short_name);
                }
            }
        }

        List<TLRPC.StickerSetCovered> archivedSets =
                loadArchivedStickers(fragment.getConnectionsManager(), cancelled);
        for (TLRPC.StickerSetCovered covered : archivedSets) {
            if (covered != null && covered.set != null && covered.set.short_name != null) {
                existingShortNames.add(covered.set.short_name);
            }
        }

        installSection(
                parseBackupEntries(stickerObj, KEY_STICKER_SETS),
                false,
                existingShortNames,
                fragment,
                progress,
                cancelled
        );
        installSection(
                parseBackupEntries(stickerObj, KEY_ARCHIVED_STICKERS),
                true,
                existingShortNames,
                fragment,
                progress,
                cancelled
        );
    }

    private static void installSection(
            List<StickerEntry> entries,
            boolean archived,
            Set<String> existingShortNames,
            BaseFragment fragment,
            AlertDialog progress,
            AtomicBoolean cancelled
    ) {
        for (StickerEntry entry : entries) {
            if (cancelled.get()) {
                return;
            }
            if (existingShortNames.contains(entry.shortName())) {
                continue;
            }

            CountDownLatch latch = new CountDownLatch(1);
            TLRPC.TL_messages_installStickerSet req = new TLRPC.TL_messages_installStickerSet();
            TLRPC.TL_inputStickerSetShortName input = new TLRPC.TL_inputStickerSetShortName();
            input.short_name = entry.shortName();
            req.stickerset = input;
            req.archived = archived;

            fragment.getConnectionsManager().sendRequest(req, (response, error) -> {
                try {
                    if (!archived && response instanceof TLRPC.TL_messages_stickerSetInstallResultSuccess) {
                        fragment.getMediaDataController().loadStickers(MediaDataController.TYPE_IMAGE, false, true);
                        updateStatus(progress, getString(R.string.InstalledEmojiSet) + ": " + entry.title());
                    } else if (response instanceof TLRPC.TL_messages_stickerSetInstallResultArchive archiveResult) {
                        fragment.getMediaDataController().loadStickers(MediaDataController.TYPE_IMAGE, false, true);
                        AndroidUtilities.runOnUIThread(() ->
                                fragment.getNotificationCenter().postNotificationName(
                                        NotificationCenter.needAddArchivedStickers, archiveResult.sets));
                        updateStatus(progress, getString(R.string.FilterArchived) + ": " + entry.title());
                    } else if (error != null) {
                        updateStatus(progress, getString(R.string.ErrorOccurred) + ": " + error.code + ": " + error.text);
                    }
                } finally {
                    latch.countDown();
                }
            });

            if (!awaitOrCancel(latch, cancelled)) {
                return;
            }
            existingShortNames.add(entry.shortName());
        }
    }

    public static JsonObject exportStickers(int account, boolean exportSets, boolean exportArchived) {
        JsonObject exportObj = new JsonObject();
        if (exportSets) {
            JsonObject setsObj = new JsonObject();
            List<TLRPC.TL_messages_stickerSet> installed =
                    MediaDataController.getInstance(account).getStickerSets(MediaDataController.TYPE_IMAGE);
            if (installed != null) {
                for (TLRPC.TL_messages_stickerSet item : installed) {
                    if (item != null && item.set != null && item.set.title != null && item.set.short_name != null) {
                        setsObj.addProperty(item.set.title, item.set.short_name);
                    }
                }
            }
            exportObj.add(KEY_STICKER_SETS, setsObj);
        }

        if (exportArchived) {
            List<TLRPC.StickerSetCovered> archivedSets =
                    loadArchivedStickers(ConnectionsManager.getInstance(account), new AtomicBoolean(false));
            JsonObject archivedObj = new JsonObject();
            for (TLRPC.StickerSetCovered item : archivedSets) {
                if (item != null && item.set != null && item.set.title != null && item.set.short_name != null) {
                    archivedObj.addProperty(item.set.title, item.set.short_name);
                }
            }
            exportObj.add(KEY_ARCHIVED_STICKERS, archivedObj);
        }
        return exportObj;
    }

    public static JsonObject exportStickers(@Nullable Collection<TLRPC.StickerSet> exportSets) {
        JsonObject exportObj = new JsonObject();
        JsonObject setsObj = new JsonObject();
        if (exportSets != null) {
            for (TLRPC.StickerSet set : exportSets) {
                if (set != null && set.title != null && set.short_name != null) {
                    setsObj.addProperty(set.title, set.short_name);
                }
            }
        }
        exportObj.add(KEY_STICKER_SETS, setsObj);
        return exportObj;
    }

    private static List<TLRPC.StickerSetCovered> loadArchivedStickers(
            ConnectionsManager connectionsManager,
            AtomicBoolean cancelled
    ) {
        List<TLRPC.StickerSetCovered> archivedSets = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch done = new CountDownLatch(1);
        loadArchivedStickersPage(connectionsManager, archivedSets, cancelled, done);
        awaitOrCancel(done, cancelled);
        synchronized (archivedSets) {
            return new ArrayList<>(archivedSets);
        }
    }

    private static void loadArchivedStickersPage(
            ConnectionsManager connectionsManager,
            List<TLRPC.StickerSetCovered> archivedSets,
            AtomicBoolean cancelled,
            CountDownLatch done
    ) {
        if (cancelled.get()) {
            done.countDown();
            return;
        }
        TLRPC.TL_messages_getArchivedStickers req = new TLRPC.TL_messages_getArchivedStickers();
        synchronized (archivedSets) {
            req.offset_id = archivedSets.isEmpty()
                    ? 0
                    : archivedSets.get(archivedSets.size() - 1).set.id;
        }
        req.limit = 100;
        req.masks = false;

        connectionsManager.sendRequest(req, (response, error) -> {
            if (error == null && response instanceof TLRPC.TL_messages_archivedStickers result && !cancelled.get()) {
                archivedSets.addAll(result.sets);
                if (result.sets.size() < 100) {
                    done.countDown();
                } else {
                    loadArchivedStickersPage(connectionsManager, archivedSets, cancelled, done);
                }
            } else {
                done.countDown();
            }
        });
    }

    private static boolean awaitOrCancel(CountDownLatch latch, AtomicBoolean cancelled) {
        while (!cancelled.get()) {
            try {
                if (latch.await(POLL_INTERVAL_MS, TimeUnit.MILLISECONDS)) {
                    return !cancelled.get();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                cancelled.set(true);
                return false;
            }
        }
        return false;
    }
}
