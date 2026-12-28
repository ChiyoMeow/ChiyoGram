package io.github.chiyomeow.chiyogram.features.appearance.emoji;

import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.jaredrummler.truetypeparser.TTFFile;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.Bulletin;
import org.telegram.ui.Components.ColoredImageSpan;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/**
 * Manages built-in, system, and user-installed custom emoji font packs, replacing legacy
 * {@code tw.nekomimi.nekogram.helpers.remote.EmojiHelper}.
 */
public final class EmojiPackManager {

    public static final String DEFAULT_PACK_ID = EmojiConfig.DEFAULT_PACK_ID;
    private static final String EMOJI_FONT_AOSP = "NotoColorEmoji.ttf";
    private static final Runnable INVALIDATE_UI_RUNNABLE =
            () -> NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.emojiLoaded);
    private static final String[] PREVIEW_EMOJIS = {
            "\uD83D\uDE00",
            "\uD83D\uDE09",
            "\uD83D\uDE14",
            "\uD83D\uDE28"
    };

    private static final char APPLE_LOGO_CHAR = '\uF8FF';
    private static final float APPLE_LOGO_SCALE_X = 0.69f;
    private static final float APPLE_LOGO_SCALE_Y = 0.92f;

    private static final EmojiPackBase DEFAULT_APPLE_PACK =
            new EmojiPackBase("Apple", DEFAULT_PACK_ID, null, null, 0);

    private static volatile EmojiPackManager instance;
    private static TextPaint textPaint;
    private static volatile Typeface systemEmojiTypeface;
    private static volatile boolean loadSystemEmojiFailed = false;

    private final File emojiPacksDir;
    private final ConcurrentHashMap<String, Typeface> typefaceCache = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<EmojiPackBase> emojiPacksInfo = new CopyOnWriteArrayList<>();

    private volatile String emojiPack;
    private volatile Bitmap systemEmojiPreview;
    private volatile String pendingDeleteEmojiPackId;
    private volatile Bulletin emojiPackBulletin;

    private EmojiPackManager() {
        File files = ApplicationLoader.applicationContext.getExternalFilesDir(null);
        if (files != null) {
            emojiPacksDir = new File(files, "emojis");
        } else {
            emojiPacksDir = new File(ApplicationLoader.applicationContext.getFilesDir(), "emojis");
        }
        emojiPack = EmojiConfig.getSelectedPackIdRaw();
        emojiPacksInfo.add(DEFAULT_APPLE_PACK);
    }

    public static EmojiPackManager getInstance() {
        EmojiPackManager localInstance = instance;
        if (localInstance == null) {
            synchronized (EmojiPackManager.class) {
                localInstance = instance;
                if (localInstance == null) {
                    instance = localInstance = new EmojiPackManager();
                }
            }
        }
        return localInstance;
    }

    @Nullable
    public static File getSystemEmojiFontPathLegacy() {
        try (BufferedReader br = new BufferedReader(new FileReader("/system/etc/fonts.xml"))) {
            String line;
            boolean ignored = false;
            while ((line = br.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.startsWith("<family") && trimmed.contains("ignore=\"true\"")) {
                    ignored = true;
                } else if (trimmed.startsWith("</family>")) {
                    ignored = false;
                } else if (trimmed.startsWith("<font") && !ignored) {
                    int start = trimmed.indexOf(">");
                    int end = trimmed.indexOf("<", 1);
                    if (start > 0 && end > 0) {
                        String font = trimmed.substring(start + 1, end);
                        if (font.toLowerCase(Locale.US).contains("emoji")) {
                            File file = new File("/system/fonts/" + font);
                            if (file.exists()) {
                                FileLog.d("emoji font file fonts.xml = " + font);
                                return file;
                            }
                        }
                    }
                }
            }
            File fileAosp = new File("/system/fonts/" + EMOJI_FONT_AOSP);
            if (fileAosp.exists()) {
                return fileAosp;
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return null;
    }

    public static boolean isValidCustomPack(File file) {
        return EmojiPackStorage.isValidCustomPack(file);
    }

    public static boolean isValidEmojiPack(@Nullable File path) {
        if (path == null) {
            return false;
        }
        try {
            Typeface typeface = new Typeface.Builder(path).build();
            return typeface != null && !typeface.equals(Typeface.DEFAULT);
        } catch (Exception ignored) {
            return false;
        }
    }

    public static void drawEmojiFont(Canvas canvas, int x, int y, Typeface typeface, String emoji, int emojiSize) {
        int fontSize = (int) (emojiSize * 0.85f);
        if (textPaint == null) {
            textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextLocale(Locale.forLanguageTag("und-Zsye"));
        }
        textPaint.setTypeface(typeface);
        textPaint.setTextSize(fontSize);
        Paint.FontMetricsInt fm = textPaint.getFontMetricsInt();
        int textHeight = fm.descent - fm.ascent;
        float baseline = y + (emojiSize - textHeight) / 2f - fm.ascent;
        float centerX = x + emojiSize / 2f;
        canvas.drawText(emoji, centerX, baseline, textPaint);
    }

    public Long getEmojiSize() {
        return EmojiPackStorage.calculateUnusedCacheSize(emojiPacksDir, getEmojiPack());
    }

    public void deleteAll() {
        EmojiPackStorage.deleteUnusedCache(emojiPacksDir, getEmojiPack());
    }

    public String getEmojiPack() {
        String current = emojiPack;
        return TextUtils.isEmpty(current) ? DEFAULT_PACK_ID : current;
    }

    public void setEmojiPack(String pack) {
        setEmojiPack(pack, true);
    }

    public void setEmojiPack(String pack, boolean manually) {
        emojiPack = EmojiConfig.selectEmojiPack(pack, manually);
    }

    @Nullable
    public Typeface getCurrentTypeface() {
        if (EmojiConfig.isUseSystemEmoji()) {
            return getSystemEmojiTypeface();
        }
        return getSelectedTypeface();
    }

    @Nullable
    public static Typeface getSystemEmojiTypeface() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return null;
        }
        if (!loadSystemEmojiFailed && systemEmojiTypeface == null) {
            File font = getSystemEmojiFontPathLegacy();
            if (font != null) {
                try {
                    systemEmojiTypeface = Typeface.createFromFile(font);
                } catch (Exception e) {
                    FileLog.e("Failed to load system emoji font", e);
                }
            }
            if (systemEmojiTypeface == null) {
                loadSystemEmojiFailed = true;
            }
        }
        return systemEmojiTypeface;
    }

    @Nullable
    private Typeface getSelectedTypeface() {
        String current = getEmojiPack();
        if (DEFAULT_PACK_ID.equals(current)) {
            return null;
        }
        EmojiPackBase pack = null;
        for (EmojiPackBase candidate : getEmojiPacksInfoAll()) {
            if (Objects.equals(candidate.packId, current)) {
                pack = candidate;
                break;
            }
        }
        if (pack == null || TextUtils.isEmpty(pack.fileLocation)) {
            return null;
        }
        Typeface cached = typefaceCache.get(pack.packId);
        if (cached != null) {
            return cached;
        }
        File emojiFile = new File(pack.fileLocation);
        if (!emojiFile.exists()) {
            return null;
        }
        try {
            Typeface loaded = Typeface.createFromFile(emojiFile);
            typefaceCache.put(pack.packId, loaded);
            return loaded;
        } catch (Exception e) {
            FileLog.e("Failed to load custom emoji font", e);
            return null;
        }
    }

    public String getSelectedPackName() {
        if (EmojiConfig.isUseSystemEmoji()) {
            return "System";
        }
        String selected = getSelectedEmojiPackId();
        for (EmojiPackBase info : emojiPacksInfo) {
            if (info != null && Objects.equals(info.packId, selected)) {
                return info.packName;
            }
        }
        return "Apple";
    }

    public String getSelectedEmojiPackId() {
        String current = getEmojiPack();
        if (DEFAULT_PACK_ID.equals(current)) {
            return DEFAULT_PACK_ID;
        }
        for (File dir : EmojiPackStorage.listPackDirectories(emojiPacksDir)) {
            if (EmojiPackStorage.isValidCustomPack(dir)) {
                String name = dir.getName();
                if (name.startsWith(current) || name.endsWith(current)) {
                    return current;
                }
            }
        }
        return DEFAULT_PACK_ID;
    }

    public void loadEmojisInfo(@Nullable EmojiPacksLoadedListener listener) {
        Utilities.globalQueue.postRunnable(() -> {
            reloadLocalPacks();
            if (listener != null) {
                AndroidUtilities.runOnUIThread(() -> listener.emojiPacksLoaded(null));
            }
        });
    }

    private synchronized void reloadLocalPacks() {
        ArrayList<EmojiPackBase> loaded = new ArrayList<>();
        loaded.add(DEFAULT_APPLE_PACK);
        loaded.addAll(loadCustomEmojiPacks());
        emojiPacksInfo.clear();
        emojiPacksInfo.addAll(loaded);
    }

    public ArrayList<EmojiPackBase> getEmojiPacks() {
        return new ArrayList<>(emojiPacksInfo);
    }

    public ArrayList<EmojiPackBase> getEmojiPacksInfo() {
        ArrayList<EmojiPackBase> builtIn = new ArrayList<>(1);
        builtIn.add(DEFAULT_APPLE_PACK);
        return builtIn;
    }

    public ArrayList<EmojiPackBase> getEmojiCustomPacksInfo() {
        String pendingDelete = pendingDeleteEmojiPackId;
        return emojiPacksInfo.stream()
                .filter(Objects::nonNull)
                .filter(e -> !DEFAULT_PACK_ID.equals(e.getPackId()))
                .filter(e -> !Objects.equals(e.getPackId(), pendingDelete))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    public ArrayList<EmojiPackBase> getEmojiPacksInfoAll() {
        ArrayList<EmojiPackBase> all = new ArrayList<>();
        all.addAll(getEmojiPacksInfo());
        all.addAll(getEmojiCustomPacksInfo());
        return all;
    }

    @Nullable
    public File getCurrentEmojiPackOffline() {
        String current = getEmojiPack();
        if (DEFAULT_PACK_ID.equals(current)) {
            return null;
        }
        for (File dir : EmojiPackStorage.listPackDirectories(emojiPacksDir)) {
            if (EmojiPackStorage.isValidCustomPack(dir)
                    && (dir.getName().startsWith(current) || dir.getName().endsWith(current))) {
                return dir;
            }
        }
        return null;
    }

    public EmojiPackBase getCurrentEmojiPackInfo() {
        String selected = getSelectedEmojiPackId();
        for (EmojiPackBase info : emojiPacksInfo) {
            if (info != null && Objects.equals(info.packId, selected)) {
                return info;
            }
        }
        return DEFAULT_APPLE_PACK;
    }

    @Nullable
    public EmojiPackBase installEmoji(File emojiFile) throws IOException, NoSuchAlgorithmException {
        return installEmoji(emojiFile, true);
    }

    @Nullable
    public EmojiPackBase installEmoji(File emojiFile, boolean checkInstallation)
            throws IOException, NoSuchAlgorithmException {
        String fontName = EmojiPackStorage.stripFileExtension(emojiFile.getName());
        String md5Hex = EmojiPackStorage.computeMd5Hex(emojiFile);

        try (InputStream inputStream = new FileInputStream(emojiFile)) {
            String ttfName = TTFFile.open(inputStream).getFullName();
            if (!TextUtils.isEmpty(ttfName)) {
                fontName = ttfName;
            }
        } catch (IOException e) {
            FileLog.e(e);
        }

        EmojiPackStorage.PackDescriptor installed = EmojiPackStorage.installPackTransactionally(
                emojiPacksDir,
                fontName,
                md5Hex,
                checkInstallation,
                (packDir, targetFontFile, targetPreviewFile) -> {
                    try (FileInputStream in = new FileInputStream(emojiFile)) {
                        AndroidUtilities.copyFile(in, targetFontFile);
                    }
                    Typeface typeface;
                    try {
                        typeface = Typeface.createFromFile(targetFontFile);
                    } catch (RuntimeException e) {
                        FileLog.e("Failed to create typeface from custom emoji font", e);
                        throw new IOException("Invalid or corrupted font file", e);
                    }
                    Bitmap bitmap = drawPreviewBitmap(typeface);
                    try (FileOutputStream out = new FileOutputStream(targetPreviewFile)) {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                    } finally {
                        bitmap.recycle();
                    }
                }
        );

        if (installed == null) {
            return null;
        }
        EmojiPackBase pack = EmojiPackBase.fromDescriptor(installed);
        boolean alreadyPresent = false;
        for (EmojiPackBase existing : emojiPacksInfo) {
            if (existing != null && Objects.equals(existing.packId, pack.packId)) {
                alreadyPresent = true;
                break;
            }
        }
        if (!alreadyPresent) {
            emojiPacksInfo.add(pack);
        }
        return pack;
    }

    private Bitmap drawPreviewBitmap(Typeface typeface) {
        int emojiSize = 73;
        Bitmap bitmap = Bitmap.createBitmap(emojiSize * 2, emojiSize * 2, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        for (int x = 0; x < 2; x++) {
            for (int y = 0; y < 2; y++) {
                int xPos = x * emojiSize;
                int yPos = y * emojiSize;
                String emoji = PREVIEW_EMOJIS[x + y * 2];
                drawEmojiFont(canvas, xPos, yPos, typeface, emoji, emojiSize);
            }
        }
        return bitmap;
    }

    public Bitmap getSystemEmojiPreview() {
        if (systemEmojiPreview == null) {
            systemEmojiPreview = drawPreviewBitmap(getSystemEmojiTypeface());
        }
        return systemEmojiPreview;
    }

    private ArrayList<EmojiPackBase> loadCustomEmojiPacks() {
        List<EmojiPackStorage.PackDescriptor> descriptors = EmojiPackStorage.loadValidCustomPacks(emojiPacksDir);
        ArrayList<EmojiPackBase> customPacks = new ArrayList<>(descriptors.size());
        for (EmojiPackStorage.PackDescriptor descriptor : descriptors) {
            customPacks.add(EmojiPackBase.fromDescriptor(descriptor));
        }

        String current = getEmojiPack();
        if (!DEFAULT_PACK_ID.equals(current)) {
            String resolved = EmojiPackStorage.resolveInstalledPackId(emojiPacksDir, current);
            if (!DEFAULT_PACK_ID.equals(resolved) && !Objects.equals(resolved, current)) {
                emojiPack = EmojiConfig.selectEmojiPack(resolved, false);
            }
        }
        return customPacks;
    }

    public void cancelableDelete(BaseFragment fragment, EmojiPackBase emojiPackBase, OnBulletinAction onUndoBulletinAction) {
        if (emojiPackBulletin != null && pendingDeleteEmojiPackId != null) {
            AlertDialog progressDialog = new AlertDialog(fragment.getParentActivity(), 3);
            emojiPackBulletin.hide(false, 0);
            new Thread(() -> {
                do {
                    SystemClock.sleep(50);
                } while (pendingDeleteEmojiPackId != null);
                AndroidUtilities.runOnUIThread(() -> {
                    progressDialog.dismiss();
                    cancelableDelete(fragment, emojiPackBase, onUndoBulletinAction);
                });
            }).start();
            progressDialog.setCanCancel(false);
            progressDialog.showDelayed(150);
            return;
        }
        pendingDeleteEmojiPackId = emojiPackBase.getPackId();
        onUndoBulletinAction.onPreStart();
        boolean wasSelected = Objects.equals(emojiPackBase.getPackId(), getEmojiPack());
        if (wasSelected) {
            setEmojiPack(DEFAULT_PACK_ID, false);
        }
        EmojiSetBulletinLayout bulletinLayout = new EmojiSetBulletinLayout(
                fragment.getParentActivity(),
                getString(R.string.EmojiSetRemoved),
                LocaleController.formatString(R.string.EmojiSetRemovedInfo, emojiPackBase.getPackName()),
                emojiPackBase,
                fragment.getResourceProvider()
        );
        Bulletin.UndoButton undoButton = new Bulletin.UndoButton(fragment.getParentActivity(), false)
                .setUndoAction(() -> {
                    if (wasSelected) {
                        setEmojiPack(pendingDeleteEmojiPackId, false);
                    }
                    pendingDeleteEmojiPackId = null;
                    onUndoBulletinAction.onUndo();
                })
                .setDelayedAction(() -> new Thread(() -> {
                    deleteEmojiPack(emojiPackBase);
                    reloadEmoji();
                    pendingDeleteEmojiPackId = null;
                }).start());
        bulletinLayout.setButton(undoButton);
        emojiPackBulletin = Bulletin.make(fragment, bulletinLayout, Bulletin.DURATION_LONG).show();
    }

    public void deleteEmojiPack(@Nullable EmojiPackBase emojiPackBase) {
        if (emojiPackBase == null || TextUtils.isEmpty(emojiPackBase.getFileLocation())) {
            return;
        }
        File emojiDir = new File(emojiPackBase.getFileLocation()).getParentFile();
        EmojiPackStorage.deletePackDirectory(emojiDir);
        typefaceCache.remove(emojiPackBase.getPackId());
        emojiPacksInfo.remove(emojiPackBase);
        if (Objects.equals(emojiPackBase.getPackId(), getEmojiPack())) {
            setEmojiPack(DEFAULT_PACK_ID, false);
        }
    }

    public void checkEmojiPacks() {
        reloadLocalPacks();
        String current = getEmojiPack();
        if (DEFAULT_PACK_ID.equals(current)) {
            return;
        }
        if (getCurrentEmojiPackOffline() == null) {
            setEmojiPack(DEFAULT_PACK_ID, false);
        }
        reloadEmoji();
    }

    public static void reloadEmoji() {
        Emoji.reloadEmoji();
        AndroidUtilities.cancelRunOnUIThread(INVALIDATE_UI_RUNNABLE);
        AndroidUtilities.runOnUIThread(INVALIDATE_UI_RUNNABLE);
    }

    public interface EmojiPacksLoadedListener {
        void emojiPacksLoaded(@Nullable String error);
    }

    public interface OnBulletinAction {
        void onPreStart();

        void onUndo();
    }

    public static class EmojiPackBase {
        protected String packName;
        protected String packId;
        protected String fileLocation;
        private String preview;
        protected long fileSize;

        public EmojiPackBase() {
            this(null, null, null, null, 0);
        }

        public EmojiPackBase(String packName, String packId, String fileLocation, String preview, long fileSize) {
            this.packName = packName;
            this.packId = packId;
            this.fileLocation = fileLocation;
            this.preview = preview;
            this.fileSize = fileSize;
        }

        public static EmojiPackBase fromDescriptor(EmojiPackStorage.PackDescriptor descriptor) {
            return new EmojiPackBase(
                    descriptor.packName(),
                    descriptor.packId(),
                    descriptor.fileLocation(),
                    descriptor.previewLocation(),
                    descriptor.fileSize()
            );
        }

        public String getPackName() {
            return packName;
        }

        public String getPackId() {
            return packId;
        }

        public String getFileLocation() {
            return fileLocation;
        }

        public String getPreview() {
            return preview;
        }

        public Long getFileSize() {
            return fileSize;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof EmojiPackBase that)) return false;
            return Objects.equals(packId, that.packId)
                    && Objects.equals(fileLocation, that.fileLocation);
        }

        @Override
        public int hashCode() {
            return Objects.hash(packId, fileLocation);
        }
    }

    @SuppressLint("ViewConstructor")
    public static class EmojiSetBulletinLayout extends Bulletin.TwoLineLayout {
        public EmojiSetBulletinLayout(
                @NonNull Context context,
                String title,
                String description,
                EmojiPackBase data,
                Theme.ResourcesProvider resourcesProvider
        ) {
            super(context, resourcesProvider);
            titleTextView.setText(title);
            subtitleTextView.setText(description);
            imageView.setImage(data.getPreview(), null, null);
        }
    }

    public static boolean containsAppleLogo(CharSequence s) {
        return s != null && TextUtils.indexOf(s, APPLE_LOGO_CHAR) >= 0;
    }

    public static boolean replaceAppleLogo(Spannable s, Paint.FontMetricsInt fontMetrics) {
        boolean replaced = false;
        ColoredImageSpan[] imageSpans = s.getSpans(0, s.length(), ColoredImageSpan.class);
        for (int i = 0, length = s.length(); i < length; i++) {
            if (s.charAt(i) != APPLE_LOGO_CHAR) {
                continue;
            }
            boolean hasImage = false;
            if (imageSpans != null) {
                for (ColoredImageSpan imageSpan : imageSpans) {
                    if (imageSpan != null && s.getSpanStart(imageSpan) == i && s.getSpanEnd(imageSpan) == i + 1) {
                        hasImage = true;
                        break;
                    }
                }
            }
            if (hasImage) {
                continue;
            }
            ColoredImageSpan imageSpan = new ColoredImageSpan(R.drawable.ic_apple_logo);
            imageSpan.setRelativeSize(fontMetrics);
            imageSpan.setScale(APPLE_LOGO_SCALE_X, APPLE_LOGO_SCALE_Y);
            s.setSpan(imageSpan, i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            replaced = true;
        }
        return replaced;
    }

    public static CharSequence removeEmojiSpans(CharSequence title) {
        if (!(title instanceof Spanned)) {
            return title;
        }
        SpannableStringBuilder result = new SpannableStringBuilder(title);
        Emoji.EmojiSpan[] emojiSpans = result.getSpans(0, result.length(), Emoji.EmojiSpan.class);
        for (Emoji.EmojiSpan emojiSpan : emojiSpans) {
            result.removeSpan(emojiSpan);
        }
        return result;
    }
}
