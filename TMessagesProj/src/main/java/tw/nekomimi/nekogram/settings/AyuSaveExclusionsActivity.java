package tw.nekomimi.nekogram.settings;

import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.radolyn.ayugram.messages.AyuSavePreferences;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.UserCell;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.DialogsActivity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

public class AyuSaveExclusionsActivity extends BaseNekoSettingsActivity {

    private static final int TYPE_EXCLUDED_CHAT = 50;

    private int addRow;
    private int hintRow;
    private int chatsStartRow;
    private int chatsEndRow;

    private final ArrayList<Long> excludedIds = new ArrayList<>();
    private final HashMap<Long, TLObject> resolvedPeers = new HashMap<>();

    @Override
    public boolean onFragmentCreate() {
        reloadExclusions();
        return super.onFragmentCreate();
    }

    private void reloadExclusions() {
        excludedIds.clear();
        List<Long> ids = AyuSavePreferences.getExcludedChatIds(currentAccount);
        excludedIds.addAll(ids);
        resolveMissingPeers();
    }

    private void resolveMissingPeers() {
        ArrayList<Long> missing = new ArrayList<>();
        for (Long absId : excludedIds) {
            if (absId == null || resolvedPeers.containsKey(absId)) {
                continue;
            }
            TLRPC.Chat chat = getMessagesController().getChat(absId);
            if (chat != null) {
                resolvedPeers.put(absId, chat);
                continue;
            }
            TLRPC.User user = getMessagesController().getUser(absId);
            if (user != null) {
                resolvedPeers.put(absId, user);
                continue;
            }
            missing.add(absId);
        }
        if (missing.isEmpty()) {
            return;
        }
        getMessagesStorage().getStorageQueue().postRunnable(() -> {
            HashMap<Long, TLObject> found = new HashMap<>();
            for (Long absId : missing) {
                TLRPC.Chat chat = getMessagesStorage().getChat(absId);
                if (chat != null) {
                    found.put(absId, chat);
                    continue;
                }
                TLRPC.User user = getMessagesStorage().getUser(absId);
                if (user != null) {
                    found.put(absId, user);
                }
            }
            if (!found.isEmpty()) {
                AndroidUtilities.runOnUIThread(() -> {
                    resolvedPeers.putAll(found);
                    if (listAdapter != null) {
                        listAdapter.notifyDataSetChanged();
                    }
                });
            }
        });
    }

