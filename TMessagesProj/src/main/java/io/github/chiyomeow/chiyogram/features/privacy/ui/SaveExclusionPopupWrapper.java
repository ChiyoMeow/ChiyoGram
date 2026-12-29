package io.github.chiyomeow.chiyogram.features.privacy.ui;

import static org.telegram.messenger.LocaleController.getString;

import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.ActionBarMenuSubItem;
import org.telegram.ui.ActionBar.ActionBarPopupWindow;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.PopupSwipeBackLayout;

import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedPreferences;

/**
 * Swipe-back profile submenu controlling per-account deleted-message saving exclusions.
 */
public class SaveExclusionPopupWrapper {

    private final int currentAccount;
    private final long dialogId;
    private final ActionBarMenuSubItem defaultItem;
    private final ActionBarMenuSubItem exclusionItem;
    public final ActionBarPopupWindow.ActionBarPopupWindowLayout windowLayout;

    public SaveExclusionPopupWrapper(
            BaseFragment fragment,
            PopupSwipeBackLayout swipeBackLayout,
            long dialogId,
            Theme.ResourcesProvider resourcesProvider
    ) {
        var context = fragment.getParentActivity();
        windowLayout = new ActionBarPopupWindow.ActionBarPopupWindowLayout(
                context,
                0,
                resourcesProvider,
                ActionBarPopupWindow.ActionBarPopupWindowLayout.FLAG_USE_SWIPEBACK
        );
        windowLayout.setFitItems(true);
        this.currentAccount = fragment.getCurrentAccount();
        this.dialogId = dialogId;

        if (swipeBackLayout != null) {
            var backItem = ActionBarMenuItem.addItem(
                    windowLayout, R.drawable.msg_arrow_back, getString(R.string.Back), false, resourcesProvider);
            backItem.setOnClickListener(view -> swipeBackLayout.closeForeground());
            ActionBarMenuItem.addColoredGap(windowLayout, resourcesProvider);
        }

        defaultItem = ActionBarMenuItem.addItem(windowLayout, 0, getString(R.string.Default), true, resourcesProvider);
        defaultItem.setChecked(!SaveDeletedPreferences.isExcluded(currentAccount, dialogId));
        defaultItem.setOnClickListener(view -> {
            SaveDeletedPreferences.setExcluded(currentAccount, dialogId, false);
            updateItems();
        });

        exclusionItem = ActionBarMenuItem.addItem(
                windowLayout, 0, getString(R.string.SaveDeletedExcluded), true, resourcesProvider);
        exclusionItem.setChecked(SaveDeletedPreferences.isExcluded(currentAccount, dialogId));
        exclusionItem.setOnClickListener(view -> {
            SaveDeletedPreferences.setExcluded(currentAccount, dialogId, true);
            updateItems();
        });
    }

    public void updateItems() {
        defaultItem.setChecked(!SaveDeletedPreferences.isExcluded(currentAccount, dialogId));
        exclusionItem.setChecked(SaveDeletedPreferences.isExcluded(currentAccount, dialogId));
    }
}
