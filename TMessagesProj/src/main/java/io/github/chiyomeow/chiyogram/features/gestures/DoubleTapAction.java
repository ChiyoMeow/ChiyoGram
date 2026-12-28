package io.github.chiyomeow.chiyogram.features.gestures;

import static org.telegram.messenger.LocaleController.getString;

import org.telegram.messenger.R;

/**
 * Pure-Java chat message double-tap action constants and localized labels, replacing legacy
 * {@code DoubleTap.kt}. Computes labels on demand so runtime language switches never leave
 * stale cached strings.
 */
public final class DoubleTapAction {

    public static final int NONE = 0;
    public static final int SEND_REACTIONS = 1;
    public static final int SHOW_REACTIONS = 2;
    public static final int TRANSLATE = 3;
    public static final int REPLY = 4;
    public static final int SAVE = 5;
    public static final int REPEAT = 6;
    public static final int REPEAT_AS_COPY = 7;
    public static final int EDIT = 8;
    public static final int TRANSLATE_LLM = 9;
    public static final int DELETE = 10;

    private DoubleTapAction() {
    }

    public static boolean isValid(int action) {
        return action >= NONE && action <= DELETE;
    }

    public static int getActionNameResId(int action) {
        return switch (action) {
            case NONE -> R.string.Disable;
            case SEND_REACTIONS -> R.string.SendReactions;
            case SHOW_REACTIONS -> R.string.ShowReactions;
            case TRANSLATE -> R.string.TranslateMessage;
            case REPLY -> R.string.Reply;
            case SAVE -> R.string.AddToSavedMessages;
            case REPEAT -> R.string.Repeat;
            case REPEAT_AS_COPY -> R.string.RepeatAsCopy;
            case EDIT -> R.string.Edit;
            case TRANSLATE_LLM -> R.string.TranslateMessageLLM;
            case DELETE -> R.string.Delete;
            default -> R.string.Disable;
        };
    }

    public static String getActionLabel(int action) {
        return getString(getActionNameResId(action));
    }
}
