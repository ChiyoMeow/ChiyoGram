package io.github.chiyomeow.chiyogram.settings.components.filters;

import static org.telegram.messenger.LocaleController.getString;

import android.view.View;

import androidx.annotation.Nullable;

import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.ActionBarMenuSubItem;
import org.telegram.ui.ActionBar.ActionBarPopupWindow;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

import io.github.chiyomeow.chiyogram.features.filters.FilterEngine;
import io.github.chiyomeow.chiyogram.settings.screens.filters.RegexFilterEditActivity;

/**
 * Context popup for editing or deleting a per-chat regex filter rule.
 */
public final class RegexChatFilterPopup {

    private RegexChatFilterPopup() {
    }

    public static void show(
            BaseFragment fragment,
            View anchorView,
            float touchedX,
            float touchedY,
            long dialogId,
            int filterIdx,
            @Nullable Runnable onDeleted
    ) {
        if (fragment == null || fragment.getFragmentView() == null) {
            return;
        }
        Theme.ResourcesProvider resourcesProvider = fragment.getResourceProvider();
        ActionBarPopupWindow.ActionBarPopupWindowLayout layout = RegexPopupUtils.createLayout(fragment);
        ActionBarPopupWindow popupWindow = RegexPopupUtils.createPopupWindow(layout);
        layout.setFitItems(true);

        ActionBarMenuSubItem editBtn = ActionBarMenuItem.addItem(
                layout, R.drawable.msg_edit, getString(R.string.Edit), false, resourcesProvider);
        editBtn.setOnClickListener(view -> {
            fragment.presentFragment(new RegexFilterEditActivity(dialogId, filterIdx));
            popupWindow.dismiss();
        });

        ActionBarMenuSubItem deleteBtn = ActionBarMenuItem.addItem(
                layout, R.drawable.msg_delete, getString(R.string.Delete), false, resourcesProvider);
        deleteBtn.setOnClickListener(view -> {
            FilterEngine.removeChatFilter(dialogId, filterIdx);
            if (onDeleted != null) {
                onDeleted.run();
            } else {
                fragment.onResume();
            }
            popupWindow.dismiss();
        });
        RegexPopupUtils.applyDeleteItemColor(deleteBtn);

        RegexPopupUtils.showPopupAtTouch(fragment, anchorView, touchedX, touchedY, popupWindow, layout);
    }
}
