package io.github.chiyomeow.chiyogram.features.translator.ui;

import org.telegram.messenger.R;

/**
 * Preserved menu item IDs and title resource mappings replacing legacy
 * {@code tw.nekomimi.nekogram.menu.translate.TranslateItem}.
 */
public final class TranslateItemIds {

    public static final int ID_TRANSLATE_LLM = 2034;
    public static final int ID_CHANGE_PROVIDER = 2035;

    private static final int[] ORDERED_IDS = new int[]{
            ID_TRANSLATE_LLM,
            ID_CHANGE_PROVIDER,
    };

    private TranslateItemIds() {
    }

    public static int[] getOrderedIds() {
        return ORDERED_IDS.clone();
    }

    public static int getTitleResId(int itemId) {
        if (itemId == ID_TRANSLATE_LLM) {
            return R.string.TranslateMessageLLM;
        }
        if (itemId == ID_CHANGE_PROVIDER) {
            return R.string.ChangeTranslateProvider;
        }
        return 0;
    }
}
