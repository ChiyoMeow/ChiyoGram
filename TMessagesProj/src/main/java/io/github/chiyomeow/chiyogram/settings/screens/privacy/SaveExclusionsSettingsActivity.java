package io.github.chiyomeow.chiyogram.settings.screens.privacy;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.UserCell;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;
import org.telegram.ui.DialogsActivity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedPreferences;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;

/**
 * Modern Telegram-Core-native account-isolated deleted-message exclusion list built on
 * {@link BaseChiyoSettingsActivity}, replacing legacy {@code AyuSaveExclusionsActivity}.
 */
public class SaveExclusionsSettingsActivity extends BaseChiyoSettingsActivity {

    public static final String SCREEN_KEY = "save_exclusions";
    public static final int BASE_GUID = 19900;

    private static final int ID_ADD_EXCLUSION = 1;
    private static final int ID_EXCLUDED_BASE = 1000;

    public static final SettingsSearchIndex.ScreenDescriptor SEARCH_DESCRIPTOR =
            new SettingsSearchIndex.ScreenDescriptor(
                    SCREEN_KEY,
                    Collections.emptyList(),
                    BASE_GUID,
                    R.drawable.msg_delete_24_solar,
                    R.string.SaveExclusions,
                    Collections.singletonList(
                            new SettingsSearchIndex.RowDescriptor("SaveExclusionsAdd", R.string.SaveExclusions, 1)
                    ),
                    SaveExclusionsSettingsActivity::new
            );

    private final ArrayList<Long> excludedDialogIds = new ArrayList<>();
    private final HashMap<Long, TLObject> resolvedPeers = new HashMap<>();