    @Override
    protected void updateRows() {
        super.updateRows();

        addRow = addRow();
        hintRow = addRow();
        if (!excludedIds.isEmpty()) {
            chatsStartRow = rowCount;
            rowCount += excludedIds.size();
            chatsEndRow = rowCount;
        } else {
            chatsStartRow = -1;
            chatsEndRow = -1;
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    @Override
    protected void onItemClick(View view, int position, float x, float y) {
        if (position == addRow) {
            Bundle args = new Bundle();
            args.putBoolean("onlySelect", true);
            args.putBoolean("checkCanWrite", false);
            args.putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_DEFAULT);
            DialogsActivity fragment = new DialogsActivity(args);
            fragment.setDelegate((fragment1, dids, message, param, notify, scheduleDate, scheduleRepeatPeriod, topicsFragment) -> {
                if (dids != null && !dids.isEmpty()) {
                    for (int i = 0; i < dids.size(); i++) {
                        long did = dids.get(i).dialogId;
                        if (did != 0) {
                            AyuSavePreferences.setSaveDeletedExclusion(currentAccount, did, true);
                        }
                    }
                    reloadExclusions();
                    updateRows();
                    if (listAdapter != null) {
                        listAdapter.notifyDataSetChanged();
                    }
                }
                fragment1.finishFragment();
                return true;
            });
            presentFragment(fragment);
        } else if (position >= chatsStartRow && position < chatsEndRow) {
            int idx = position - chatsStartRow;
            if (idx < 0 || idx >= excludedIds.size()) {
                return;
            }
            long absId = excludedIds.get(idx);
            AlertDialog dialog = new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                    .setTitle(getString(R.string.SaveExclusions))
                    .setMessage(getString(R.string.SaveExclusionsRemoveAlert))
                    .setNegativeButton(getString(R.string.Cancel), null)
                    .setPositiveButton(getString(R.string.Delete), (d, w) -> {
                        AyuSavePreferences.setSaveDeletedExclusion(currentAccount, absId, false);
                        reloadExclusions();
                        updateRows();
                        if (listAdapter != null) {
                            listAdapter.notifyDataSetChanged();
                        }
                    })
                    .makeRed(AlertDialog.BUTTON_POSITIVE)
                    .create();
            showDialog(dialog);
        }
    }

    @Override
    protected String getActionBarTitle() {
        return getString(R.string.SaveExclusions);
    }

    @Override
    protected BaseListAdapter createAdapter(Context context) {
        return new ListAdapter(context);
    }

    private class ListAdapter extends BaseListAdapter {
        public ListAdapter(Context context) {
            super(context);
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            int type = holder.getItemViewType();
            return type == TYPE_TEXT || type == TYPE_EXCLUDED_CHAT;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == TYPE_EXCLUDED_CHAT) {
                UserCell cell = new UserCell(mContext, 6, 0, false, resourcesProvider);
                cell.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
                cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                return new RecyclerListView.Holder(cell);
            }
            return super.onCreateViewHolder(parent, viewType);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position, boolean partial) {
            switch (holder.getItemViewType()) {
                case TYPE_TEXT: {
                    TextCell textCell = (TextCell) holder.itemView;
                    textCell.setColors(Theme.key_windowBackgroundWhiteBlueIcon, Theme.key_windowBackgroundWhiteBlueButton);
                    textCell.setTextAndIcon(getString(R.string.SaveExclusionsAdd), R.drawable.msg_add, false);
                    break;
                }
                case TYPE_INFO_PRIVACY: {
                    TextInfoPrivacyCell infoCell = (TextInfoPrivacyCell) holder.itemView;
                    if (!useSimpleActionBar()) {
                        infoCell.setBackground(Theme.getThemedDrawable(mContext, R.drawable.greydivider, Theme.key_windowBackgroundGrayShadow));
                    } else {
                        infoCell.setBackground(null);
                    }
                    infoCell.setText(getString(R.string.SaveExclusionsHint));
                    break;
                }
                case TYPE_EXCLUDED_CHAT: {
                    int idx = position - chatsStartRow;
                    if (idx < 0 || idx >= excludedIds.size()) {
                        return;
                    }
                    long absId = excludedIds.get(idx);
                    boolean divider = position + 1 < chatsEndRow;
                    UserCell userCell = (UserCell) holder.itemView;
                    TLObject peer = resolvedPeers.get(absId);
                    if (peer instanceof TLRPC.Chat chat) {
                        String subtitle = !TextUtils.isEmpty(chat.username) ? "@" + chat.username : "ID: " + absId;
                        userCell.setData(chat, chat.title, subtitle, 0, divider);
                    } else if (peer instanceof TLRPC.User user) {
                        String name = UserObject.getUserName(user);
                        String subtitle = !TextUtils.isEmpty(user.username) ? "@" + user.username : "ID: " + absId;
                        userCell.setData(user, name, subtitle, 0, divider);
                    } else {
                        String title = DialogObject.getName(currentAccount, absId);
                        if (TextUtils.isEmpty(title)) {
                            title = "ID: " + absId;
                        }
                        userCell.setData(null, title, "ID: " + absId, 0, divider);
                    }
                    break;
                }
            }
        }

        @Override
        public int getItemViewType(int position) {
            if (position == addRow) {
                return TYPE_TEXT;
            } else if (position == hintRow) {
                return TYPE_INFO_PRIVACY;
            }
            return TYPE_EXCLUDED_CHAT;
        }
    }
}
