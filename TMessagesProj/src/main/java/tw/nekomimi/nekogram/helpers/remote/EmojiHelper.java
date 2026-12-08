package tw.nekomimi.nekogram.helpers.remote;

import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import tw.nekomimi.nekogram.NekoConfig;

@SuppressWarnings("ResultOfMethodCallIgnored")
public class EmojiHelper {
    public static final String DEFAULT_PACK_ID = "default";
    private static final String EMOJI_FONT_AOSP = "NotoColorEmoji.ttf";
    private static final String EMOJI_PACKS_FILE_DIR;
    private static final Runnable invalidateUiRunnable = () -> NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.emojiLoaded);
    private static final String[] previewEmojis = {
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

    private static volatile EmojiHelper Instance;
    private static TextPaint textPaint;

    private final HashMap<String, Typeface> typefaceCache = new HashMap<>();
    private final CopyOnWriteArrayList<EmojiPackBase> emojiPacksInfo = new CopyOnWriteArrayList<>();
    private final SharedPreferences preferences = ApplicationLoader.applicationContext.getSharedPreferences("nekoemojis", Context.MODE_PRIVATE);

    private String emojiPack;
    private static Typeface systemEmojiTypeface;
    private Bitmap systemEmojiPreview;
    private static boolean loadSystemEmojiFailed = false;
    private String pendingDeleteEmojiPackId;
    private Bulletin emojiPackBulletin;

    static {
        var files = ApplicationLoader.applicationContext.getExternalFilesDir(null);
        if (files != null) {
            EMOJI_PACKS_FILE_DIR = files.getAbsolutePath() + "/emojis/";
        } else {
            EMOJI_PACKS_FILE_DIR = ApplicationLoader.applicationContext.getFilesDir().getAbsolutePath() + "/emojis/";
        }
    }

    private EmojiHelper() {
        String stored = preferences.getString("emoji_pack", DEFAULT_PACK_ID);
        emojiPack = TextUtils.isEmpty(stored) ? DEFAULT_PACK_ID : stored;
        emojiPacksInfo.add(DEFAULT_APPLE_PACK);
    }

    public static EmojiHelper getInstance() {
        EmojiHelper localInstance = Instance;
        if (localInstance == null) {
            synchronized (EmojiHelper.class) {
                localInstance = Instance;
                if (localInstance == null) {
                    Instance = localInstance = new EmojiHelper();
                }
                return localInstance;
            }
        }
        return localInstance;
    }

    public static File getSystemEmojiFontPathLegacy() {
        try (var br = new BufferedReader(new FileReader("/system/etc/fonts.xml"))) {
            String line;
            var ignored = false;
            while ((line = br.readLine()) != null) {
                var trimmed = line.trim();
                if (trimmed.startsWith("<family") && trimmed.contains("ignore=\"true\"")) {
                    ignored = true;
                } else if (trimmed.startsWith("</family>")) {
                    ignored = false;
                } else if (trimmed.startsWith("<font") && !ignored) {
                    var start = trimmed.indexOf(">");
                    var end = trimmed.indexOf("<", 1);
                    if (start > 0 && end > 0) {
                        var font = trimmed.substring(start + 1, end);
                        if (font.toLowerCase().contains("emoji")) {
                            File file = new File("/system/fonts/" + font);
                            if (file.exists()) {
                                FileLog.d("emoji font file fonts.xml = " + font);
                                return file;
                            }
                        }
                    }
                }
            }
            br.close();

            var fileAOSP = new File("/system/fonts/" + EMOJI_FONT_AOSP);
            if (fileAOSP.exists()) {
                return fileAOSP;
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return null;
    }

    private static ArrayList<File> getAllEmojis() {
        ArrayList<File> emojis = new ArrayList<>();
        File emojiDir = new File(EMOJI_PACKS_FILE_DIR);
        if (emojiDir.exists()) {
            File[] files = emojiDir.listFiles();
            if (files != null) {
                for (File file : files) {
                    if (file.isDirectory()) {
                        emojis.add(file);
                    }
                }
            }
        }
        return emojis;
    }

    private static long calculateFolderSize(File directory) {
        long length = 0;
        File[] files = directory.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isFile()) {
                    length += file.length();
                } else {
                    length += calculateFolderSize(file);
                }
            }
        }
        return length;
    }

    public static boolean isValidCustomPack(File file) {
        String packName = file.getName();
        int lastIndexOf = packName.lastIndexOf("_v");
        if (lastIndexOf == -1) {
            return false;
        }
        packName = packName.substring(0, lastIndexOf);
        return new File(file, packName + ".ttf").exists() && new File(file, "preview.png").exists();
    }

    @SuppressWarnings("ResultOfMethodCallIgnored")
    public static void deleteFolder(File input) {
        File[] files = input.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    deleteFolder(file);
                } else {
                    file.delete();
                }
            }
        }
        input.delete();
    }

    public static void mkDirs() {
        File emojiDir = new File(EMOJI_PACKS_FILE_DIR);
        if (!emojiDir.exists()) {
            emojiDir.mkdirs();
        }
    }

    public static boolean isValidEmojiPack(File path) {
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
        var fm = textPaint.getFontMetricsInt();
        var textHeight = fm.descent - fm.ascent;
        var baseline = y + (emojiSize - textHeight) / 2f - fm.ascent;
        var centerX = x + emojiSize / 2f;
        canvas.drawText(emoji, centerX, baseline, textPaint);
    }

    public Long getEmojiSize() {
        String current = getEmojiPack();
        return getAllEmojis().parallelStream()
                .filter(file -> DEFAULT_PACK_ID.equals(current) || !(file.getName().startsWith(current) || file.getName().endsWith(current)))
                .filter(file -> !isValidCustomPack(file))
                .map(EmojiHelper::calculateFolderSize)
                .reduce(0L, Long::sum);
    }

    public void deleteAll() {
        String current = getEmojiPack();
        getAllEmojis().parallelStream()
                .filter(file -> DEFAULT_PACK_ID.equals(current) || !(file.getName().startsWith(current) || file.getName().endsWith(current)))
                .filter(file -> !isValidCustomPack(file))
                .forEach(EmojiHelper::deleteFolder);
    }

    public String getEmojiPack() {
        return TextUtils.isEmpty(emojiPack) ? DEFAULT_PACK_ID : emojiPack;
    }

    public void setEmojiPack(String pack) {
        setEmojiPack(pack, true);
    }

    public void setEmojiPack(String pack, boolean manually) {
        emojiPack = TextUtils.isEmpty(pack) ? DEFAULT_PACK_ID : pack;
        preferences.edit().putString("emoji_pack", emojiPack).apply();
        if (manually && NekoConfig.useSystemEmoji.Bool()) {
            NekoConfig.useSystemEmoji.setConfigBool(false);
        }
    }

    public Typeface getCurrentTypeface() {
        if (NekoConfig.useSystemEmoji.Bool()) {
            return getSystemEmojiTypeface();
        } else {
            return getSelectedTypeface();
        }
    }

    public static Typeface getSystemEmojiTypeface() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return null;
        }
        if (!loadSystemEmojiFailed && systemEmojiTypeface == null) {
            var font = getSystemEmojiFontPathLegacy();
            if (font != null) {
                try {
                    systemEmojiTypeface = Typeface.createFromFile(font);
                } catch (Exception e) {
                    FileLog.e("Failed to load system emoji font: " + font.getAbsolutePath(), e);
                }
            }
            if (systemEmojiTypeface == null) {
                loadSystemEmojiFailed = true;
            }
        }
        return systemEmojiTypeface;
    }

    private Typeface getSelectedTypeface() {
        String current = getEmojiPack();
        if (DEFAULT_PACK_ID.equals(current)) {
            return null;
        }
        EmojiPackBase pack = getEmojiPacksInfoAll()
                .parallelStream()
                .filter(emojiPackInfo -> Objects.equals(emojiPackInfo.packId, current))
                .findFirst()
                .orElse(null);
        if (pack == null || TextUtils.isEmpty(pack.fileLocation)) {
            return null;
        }
        Typeface typeface;
        if (!typefaceCache.containsKey(pack.packId)) {
            File emojiFile = new File(pack.fileLocation);
            if (!emojiFile.exists()) {
                return null;
            }
            try {
                typeface = Typeface.createFromFile(emojiFile);
                typefaceCache.put(pack.packId, typeface);
            } catch (Exception e) {
                FileLog.e("Failed to load emoji font: " + pack.fileLocation, e);
                return null;
            }
        } else {
            typeface = typefaceCache.get(pack.packId);
        }
        return typeface;
    }

    public String getSelectedPackName() {
        if (NekoConfig.useSystemEmoji.Bool()) return "System";
        String selected = getSelectedEmojiPackId();
        return emojiPacksInfo
                .parallelStream()
                .filter(emojiPackInfo -> Objects.equals(emojiPackInfo.packId, selected))
                .findFirst()
                .map(e -> e.packName)
                .orElse("Apple");
    }

    public String getSelectedEmojiPackId() {
        String current = getEmojiPack();
        if (DEFAULT_PACK_ID.equals(current)) {
            return DEFAULT_PACK_ID;
        }
        return getAllEmojis()
                .parallelStream()
                .filter(EmojiHelper::isValidCustomPack)
                .map(File::getName)
                .anyMatch(name -> name.startsWith(current) || name.endsWith(current))
                ? current : DEFAULT_PACK_ID;
    }

    public void loadEmojisInfo(EmojiPacksLoadedListener listener) {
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
        return emojiPacksInfo.parallelStream()
                .filter(Objects::nonNull)
                .filter(e -> !DEFAULT_PACK_ID.equals(e.getPackId()))
                .filter(e -> !Objects.equals(e.getPackId(), pendingDeleteEmojiPackId))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    public ArrayList<EmojiPackBase> getEmojiPacksInfoAll() {
        ArrayList<EmojiPackBase> newList = new ArrayList<>();
        newList.addAll(getEmojiPacksInfo());
        newList.addAll(getEmojiCustomPacksInfo());
        return newList;
    }

    public boolean isInstalledOffline(String emojiID) {
        if (TextUtils.isEmpty(emojiID) || DEFAULT_PACK_ID.equals(emojiID)) {
            return false;
        }
        return !getAllVersions(emojiID, -1).isEmpty();
    }

    public ArrayList<File> getAllVersions(String emojiID) {
        return getAllVersions(emojiID, -1);
    }

    public File getCurrentEmojiPackOffline() {
        String current = getEmojiPack();
        if (DEFAULT_PACK_ID.equals(current)) {
            return null;
        }
        return getAllVersions(current)
                .parallelStream()
                .filter(EmojiHelper::isValidCustomPack)
                .findFirst()
                .orElse(null);
    }

    public ArrayList<File> getAllVersions(String emojiID, int version) {
        if (TextUtils.isEmpty(emojiID) || DEFAULT_PACK_ID.equals(emojiID)) {
            return new ArrayList<>();
        }
        return getAllEmojis().parallelStream()
                .filter(file -> file.getName().startsWith(emojiID) || file.getName().endsWith(emojiID))
                .filter(file -> version == -1 || !file.getName().endsWith("_v" + version))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    public EmojiPackBase getCurrentEmojiPackInfo() {
        var selected = getSelectedEmojiPackId();
        return emojiPacksInfo.parallelStream()
                .filter(emojiPackInfo -> emojiPackInfo != null && Objects.equals(emojiPackInfo.packId, selected))
                .findFirst()
                .orElse(DEFAULT_APPLE_PACK);
    }

    public EmojiPackBase installEmoji(File emojiFile) throws Exception {
        return installEmoji(emojiFile, true);
    }

    public EmojiPackBase installEmoji(File emojiFile, boolean checkInstallation) throws IOException, NoSuchAlgorithmException {
        String fontName = emojiFile.getName();
        int dotIndex = fontName.lastIndexOf('.');
        if (dotIndex != -1) {
            fontName = fontName.substring(0, dotIndex);
        }

        MessageDigest md = MessageDigest.getInstance("MD5");
        try (FileInputStream inputStream = new FileInputStream(emojiFile)) {
            byte[] dataBytes = new byte[4 * 1024];
            int nread;
            while ((nread = inputStream.read(dataBytes)) != -1) {
                md.update(dataBytes, 0, nread);
            }
        }
        byte[] mdBytes = md.digest();
        StringBuilder sb = new StringBuilder();
        for (byte mdByte : mdBytes) {
            sb.append(Integer.toString((mdByte & 0xff) + 0x100, 16).substring(1));
        }

        try (InputStream inputStream = new FileInputStream(emojiFile)) {
            String tmpFontName = TTFFile.open(inputStream).getFullName();
            if (tmpFontName != null) {
                fontName = tmpFontName;
            }
        } catch (IOException e) {
            FileLog.e(e);
        }
        File emojiDir = new File(EMOJI_PACKS_FILE_DIR + fontName + "_v" + sb);
        boolean isAlreadyInstalled = getAllEmojis().parallelStream()
                .filter(EmojiHelper::isValidCustomPack)
                .anyMatch(file -> file.getName().endsWith(sb.toString()));
        if (isAlreadyInstalled) {
            if (checkInstallation) {
                return null;
            } else {
                EmojiPackBase emojiPackBase = new EmojiPackBase();
                emojiPackBase.loadFromFile(emojiDir);
                return emojiPackBase;
            }
        }
        emojiDir.mkdirs();
        File emojiFont = new File(emojiDir, fontName + ".ttf");
        try (FileInputStream inputStream = new FileInputStream(emojiFile)) {
            AndroidUtilities.copyFile(inputStream, emojiFont);
        }
        Typeface typeface;
        try {
            typeface = Typeface.createFromFile(emojiFont);
        } catch (RuntimeException e) {
            FileLog.e("Failed to create typeface from emoji font: " + emojiFont.getAbsolutePath(), e);
            throw new IOException("Invalid or corrupted font file", e);
        }
        Bitmap bitmap = drawPreviewBitmap(typeface);
        File emojiPreview = new File(emojiDir, "preview.png");
        try (FileOutputStream outputStream = new FileOutputStream(emojiPreview)) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream);
        }
        EmojiPackBase emojiPackBase = new EmojiPackBase();
        emojiPackBase.loadFromFile(emojiDir);
        emojiPacksInfo.add(emojiPackBase);
        return emojiPackBase;
    }

    private Bitmap drawPreviewBitmap(Typeface typeface) {
        int emojiSize = 73;
        Bitmap bitmap = Bitmap.createBitmap(emojiSize * 2, emojiSize * 2, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        for (int x = 0; x < 2; x++) {
            for (int y = 0; y < 2; y++) {
                int xPos = x * emojiSize;
                int yPos = y * emojiSize;
                String emoji = previewEmojis[x + y * 2];
                EmojiHelper.drawEmojiFont(
                        canvas,
                        xPos,
                        yPos,
                        typeface,
                        emoji,
                        emojiSize
                );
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
        ArrayList<EmojiPackBase> customPacks = getAllEmojis().parallelStream()
                .filter(EmojiHelper::isValidCustomPack)
                .sorted(Comparator.comparingLong(File::lastModified))
                .map(file -> {
                    EmojiPackBase emojiPackBase = new EmojiPackBase();
                    emojiPackBase.loadFromFile(file);
                    return emojiPackBase;
                })
                .collect(Collectors.toCollection(ArrayList::new));

        String current = getEmojiPack();
        if (!DEFAULT_PACK_ID.equals(current)) {
            boolean matched = customPacks.stream().anyMatch(p -> Objects.equals(p.getPackId(), current));
            if (!matched) {
                for (File f : getAllEmojis()) {
                    if (isValidCustomPack(f)) {
                        String name = f.getName();
                        if (name.endsWith(current) || name.startsWith(current)) {
                            EmojiPackBase pm = new EmojiPackBase();
                            pm.loadFromFile(f);
                            String newPackId = pm.getPackId();
                            preferences.edit().putString("emoji_pack", newPackId).apply();
                            emojiPack = newPackId;
                            break;
                        }
                    }
                }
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
            EmojiHelper.getInstance().setEmojiPack(DEFAULT_PACK_ID, false);
        }
        EmojiSetBulletinLayout bulletinLayout = new EmojiSetBulletinLayout(
                fragment.getParentActivity(),
                getString(R.string.EmojiSetRemoved),
                LocaleController.formatString(R.string.EmojiSetRemovedInfo, emojiPackBase.getPackName()),
                emojiPackBase,
                null
        );
        Bulletin.UndoButton undoButton = new Bulletin.UndoButton(fragment.getParentActivity(), false).setUndoAction(() -> {
            if (wasSelected) {
                EmojiHelper.getInstance().setEmojiPack(pendingDeleteEmojiPackId, false);
            }
            pendingDeleteEmojiPackId = null;
            onUndoBulletinAction.onUndo();
        }).setDelayedAction(() -> new Thread(() -> {
            deleteEmojiPack(emojiPackBase);
            reloadEmoji();
            pendingDeleteEmojiPackId = null;
        }).start());
        bulletinLayout.setButton(undoButton);
        emojiPackBulletin = Bulletin.make(fragment, bulletinLayout, Bulletin.DURATION_LONG).show();
    }

    public void deleteEmojiPack(EmojiPackBase emojiPackBase) {
        if (emojiPackBase == null || TextUtils.isEmpty(emojiPackBase.getFileLocation())) {
            return;
        }
        File emojiDir = new File(emojiPackBase.getFileLocation()).getParentFile();
        if (emojiDir != null && emojiDir.exists()) {
            File[] files = emojiDir.listFiles();
            if (files != null) {
                for (File file : files) {
                    file.delete();
                }
            }
            emojiDir.delete();
        }
        typefaceCache.remove(emojiPackBase.getPackId());
        emojiPacksInfo.remove(emojiPackBase);
        if (Objects.equals(emojiPackBase.getPackId(), getEmojiPack())) {
            EmojiHelper.getInstance().setEmojiPack(DEFAULT_PACK_ID, false);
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
        AndroidUtilities.cancelRunOnUIThread(invalidateUiRunnable);
        AndroidUtilities.runOnUIThread(invalidateUiRunnable);
    }

    public interface EmojiPacksLoadedListener {
        void emojiPacksLoaded(String error);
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

        public void loadFromFile(File file) {
            String fileName = file.getName();
            int versionSep = fileName.lastIndexOf("_v");
            if (versionSep == -1) {
                packName = fileName;
                packId = fileName;
            } else {
                packName = fileName.substring(0, versionSep);
                packId = packName;
            }
            File fileFont = new File(file, packName + ".ttf");
            fileLocation = fileFont.getAbsolutePath();
            preview = file.getAbsolutePath() + "/preview.png";
            fileSize = fileFont.length();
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
    }

    @SuppressLint("ViewConstructor")
    public static class EmojiSetBulletinLayout extends Bulletin.TwoLineLayout {
        public EmojiSetBulletinLayout(@NonNull Context context, String title, String description, EmojiHelper.EmojiPackBase data, Theme.ResourcesProvider resourcesProvider) {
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
