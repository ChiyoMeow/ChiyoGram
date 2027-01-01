package io.github.chiyomeow.chiyogram.features.translator.ui;

import static org.telegram.messenger.LocaleController.getString;

import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.ActionBarPopupWindow;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.PopupSwipeBackLayout;

import java.util.Locale;

import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;

/**
 * Pure-Java replacement for legacy {@code TranslatePopupWrapper}, preserving menu IDs
 * {@link TranslateItemIds#ID_TRANSLATE_LLM} (2034) and
 * {@link TranslateItemIds#ID_CHANGE_PROVIDER} (2035) without coupling to legacy Kotlin helpers.
 */
public final class TranslatePopupMenu {

    public interface Actions {
        void onSelectItem(int itemId);

        void onTranslateWithLocaleAndProvider(Locale locale, int providerId);

        void onTranslateWithProvider(int providerId);
    }

    public final ActionBarPopupWindow.ActionBarPopupWindowLayout windowLayout;

    public TranslatePopupMenu(
            ChatActivity fragment,
            PopupSwipeBackLayout swipeBackLayout,
            Actions actions,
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

        if (swipeBackLayout != null) {
            var backItem = ActionBarMenuItem.addItem(
                    windowLayout,
                    R.drawable.msg_arrow_back,
                    getString(R.string.Back),
                    false,
                    resourcesProvider
            );
            backItem.setOnClickListener(view -> swipeBackLayout.closeForeground());
            ActionBarMenuItem.addColoredGap(windowLayout, resourcesProvider);
        }

        for (int id : TranslateItemIds.getOrderedIds()) {
            if (id == TranslateItemIds.ID_TRANSLATE_LLM) {
                if (LlmConfig.isLLMTranslatorAvailable() && !TranslatorConfig.isLlmDefaultProvider()) {
                    var item = ActionBarMenuItem.addItem(
                            false,
                            false,
                            windowLayout,
                            R.drawable.magic_stick_solar,
                            getString(TranslateItemIds.getTitleResId(id)),
                            false,
                            resourcesProvider
                    );
                    item.setOnClickListener(view -> {
                        if (actions != null) {
                            actions.onSelectItem(id);
                        }
                    });
                    item.setOnLongClickListener(view -> {
                        TranslationSelectorPopups.showTargetLangSelect(view, locale -> {
                            dismissScrimPopup(fragment);
                            if (actions != null) {
                                actions.onTranslateWithLocaleAndProvider(locale, TranslationProviderId.LLM);
                            }
                        });
                        return true;
                    });
                }
            } else if (id == TranslateItemIds.ID_CHANGE_PROVIDER) {
                var item = ActionBarMenuItem.addItem(
                        windowLayout,
                        R.drawable.msg_replace_solar,
                        getString(TranslateItemIds.getTitleResId(id)),
                        false,
                        resourcesProvider
                );
                item.setOnClickListener(view -> TranslationSelectorPopups.showProviderSelect(view, provider -> {
                    dismissScrimPopup(fragment);
                    if (actions != null) {
                        actions.onTranslateWithProvider(provider);
                    }
                }));
            }
        }
    }

    private static void dismissScrimPopup(ChatActivity fragment) {
        if (fragment != null && fragment.scrimPopupWindow != null) {
            fragment.scrimPopupWindow.dismiss();
            fragment.scrimPopupWindow = null;
            fragment.scrimPopupWindowItems = null;
        }
    }
}
