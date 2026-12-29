package io.github.chiyomeow.chiyogram.features.privacy.ui;

import static org.telegram.messenger.LocaleController.getString;

import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.ActionBarMenuSubItem;
import org.telegram.ui.ActionBar.ActionBarPopupWindow;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.PopupSwipeBackLayout;

import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostModePreferences;

/**
 * Swipe-back profile submenu controlling per-account Ghost Mode read/typing exclusions.
 */
public class GhostModeExclusionPopupWrapper {

    private final int currentAccount;
    private final long dialogId;
    private final ActionBarMenuSubItem defaultItem;
    private final ActionBarMenuSubItem readExclusionItem;
    private final ActionBarMenuSubItem typingExclusionItem;
    public final ActionBarPopupWindow.ActionBarPopupWindowLayout windowLayout;

    public GhostModeExclusionPopupWrapper(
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
        defaultItem.setChecked(!GhostModePreferences.isTypingExcluded(currentAccount, dialogId)
                && !GhostModePreferences.isReadExcluded(currentAccount, dialogId));
        defaultItem.setOnClickListener(view -> {
            GhostModePreferences.setTypingExcluded(currentAccount, dialogId, false);
            GhostModePreferences.setReadExcluded(currentAccount, dialogId, false);
            updateItems();
        });

        readExclusionItem = ActionBarMenuItem.addItem(
                windowLayout, 0, getString(R.string.GhostModeExcludeRead), true, resourcesProvider);
        readExclusionItem.setChecked(GhostModePreferences.isReadExcluded(currentAccount, dialogId));
        readExclusionItem.setOnClickListener(view -> {
            GhostModePreferences.setReadExcluded(
                    currentAccount, dialogId, !GhostModePreferences.isReadExcluded(currentAccount, dialogId));
            updateItems();
        });

        typingExclusionItem = ActionBarMenuItem.addItem(
                windowLayout, 0, getString(R.string.GhostModeExcludeTyping), true, resourcesProvider);
        typingExclusionItem.setChecked(GhostModePreferences.isTypingExcluded(currentAccount, dialogId));
        typingExclusionItem.setOnClickListener(view -> {
            GhostModePreferences.setTypingExcluded(
                    currentAccount, dialogId, !GhostModePreferences.isTypingExcluded(currentAccount, dialogId));
            updateItems();
        });
    }

    public void updateItems() {
        boolean readExcluded = GhostModePreferences.isReadExcluded(currentAccount, dialogId);
        boolean typingExcluded = GhostModePreferences.isTypingExcluded(currentAccount, dialogId);

        defaultItem.setChecked(!typingExcluded && !readExcluded);
        readExclusionItem.setChecked(readExcluded);
        typingExclusionItem.setChecked(typingExcluded);
    }
}
