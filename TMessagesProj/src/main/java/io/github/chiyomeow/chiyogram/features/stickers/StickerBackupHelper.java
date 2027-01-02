package io.github.chiyomeow.chiyogram.features.stickers;

import static org.telegram.messenger.LocaleController.getString;

import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Pure-Java sticker set backup/restore helper replacing legacy coroutine-based {@code StickersUtil.kt}.
 *
 * <p>Exports sticker sections as lossless JSON arrays ({@code version = 2}) so packs sharing the
 * same display title never overwrite each other, while continuing to parse legacy v1 JSON object
 * backups transparently. Archived sticker pagination distinguishes {@link LoadStatus#SUCCESS},
 * {@link LoadStatus#FAILED}, and {@link LoadStatus#CANCELLED} so RPC errors never silently export
 * incomplete backups.
 */
public final class StickerBackupHelper {

    public static final String KEY_VERSION = "version";
    public static final int FORMAT_VERSION_ARRAY = 2;
    public static final String KEY_STICKER_SETS = "stickerSets";
    public static final String KEY_ARCHIVED_STICKERS = "archivedStickers";
    public static final String FIELD_TITLE = "title";
    public static final String FIELD_SHORT_NAME = "shortName";

    static final int ARCHIVED_PAGE_SIZE = 100;
    private static final long POLL_INTERVAL_MS = 100L;

    public enum LoadStatus {
        SUCCESS,
        FAILED,
        CANCELLED
    }

    public record StickerEntry(String title, String shortName) {
    }

    public record ArchivedLoadResult(
            LoadStatus status,
            List<TLGen_StickerSetCovered> sets,
            @Nullable String errorMessage
    ) {
    }

    public record ExportResult(
            LoadStatus status,
            @Nullable JsonObject payload,
            @Nullable String errorMessage
    ) {
    }

    @FunctionalInterface
    interface ArchivedPageFetcher {
        void fetchPage(long offsetId, int limit, ArchivedPageCallback callback);
    }

    interface ArchivedPageCallback {
        void onSuccess(@Nullable List<TLGen_StickerSetCovered> page);

        void onError(int code, @Nullable String text);
    }

    private StickerBackupHelper() {
    }

    private static void updateStatus(AlertDialog dialog, CharSequence message) {
        AndroidUtilities.runOnUIThread(() -> dialog.setMessage(message));
    }

    /**
     * Parses a section ({@link #KEY_STICKER_SETS} or {@link #KEY_ARCHIVED_STICKERS}) from either
     * the lossless v2 JSON array format or the legacy v1 JSON object format, returning entries in
     * reverse order to preserve original installation ordering.
     */
    public static List<StickerEntry> parseBackupEntries(@Nullable JsonObject root, String sectionKey) {
        if (root == null || sectionKey == null || !root.has(sectionKey)) {
            return Collections.emptyList();
        }
        JsonElement sectionEl = root.get(sectionKey);
        if (sectionEl == null) {
            return Collections.emptyList();
        }

        List<StickerEntry> entries = new ArrayList<>();
        Set<String> seenShortNames = new LinkedHashSet<>();

        if (sectionEl.isJsonArray()) {
            JsonArray arr = sectionEl.getAsJsonArray();
            for (JsonElement itemEl : arr) {
                if (itemEl == null || !itemEl.isJsonObject()) {
                    continue;
                }
                JsonObject obj = itemEl.getAsJsonObject();
                String shortName = readStringField(obj, FIELD_SHORT_NAME);
                if (shortName == null || shortName.isEmpty()) {
                    shortName = readStringField(obj, "short_name");
                }
                if (shortName == null || shortName.isEmpty() || !seenShortNames.add(shortName)) {
                    continue;
                }
                String title = readStringField(obj, FIELD_TITLE);
                if (title == null) {
                    title = shortName;
                }
                entries.add(new StickerEntry(title, shortName));
            }
        } else if (sectionEl.isJsonObject()) {
            JsonObject section = sectionEl.getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : section.entrySet()) {
                JsonElement val = entry.getValue();
                if (val != null && val.isJsonPrimitive() && val.getAsJsonPrimitive().isString()) {
                    String shortName = val.getAsString();
                    if (!shortName.isEmpty() && seenShortNames.add(shortName)) {
                        entries.add(new StickerEntry(entry.getKey(), shortName));
                    }
                }
            }
        } else {
            return Collections.emptyList();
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

        ArchivedLoadResult archivedResult = loadArchivedStickers(fragment.getConnectionsManager(), cancelled);
        if (archivedResult.status() == LoadStatus.CANCELLED) {
            return;
        }
        if (archivedResult.status() == LoadStatus.FAILED) {
            String suffix = archivedResult.errorMessage() != null ? ": " + archivedResult.errorMessage() : "";
            updateStatus(progress, getString(R.string.ErrorOccurred) + suffix);
            return;
        }
        for (TLGen_StickerSetCovered covered : archivedResult.sets()) {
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
            TLMethod_messages_installStickerSet req = new TLMethod_messages_installStickerSet();
            TLGen_InputStickerSet_inputStickerSetShortName input = new TLGen_InputStickerSet_inputStickerSetShortName();
            input.short_name = entry.shortName();
            req.stickerset = input;
            req.archived = archived;

            fragment.getConnectionsManager().sendRequest(req, (response, error) -> {
                try {
                    if (!archived && response instanceof TLGen_messages_StickerSetInstallResult_stickerSetInstallResultSuccess) {
                        fragment.getMediaDataController().loadStickers(MediaDataController.TYPE_IMAGE, false, true);
                        updateStatus(progress, getString(R.string.InstalledEmojiSet) + ": " + entry.title());
                    } else if (response instanceof TLGen_messages_StickerSetInstallResult_stickerSetInstallResultArchive archiveResult) {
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

    public static ExportResult exportStickersWithResult(
            int account,
            boolean exportSets,
            boolean exportArchived,
            @Nullable AtomicBoolean cancelled
    ) {
        AtomicBoolean cancelFlag = cancelled != null ? cancelled : new AtomicBoolean(false);
        List<TLRPC.StickerSet> installedSets = null;
        if (exportSets) {
            installedSets = new ArrayList<>();
            List<TLRPC.TL_messages_stickerSet> installed =
                    MediaDataController.getInstance(account).getStickerSets(MediaDataController.TYPE_IMAGE);
            if (installed != null) {
                for (TLRPC.TL_messages_stickerSet item : installed) {
                    if (item != null && item.set != null) {
                        installedSets.add(item.set);
                    }
                }
            }
        }

        List<TLRPC.StickerSet> archivedSets = null;
        if (exportArchived) {
            ArchivedLoadResult archivedResult = loadArchivedStickers(
                    ConnectionsManager.getInstance(account), cancelFlag);
            if (archivedResult.status() != LoadStatus.SUCCESS) {
                return new ExportResult(archivedResult.status(), null, archivedResult.errorMessage());
            }
            archivedSets = new ArrayList<>(archivedResult.sets().size());
            for (TLGen_StickerSetCovered item : archivedResult.sets()) {
                if (item != null && item.set != null) {
                    archivedSets.add(item.set);
                }
            }
        }

        if (cancelFlag.get()) {
            return new ExportResult(LoadStatus.CANCELLED, null, null);
        }

        JsonObject payload = buildExportPayload(installedSets, archivedSets);
        return new ExportResult(LoadStatus.SUCCESS, payload, null);
    }

    public static JsonObject exportStickers(@Nullable Collection<TLRPC.StickerSet> exportSets) {
        return buildExportPayload(exportSets != null ? exportSets : Collections.emptyList(), null);
    }

    static JsonObject buildExportPayload(
            @Nullable Collection<TLRPC.StickerSet> installedSets,
            @Nullable Collection<TLRPC.StickerSet> archivedSets
    ) {
        JsonObject exportObj = new JsonObject();
        exportObj.addProperty(KEY_VERSION, FORMAT_VERSION_ARRAY);
        if (installedSets != null) {
            exportObj.add(KEY_STICKER_SETS, encodeSectionArray(installedSets));
        }
        if (archivedSets != null) {
            exportObj.add(KEY_ARCHIVED_STICKERS, encodeSectionArray(archivedSets));
        }
        return exportObj;
    }

    private static JsonArray encodeSectionArray(Collection<TLRPC.StickerSet> sets) {
        JsonArray arr = new JsonArray();
        Set<String> seenShortNames = new HashSet<>();
        for (TLRPC.StickerSet set : sets) {
            if (set == null || set.short_name == null || set.short_name.isEmpty()) {
                continue;
            }
            if (!seenShortNames.add(set.short_name)) {
                continue;
            }
            JsonObject item = new JsonObject();
            item.addProperty(FIELD_TITLE, set.title != null ? set.title : set.short_name);
            item.addProperty(FIELD_SHORT_NAME, set.short_name);
            arr.add(item);
        }
        return arr;
    }

    static ArchivedLoadResult loadArchivedStickers(
            ConnectionsManager connectionsManager,
            AtomicBoolean cancelled
    ) {
        return loadArchivedStickers((offsetId, limit, callback) -> {
            TLMethod_messages_getArchivedStickers req = new TLMethod_messages_getArchivedStickers();
            req.offset_id = offsetId;
            req.limit = limit;
            req.masks = false;
            connectionsManager.sendRequest(req, (response, error) -> {
                if (error != null) {
                    callback.onError(error.code, error.text);
                } else if (response instanceof TLGen_messages_ArchivedStickers result) {
                    callback.onSuccess(result.sets);
                } else {
                    callback.onError(-1, "Unexpected archived stickers response");
                }
            });
        }, cancelled);
    }

    static ArchivedLoadResult loadArchivedStickers(
            ArchivedPageFetcher fetcher,
            AtomicBoolean cancelled
    ) {
        if (cancelled.get()) {
            return new ArchivedLoadResult(LoadStatus.CANCELLED, Collections.emptyList(), null);
        }
        List<TLGen_StickerSetCovered> archivedSets = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<LoadStatus> finalStatus = new AtomicReference<>(null);
        AtomicReference<String> errorMessage = new AtomicReference<>(null);

        loadArchivedStickersPage(fetcher, archivedSets, 0L, cancelled, finalStatus, errorMessage, done);
        boolean completed = awaitOrCancel(done, cancelled);
        if (!completed || cancelled.get() || finalStatus.get() == LoadStatus.CANCELLED) {
            return new ArchivedLoadResult(LoadStatus.CANCELLED, Collections.emptyList(), null);
        }
        LoadStatus status = finalStatus.get();
        if (status != LoadStatus.SUCCESS) {
            return new ArchivedLoadResult(LoadStatus.FAILED, Collections.emptyList(), errorMessage.get());
        }
        synchronized (archivedSets) {
            return new ArchivedLoadResult(LoadStatus.SUCCESS, new ArrayList<>(archivedSets), null);
        }
    }

    private static void loadArchivedStickersPage(
            ArchivedPageFetcher fetcher,
            List<TLGen_StickerSetCovered> archivedSets,
            long offsetId,
            AtomicBoolean cancelled,
            AtomicReference<LoadStatus> finalStatus,
            AtomicReference<String> errorMessage,
            CountDownLatch done
    ) {
        if (cancelled.get()) {
            finalStatus.compareAndSet(null, LoadStatus.CANCELLED);
            done.countDown();
            return;
        }

        fetcher.fetchPage(offsetId, ARCHIVED_PAGE_SIZE, new ArchivedPageCallback() {
            @Override
            public void onSuccess(@Nullable List<TLGen_StickerSetCovered> page) {
                if (cancelled.get()) {
                    finalStatus.compareAndSet(null, LoadStatus.CANCELLED);
                    done.countDown();
                    return;
                }
                if (page == null) {
                    errorMessage.compareAndSet(null, "Empty archived stickers page");
                    finalStatus.compareAndSet(null, LoadStatus.FAILED);
                    done.countDown();
                    return;
                }
                archivedSets.addAll(page);
                if (page.size() < ARCHIVED_PAGE_SIZE) {
                    finalStatus.compareAndSet(null, LoadStatus.SUCCESS);
                    done.countDown();
                    return;
                }
                TLGen_StickerSetCovered last = page.get(page.size() - 1);
                long nextOffset = (last != null && last.set != null) ? last.set.id : 0L;
                if (nextOffset == 0L || nextOffset == offsetId) {
                    errorMessage.compareAndSet(null, "Invalid archived stickers pagination cursor");
                    finalStatus.compareAndSet(null, LoadStatus.FAILED);
                    done.countDown();
                    return;
                }
                loadArchivedStickersPage(
                        fetcher, archivedSets, nextOffset, cancelled, finalStatus, errorMessage, done);
            }

            @Override
            public void onError(int code, @Nullable String text) {
                if (cancelled.get()) {
                    finalStatus.compareAndSet(null, LoadStatus.CANCELLED);
                } else {
                    String msg = (text != null && !text.isEmpty())
                            ? code + ": " + text
                            : "RPC error " + code;
                    errorMessage.compareAndSet(null, msg);
                    finalStatus.compareAndSet(null, LoadStatus.FAILED);
                }
                done.countDown();
            }
        });
    }

    @Nullable
    private static String readStringField(JsonObject obj, String field) {
        if (!obj.has(field)) {
            return null;
        }
        JsonElement el = obj.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            return null;
        }
        return el.getAsString();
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
