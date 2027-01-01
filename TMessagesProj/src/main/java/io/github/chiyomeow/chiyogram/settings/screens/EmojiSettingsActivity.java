package io.github.chiyomeow.chiyogram.settings.screens;

import static org.telegram.messenger.LocaleController.getString;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.SimpleActionBarMenu;
import org.telegram.ui.ActionBar.SimpleActionBarMenuItem;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ChatAttachAlert;
import org.telegram.ui.Components.ChatAttachAlertDocumentLayout;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import io.github.chiyomeow.chiyogram.features.appearance.emoji.EmojiConfig;
import io.github.chiyomeow.chiyogram.features.appearance.emoji.EmojiPackManager;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.EmojiSetCell;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;

/**
 * Modern Telegram-Core-native Emoji Sets settings screen built on {@link BaseChiyoSettingsActivity}
 * ({@code UniversalFragment} + {@code SimpleActionBar} + sectioned cards), replacing legacy
 * {@code NekoEmojiSettingsActivity}.
 */
public class EmojiSettingsActivity extends BaseChiyoSettingsActivity
        implements EmojiPackManager.EmojiPacksLoadedListener,
        ChatAttachAlertDocumentLayout.DocumentSelectActivityDelegate {

    public static final String SCREEN_KEY = "emoji";
    public static final int BASE_GUID = 19600;

    private static final int MENU_SHARE = 1;
    private static final int MENU_DELETE = 2;

    private static final int ID_USE_SYSTEM_EMOJI = 1;
    private static final int ID_ADD_CUSTOM_EMOJI = 2;
    private static final int ID_CUSTOM_PACK_BASE = 1000;
    private static final int ID_BUILTIN_PACK_BASE = 2000;

    public static final SettingsSearchIndex.ScreenDescriptor SEARCH_DESCRIPTOR =
            new SettingsSearchIndex.ScreenDescriptor(
                    SCREEN_KEY,
                    Collections.emptyList(),
                    BASE_GUID,
                    R.drawable.msg_emoji_smiles,
                    R.string.EmojiSets,
                    Arrays.asList(
                            new SettingsSearchIndex.RowDescriptor("useSystemEmoji", R.string.EmojiUseDefault, 1),
                            new SettingsSearchIndex.RowDescriptor("customEmojiAdd", R.string.AddEmojiSet, 2)
                    ),
                    EmojiSettingsActivity::new
            );

    private final ArrayList<EmojiPackManager.EmojiPackBase> builtInPacks = new ArrayList<>();
    private final ArrayList<EmojiPackManager.EmojiPackBase> customPacks = new ArrayList<>();
    private final Set<String> selectedPackIds = new LinkedHashSet<>();

    @Nullable
    private SimpleActionBarMenuItem shareMenuItem;
    @Nullable
    private SimpleActionBarMenuItem deleteMenuItem;
    @Nullable
    private ChatAttachAlert chatAttachAlert;
    @Nullable
    private AlertDialog progressDialog;

    @Override
    protected String getSettingsPrefix() {
        return SCREEN_KEY;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.EmojiSets);
    }

    @Override
    public boolean onFragmentCreate() {
        EmojiPackManager.getInstance().loadEmojisInfo(this);
        return super.onFragmentCreate();
    }

    @Override
    protected void onViewCreated(Context context) {
        if (simpleActionBar != null) {
            SimpleActionBarMenu menu = simpleActionBar.createMenu();
            shareMenuItem = menu.addItem(MENU_SHARE, R.drawable.msg_share);
            deleteMenuItem = menu.addItem(MENU_DELETE, R.drawable.msg_delete);
            updateSelectionMenuUi();
        }
    }

    @Override
    protected void onActionBarItemClick(int id) {
        if (id == MENU_SHARE || id == MENU_DELETE) {
            processSelectionMenu(id);
        }
    }

    @Override
    public boolean onBackPressed(boolean invoked) {
        if (!selectedPackIds.isEmpty()) {
            if (invoked) {
                clearSelected();
            }
            return false;
        }
        return super.onBackPressed(invoked);
    }

    @Override
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        refreshPackLists();
        boolean useSystem = EmojiConfig.isUseSystemEmoji();
        String selectedPackId = EmojiPackManager.getInstance().getSelectedEmojiPackId();
        boolean hasSelection = !selectedPackIds.isEmpty();

        items.add(SettingsItems.header(getString(R.string.General)));
        addRow(items,
                SettingsItems.toggle(ID_USE_SYSTEM_EMOJI, getString(R.string.EmojiUseDefault), useSystem),
                "useSystemEmoji",
                EmojiConfig.USE_SYSTEM_EMOJI);
        items.add(SettingsItems.shadow(null));

        items.add(SettingsItems.header(getString(R.string.MyEmojiSets)));
        for (int i = 0; i < customPacks.size(); i++) {
            EmojiPackManager.EmojiPackBase pack = customPacks.get(i);
            boolean isMultiSelected = selectedPackIds.contains(pack.getPackId());
            boolean isChecked = !hasSelection && !useSystem && pack.getPackId().equals(selectedPackId);
            items.add(EmojiSetCell.Factory.of(ID_CUSTOM_PACK_BASE + i, pack, isChecked, isMultiSelected));
        }
        addRow(items,
                UItem.asButton(ID_ADD_CUSTOM_EMOJI, R.drawable.msg_add, getString(R.string.AddEmojiSet)).accent(),
                "customEmojiAdd",
                null);
        items.add(SettingsItems.shadow(getString(R.string.CustomEmojiSetHint)));

        items.add(SettingsItems.header(getString(R.string.EmojiSets)));
        for (int i = 0; i < builtInPacks.size(); i++) {
            EmojiPackManager.EmojiPackBase pack = builtInPacks.get(i);
            boolean isChecked = !hasSelection && !useSystem && pack.getPackId().equals(selectedPackId);
            addRow(items,
                    EmojiSetCell.Factory.of(ID_BUILTIN_PACK_BASE + i, pack, isChecked, false),
                    pack.getPackId(),
                    null);
        }
        items.add(SettingsItems.shadow(getString(R.string.EmojiSetHint)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        if (item.id == ID_USE_SYSTEM_EMOJI) {
            EmojiConfig.toggleUseSystemEmoji();
            EmojiPackManager.reloadEmoji();
            updateItems(true);
        } else if (item.id == ID_ADD_CUSTOM_EMOJI) {
            if (getParentActivity() == null) {
                return;
            }
            chatAttachAlert = new ChatAttachAlert(getParentActivity(), this, false, false);
            chatAttachAlert.setEmojiPicker();
            chatAttachAlert.init();
            chatAttachAlert.show();
        } else if (item.id >= ID_CUSTOM_PACK_BASE && item.id < ID_BUILTIN_PACK_BASE) {
            EmojiPackManager.EmojiPackBase pack = (EmojiPackManager.EmojiPackBase) item.object;
            if (pack == null) {
                return;
            }
            if (!selectedPackIds.isEmpty()) {
                toggleSelected(pack.getPackId());
            } else if (!item.checked) {
                EmojiPackManager.getInstance().setEmojiPack(pack.getPackId());
                EmojiPackManager.reloadEmoji();
                updateItems(true);
            }
        } else if (item.id >= ID_BUILTIN_PACK_BASE) {
            if (!selectedPackIds.isEmpty() || item.checked) {
                return;
            }
            EmojiPackManager.EmojiPackBase pack = (EmojiPackManager.EmojiPackBase) item.object;
            if (pack == null) {
                return;
            }
            EmojiPackManager.getInstance().setEmojiPack(pack.getPackId());
            EmojiPackManager.reloadEmoji();
            updateItems(true);
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (item != null && item.id >= ID_CUSTOM_PACK_BASE && item.id < ID_BUILTIN_PACK_BASE) {
            EmojiPackManager.EmojiPackBase pack = (EmojiPackManager.EmojiPackBase) item.object;
            if (pack == null) {
                return false;
            }
            if (!selectedPackIds.isEmpty()) {
                toggleSelected(pack.getPackId());
                return true;
            }
            ItemOptions options = ItemOptions.makeOptions(this, view);
            if (listView != null) {
                options.setScrimViewBackground(listView.getClipBackground(view));
            }
            options.add(R.drawable.msg_select, getString(R.string.Select), () -> toggleSelected(pack.getPackId()));
            options.add(R.drawable.msg_share, getString(R.string.ShareFile), () -> sharePacks(Collections.singletonList(pack)));
            options.add(R.drawable.msg_delete, getString(R.string.Delete), true, () -> deleteSinglePack(pack));
            options.show();
            return true;
        }
        return super.onLongClick(item, view, position, x, y);
    }

    @Override
    public void emojiPacksLoaded(@Nullable String error) {
        if (error != null) {
            if (BulletinFactory.canShowBulletin(this)) {
                BulletinFactory.of(this).createErrorBulletin(error).show();
            }
        } else {
            updateItems(true);
        }
    }

    @Override
    public void didSelectFiles(
            ArrayList<String> files,
            String caption,
            ArrayList<TLRPC.MessageEntity> captionEntities,
            ArrayList<MessageObject> fMessages,
            boolean notify,
            int scheduleDate,
            int scheduleRepeatPeriod,
            long effectId,
            boolean invertMedia,
            long payStars
    ) {
        ArrayList<File> filesToUpload = new ArrayList<>();
        for (String file : files) {
            File f = new File(file);
            if (f.exists()) {
                filesToUpload.add(f);
            }
        }
        processFiles(filesToUpload);
    }

    @Override
    public void startDocumentSelectActivity() {
        try {
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            intent.setType("font/*");
            startActivityForResult(intent, 21);
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        if (requestCode != 21 || data == null || chatAttachAlert == null || getParentActivity() == null) {
            return;
        }
        progressDialog = new AlertDialog(getParentActivity(), 3);
        progressDialog.setCanCancel(false);
        progressDialog.showDelayed(300);

        Utilities.globalQueue.postRunnable(() -> {
            if (chatAttachAlert == null || progressDialog == null) {
                return;
            }
            ArrayList<File> files = new ArrayList<>();
            if (data.getData() != null) {
                File file = copyFileToCache(data.getData());
                if (chatAttachAlert.getDocumentLayout().isEmojiFont(file)) {
                    files.add(file);
                }
            } else if (data.getClipData() != null) {
                ClipData clipData = data.getClipData();
                for (int i = 0; i < clipData.getItemCount(); i++) {
                    File file = copyFileToCache(clipData.getItemAt(i).getUri());
                    if (chatAttachAlert.getDocumentLayout().isEmojiFont(file)) {
                        files.add(file);
                    } else {
                        files.clear();
                        break;
                    }
                }
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (!files.isEmpty()) {
                    if (chatAttachAlert != null) {
                        chatAttachAlert.dismiss();
                    }
                    processFiles(files);
                } else if (progressDialog != null) {
                    progressDialog.dismiss();
                    progressDialog = null;
                }
            });
        });
    }

    private void processFiles(ArrayList<File> files) {
        if (files == null || files.isEmpty() || getParentActivity() == null) {
            return;
        }
        if (progressDialog == null) {
            progressDialog = new AlertDialog(getParentActivity(), 3);
            progressDialog.setCanCancel(false);
            progressDialog.showDelayed(300);
        }
        Utilities.globalQueue.postRunnable(() -> {
            for (File file : files) {
                try {
                    EmojiPackManager.getInstance().installEmoji(file);
                } catch (Exception e) {
                    FileLog.e("Emoji Font install failed", e);
                }
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (progressDialog != null) {
                    progressDialog.dismiss();
                    progressDialog = null;
                }
                updateItems(true);
            });
        });
    }

    @Nullable
    private File copyFileToCache(Uri uri) {
        Context ctx = getParentActivity();
        if (ctx == null) {
            return null;
        }
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) {
                return null;
            }
            String fileName = MediaController.getFileName(uri);
            File sharingDirectory = AndroidUtilities.getSharingDirectory();
            if (!sharingDirectory.exists() && !sharingDirectory.mkdirs()) {
                return null;
            }
            String safeName = fileName == null
                    ? "Emoji.ttf"
                    : new File(fileName).getName();
            File dest = new File(sharingDirectory, safeName);
            AndroidUtilities.copyFile(is, dest);
            return dest;
        } catch (IOException e) {
            FileLog.e(e);
            return null;
        }
    }

    private void refreshPackLists() {
        builtInPacks.clear();
        customPacks.clear();
        builtInPacks.addAll(EmojiPackManager.getInstance().getEmojiPacksInfo());
        customPacks.addAll(EmojiPackManager.getInstance().getEmojiCustomPacksInfo());
        selectedPackIds.retainAll(collectCustomPackIds());
        updateSelectionMenuUi();
    }

    private Set<String> collectCustomPackIds() {
        Set<String> ids = new LinkedHashSet<>(customPacks.size());
        for (EmojiPackManager.EmojiPackBase pack : customPacks) {
            if (pack != null && pack.getPackId() != null) {
                ids.add(pack.getPackId());
            }
        }
        return ids;
    }

    private void toggleSelected(String packId) {
        if (!selectedPackIds.remove(packId)) {
            selectedPackIds.add(packId);
        }
        updateSelectionMenuUi();
        updateItems(true);
    }

    private void clearSelected() {
        selectedPackIds.clear();
        updateSelectionMenuUi();
        updateItems(true);
    }

    private void updateSelectionMenuUi() {
        int count = selectedPackIds.size();
        int visibility = count > 0 ? View.VISIBLE : View.GONE;
        if (shareMenuItem != null) {
            shareMenuItem.setVisibility(visibility);
        }
        if (deleteMenuItem != null) {
            deleteMenuItem.setVisibility(visibility);
        }
        if (simpleActionBar != null) {
            simpleActionBar.setTitle(count > 0 ? String.valueOf(count) : getString(R.string.EmojiSets));
        }
    }

    private void processSelectionMenu(int which) {
        ArrayList<EmojiPackManager.EmojiPackBase> selected = new ArrayList<>();
        for (EmojiPackManager.EmojiPackBase pack : customPacks) {
            if (selectedPackIds.contains(pack.getPackId())) {
                selected.add(pack);
            }
        }
        if (selected.isEmpty()) {
            return;
        }
        if (which == MENU_SHARE) {
            sharePacks(selected);
            clearSelected();
            return;
        }
        if (selected.size() == 1) {
            clearSelected();
            deleteSinglePack(selected.get(0));
            return;
        }
        if (getParentActivity() == null) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity(), getResourceProvider());
        builder.setTitle(LocaleController.formatString(
                R.string.DeleteStickerSetsAlertTitle,
                LocaleController.formatString(R.string.DeleteEmojiSets, selected.size())
        ));
        builder.setMessage(getString(R.string.DeleteEmojiSetsMessage));
        builder.setPositiveButton(getString(R.string.Delete), (dialog, which1) -> {
            AlertDialog progress = new AlertDialog(getParentActivity(), 3);
            Utilities.globalQueue.postRunnable(() -> {
                for (EmojiPackManager.EmojiPackBase pack : selected) {
                    EmojiPackManager.getInstance().deleteEmojiPack(pack);
                }
                AndroidUtilities.runOnUIThread(() -> {
                    progress.dismiss();
                    clearSelected();
                    EmojiPackManager.reloadEmoji();
                });
            });
            progress.setCanCancel(false);
            progress.showDelayed(300);
        });
        builder.setNegativeButton(getString(R.string.Cancel), null);
        AlertDialog dialog = builder.create();
        showDialog(dialog);
        dialog.redPositive();
    }

    private void sharePacks(java.util.List<EmojiPackManager.EmojiPackBase> packs) {
        Context context = getParentActivity();
        if (context == null || packs.isEmpty()) {
            return;
        }
        Intent intent = new Intent();
        intent.setType("font/ttf");
        if (packs.size() == 1) {
            intent.setAction(Intent.ACTION_SEND);
            Uri uri = FileProvider.getUriForFile(
                    context,
                    ApplicationLoader.getApplicationId() + ".provider",
                    new File(packs.get(0).getFileLocation())
            );
            intent.putExtra(Intent.EXTRA_STREAM, uri);
        } else {
            intent.setAction(Intent.ACTION_SEND_MULTIPLE);
            ArrayList<Uri> uriList = new ArrayList<>(packs.size());
            for (EmojiPackManager.EmojiPackBase pack : packs) {
                uriList.add(FileProvider.getUriForFile(
                        context,
                        ApplicationLoader.getApplicationId() + ".provider",
                        new File(pack.getFileLocation())
                ));
            }
            intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uriList);
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        context.startActivity(Intent.createChooser(intent, getString(R.string.ShareFile)));
    }

    private void deleteSinglePack(EmojiPackManager.EmojiPackBase pack) {
        EmojiPackManager.getInstance().cancelableDelete(this, pack, new EmojiPackManager.OnBulletinAction() {
            @Override
            public void onPreStart() {
                updateItems(true);
            }

            @Override
            public void onUndo() {
                updateItems(true);
            }
        });
    }
}