    @Override
    protected String getSettingsPrefix() {
        return SCREEN_KEY;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.SaveExclusions);
    }

    @Override
    public boolean onFragmentCreate() {
        reloadExclusions();
        return super.onFragmentCreate();
    }

    private void reloadExclusions() {
        excludedDialogIds.clear();
        List<Long> ids = SaveDeletedPreferences.getExcludedDialogIds(currentAccount);
        excludedDialogIds.addAll(ids);
        resolveMissingPeers();
    }

    private void resolveMissingPeers() {
        ArrayList<Long> missing = new ArrayList<>();
        for (Long dialogId : excludedDialogIds) {
            if (dialogId == null || resolvedPeers.containsKey(dialogId)) {
                continue;
            }
            TLObject peer = lookupCachedPeer(dialogId);
            if (peer != null) {
                resolvedPeers.put(dialogId, peer);
            } else {
                missing.add(dialogId);
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        final int account = currentAccount;
        getMessagesStorage().getStorageQueue().postRunnable(() -> {
            HashMap<Long, TLObject> found = new HashMap<>();
            for (Long dialogId : missing) {
                TLObject peer = lookupStoragePeer(dialogId);
                if (peer != null) {
                    found.put(dialogId, peer);
                }
            }
            if (!found.isEmpty()) {
                AndroidUtilities.runOnUIThread(() -> {
                    if (currentAccount != account) {
                        return;
                    }
                    resolvedPeers.putAll(found);
                    updateItems(false);
                });
            }
        });
    }

    @Nullable
    private TLObject lookupCachedPeer(long storedDialogId) {
        if (DialogObject.isEncryptedDialog(storedDialogId)) {
            TLRPC.EncryptedChat enc = getMessagesController().getEncryptedChat(DialogObject.getEncryptedChatId(storedDialogId));
            if (enc != null) {
                return getMessagesController().getUser(enc.user_id);
            }
            return null;
        }
        if (storedDialogId < 0L) {
            return getMessagesController().getChat(-storedDialogId);
        }
        // Positive IDs may be a user (v2) OR a legacy v1 abs(chatId) group/channel.
        TLGen_User user = getMessagesController().getUser(storedDialogId);
        if (user != null) {
            return user;
        }
        return getMessagesController().getChat(storedDialogId);
    }

    @Nullable
    private TLObject lookupStoragePeer(long storedDialogId) {
        if (DialogObject.isEncryptedDialog(storedDialogId)) {
            return null;
        }
        if (storedDialogId < 0L) {
            return getMessagesStorage().getChat(-storedDialogId);
        }
        TLGen_User user = getMessagesStorage().getUser(storedDialogId);
        if (user != null) {
            return user;
        }
        return getMessagesStorage().getChat(storedDialogId);
    }

    @Override
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        addRow(items,
                UItem.asButton(ID_ADD_EXCLUSION, R.drawable.msg_add, getString(R.string.SaveExclusionsAdd)).accent(),
                "SaveExclusionsAdd",
                null);
        items.add(SettingsItems.shadow(getString(R.string.SaveExclusionsHint)));

        for (int i = 0; i < excludedDialogIds.size(); i++) {
            long dialogId = excludedDialogIds.get(i);
            TLObject peer = resolvedPeers.get(dialogId);
            CharSequence title;
            CharSequence subtitle;
            if (peer instanceof TLGen_Chat chat) {
                title = chat.title;
                subtitle = !TextUtils.isEmpty(chat.username) ? "@" + chat.username : "ID: " + dialogId;
            } else if (peer instanceof TLGen_User user) {
                title = UserObject.getUserName(user);
                subtitle = !TextUtils.isEmpty(user.username) ? "@" + user.username : "ID: " + dialogId;
            } else {
                String fallbackName = DialogObject.getName(currentAccount, dialogId);
                title = !TextUtils.isEmpty(fallbackName) ? fallbackName : "ID: " + dialogId;
                subtitle = "ID: " + dialogId;
            }
            items.add(ExcludedPeerFactory.of(ID_EXCLUDED_BASE + i, new ExcludedPeerRow(dialogId, peer, title, subtitle)));
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        if (item.id == ID_ADD_EXCLUSION) {
            Bundle args = new Bundle();
            args.putBoolean("onlySelect", true);
            args.putBoolean("checkCanWrite", false);
            args.putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_DEFAULT);
            DialogsActivity fragment = new DialogsActivity(args);
            fragment.setDelegate((fragment1, dids, message, param, notify, scheduleDate, scheduleRepeatPeriod, topicsFragment) -> {
                if (dids != null && !dids.isEmpty()) {
                    for (int i = 0; i < dids.size(); i++) {
                        long did = dids.get(i).dialogId;
                        if (did != 0L) {
                            SaveDeletedPreferences.setExcluded(currentAccount, did, true);
                        }
                    }
                    reloadExclusions();
                    updateItems(true);
                }
                fragment1.finishFragment();
                return true;
            });
            presentFragment(fragment);
        } else if (item.object instanceof ExcludedPeerRow row) {
            if (getParentActivity() == null) {
                return;
            }
            AlertDialog dialog = new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                    .setTitle(getString(R.string.SaveExclusions))
                    .setMessage(getString(R.string.SaveExclusionsRemoveAlert))
                    .setNegativeButton(getString(R.string.Cancel), null)
                    .setPositiveButton(getString(R.string.Delete), (d, w) -> {
                        SaveDeletedPreferences.setExcluded(currentAccount, row.dialogId, false);
                        reloadExclusions();
                        updateItems(true);
                    })
                    .makeRed(AlertDialog.BUTTON_POSITIVE)
                    .create();
            showDialog(dialog);
        }
    }

    private record ExcludedPeerRow(long dialogId, @Nullable TLObject peer, CharSequence title, CharSequence subtitle) {
    }

    public static final class ExcludedPeerFactory extends UItem.UItemFactory<UserCell> {
        static {
            setup(new ExcludedPeerFactory());
        }

        @Override
        public UserCell createView(
                Context context,
                RecyclerListView listView,
                int currentAccount,
                int classGuid,
                Theme.ResourcesProvider resourcesProvider
        ) {
            return new UserCell(context, 6, 0, false, resourcesProvider);
        }

        @Override
        public void bindView(
                View view,
                UItem item,
                boolean divider,
                UniversalAdapter adapter,
                UniversalRecyclerView listView
        ) {
            UserCell cell = (UserCell) view;
            if (item.object instanceof ExcludedPeerRow row) {
                cell.setData(row.peer, row.title, row.subtitle, 0, divider);
            }
        }

        static UItem of(int id, ExcludedPeerRow row) {
            UItem item = UItem.ofFactory(ExcludedPeerFactory.class);
            item.id = id;
            item.object = row;
            return item;
        }
    }
}
