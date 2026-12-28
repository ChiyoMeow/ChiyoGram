package io.github.chiyomeow.chiyogram.settings.screens.filters;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.text.TextUtils;
import android.view.View;

import org.telegram.messenger.ContactsController;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;

import io.github.chiyomeow.chiyogram.features.filters.FilterEngine;
import io.github.chiyomeow.chiyogram.features.filters.model.ChatFilterEntry;
import io.github.chiyomeow.chiyogram.features.filters.model.FilterModel;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;
import io.github.chiyomeow.chiyogram.settings.components.filters.RegexChatFilterPopup;

/**
 * Modern {@link BaseChiyoSettingsActivity} screen listing per-chat regex message filters.
 */
public class RegexChatFiltersListActivity extends BaseChiyoSettingsActivity {

    private static final int ID_ADD_FILTER = 1;
    private static final int ID_FILTER_BASE = 1000;

    private final long dialogId;

    public RegexChatFiltersListActivity(long dialogId) {
        this.dialogId = dialogId;
    }

    @Override
    protected CharSequence getTitle() {
        try {
            String title = null;
            if (dialogId > 0) {
                TLRPC.User user = MessagesController.getInstance(UserConfig.selectedAccount).getUser(dialogId);
                if (user != null) {
                    title = ContactsController.formatName(user.first_name, user.last_name);
                }
            } else {
                TLRPC.Chat chat = MessagesController.getInstance(UserConfig.selectedAccount).getChat(-dialogId);
                if (chat != null) {
                    title = chat.title;
                }
            }
            if (!TextUtils.isEmpty(title)) {
                return title;
            }
        } catch (Exception ignored) {
        }
        return getString(R.string.RegexFilters);
    }

    @Override
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(SettingsItems.header(getString(R.string.RegexFiltersHeader)));
        items.add(UItem.asButton(ID_ADD_FILTER, R.drawable.msg_add, getString(R.string.RegexFiltersAdd)).accent());

        ArrayList<FilterModel> filters = FilterEngine.getChatFiltersForDialog(dialogId);
        for (int i = 0; i < filters.size(); i++) {
            FilterModel model = filters.get(i);
            items.add(SettingsItems.toggle(ID_FILTER_BASE + i, model.regex, model.enabled));
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        if (item.id == ID_ADD_FILTER) {
            presentFragment(new RegexFilterEditActivity(dialogId));
            return;
        }
        if (item.id >= ID_FILTER_BASE) {
            int idx = item.id - ID_FILTER_BASE;
            ArrayList<FilterModel> filters = FilterEngine.getChatFiltersForDialog(dialogId);
            if (idx < 0 || idx >= filters.size()) {
                return;
            }
            boolean tappedBody = LocaleController.isRTL
                    ? x > dp(76)
                    : x < (view.getMeasuredWidth() - dp(76));
            if (tappedBody) {
                RegexChatFilterPopup.show(this, view, x, y, dialogId, idx, () -> updateItems(true));
            } else {
                ArrayList<ChatFilterEntry> entries = new ArrayList<>(FilterEngine.getChatFilterEntries());
                for (ChatFilterEntry entry : entries) {
                    if (entry.dialogId == dialogId && entry.filters != null && idx < entry.filters.size()) {
                        entry.filters.get(idx).enabled = !entry.filters.get(idx).enabled;
                        FilterEngine.saveChatFilterEntries(entries);
                        break;
                    }
                }
                updateItems(true);
            }
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (item != null && item.id >= ID_FILTER_BASE) {
            int idx = item.id - ID_FILTER_BASE;
            ArrayList<FilterModel> filters = FilterEngine.getChatFiltersForDialog(dialogId);
            if (idx >= 0 && idx < filters.size()) {
                RegexChatFilterPopup.show(this, view, x, y, dialogId, idx, () -> updateItems(true));
                return true;
            }
        }
        return super.onLongClick(item, view, position, x, y);
    }
}
