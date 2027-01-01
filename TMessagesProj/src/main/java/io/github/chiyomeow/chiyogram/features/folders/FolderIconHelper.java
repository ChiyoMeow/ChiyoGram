package io.github.chiyomeow.chiyogram.features.folders;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import androidx.annotation.Nullable;
import androidx.core.util.Pair;

import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.ui.Components.FilterTabsView;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Folder icon registry, filter-flag emoticon mapping, and folder tab layout helpers.
 *
 * <p>Tab title mode ({@link #TAB_TITLE_TEXT}, {@link #TAB_TITLE_ICON}, {@link #TAB_TITLE_MIX})
 * is owned by {@code DialogAppearanceConfig.TAB_TITLE_TYPE} and passed in by callers to avoid
 * duplicate config registration and cross-feature coupling.
 */
public final class FolderIconHelper {

    public static final int TAB_TITLE_TEXT = 0;
    public static final int TAB_TITLE_ICON = 1;
    public static final int TAB_TITLE_MIX = 2;

    public static final LinkedHashMap<String, Integer> folderIcons = new LinkedHashMap<>();

    static {
        folderIcons.put("\uD83D\uDC31", R.drawable.filter_cat);
        folderIcons.put("\uD83D\uDCD5", R.drawable.filter_book);
        folderIcons.put("\uD83D\uDCB0", R.drawable.filter_money);
        folderIcons.put("\uD83C\uDFAE", R.drawable.filter_game);
        folderIcons.put("\uD83D\uDCA1", R.drawable.filter_light);
        folderIcons.put("\uD83D\uDC4C", R.drawable.filter_like);
        folderIcons.put("\uD83C\uDFB5", R.drawable.filter_note);
        folderIcons.put("\uD83C\uDFA8", R.drawable.filter_palette);
        folderIcons.put("\u2708", R.drawable.filter_travel);
        folderIcons.put("\u26BD", R.drawable.filter_sport);
        folderIcons.put("\u2B50", R.drawable.filter_favorite);
        folderIcons.put("\uD83C\uDF93", R.drawable.filter_study);
        folderIcons.put("\uD83D\uDEEB", R.drawable.filter_airplane);
        folderIcons.put("\uD83D\uDC64", R.drawable.filter_private);
        folderIcons.put("\uD83D\uDC65", R.drawable.filter_group);
        folderIcons.put("\uD83D\uDCAC", R.drawable.filter_all);
        folderIcons.put("\u2705", R.drawable.filter_unread);
        folderIcons.put("\uD83E\uDD16", R.drawable.filter_bots);
        folderIcons.put("\uD83D\uDC51", R.drawable.filter_crown);
        folderIcons.put("\uD83C\uDF39", R.drawable.filter_flower);
        folderIcons.put("\uD83C\uDFE0", R.drawable.filter_home);
        folderIcons.put("\u2764", R.drawable.filter_love);
        folderIcons.put("\uD83C\uDFAD", R.drawable.filter_mask);
        folderIcons.put("\uD83C\uDF78", R.drawable.filter_party);
        folderIcons.put("\uD83D\uDCC8", R.drawable.filter_trade);
        folderIcons.put("\uD83D\uDCBC", R.drawable.filter_work);
        folderIcons.put("\uD83D\uDD14", R.drawable.filter_unmuted);
        folderIcons.put("\uD83D\uDCE2", R.drawable.filter_channels);
        folderIcons.put("\uD83D\uDCC1", R.drawable.filter_custom);
        folderIcons.put("\uD83D\uDCCB", R.drawable.filter_setup);
    }

    private FolderIconHelper() {
    }

    public static Map<String, Integer> getFolderIcons() {
        return Collections.unmodifiableMap(folderIcons);
    }

    public static String getDefaultEmoticonForFlags(int newFilterFlags) {
        int flags = newFilterFlags & MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS;
        if ((flags & MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS) == MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS) {
            if ((newFilterFlags & MessagesController.DIALOG_FILTER_FLAG_EXCLUDE_READ) != 0) {
                return "\u2705";
            } else if ((newFilterFlags & MessagesController.DIALOG_FILTER_FLAG_EXCLUDE_MUTED) != 0) {
                return "\uD83D\uDD14";
            }
        } else if ((flags & MessagesController.DIALOG_FILTER_FLAG_CONTACTS) != 0) {
            flags &= ~MessagesController.DIALOG_FILTER_FLAG_CONTACTS;
            if (flags == 0) {
                return "\uD83D\uDC64";
            } else if ((flags & MessagesController.DIALOG_FILTER_FLAG_NON_CONTACTS) != 0) {
                flags &= ~MessagesController.DIALOG_FILTER_FLAG_NON_CONTACTS;
                if (flags == 0) {
                    return "\uD83D\uDC64";
                }
            }
        } else if ((flags & MessagesController.DIALOG_FILTER_FLAG_NON_CONTACTS) != 0) {
            flags &= ~MessagesController.DIALOG_FILTER_FLAG_NON_CONTACTS;
            if (flags == 0) {
                return "\uD83D\uDC64";
            }
        } else if ((flags & MessagesController.DIALOG_FILTER_FLAG_GROUPS) != 0) {
            flags &= ~MessagesController.DIALOG_FILTER_FLAG_GROUPS;
            if (flags == 0) {
                return "\uD83D\uDC65";
            }
        } else if ((flags & MessagesController.DIALOG_FILTER_FLAG_BOTS) != 0) {
            flags &= ~MessagesController.DIALOG_FILTER_FLAG_BOTS;
            if (flags == 0) {
                return "\uD83E\uDD16";
            }
        } else if ((flags & MessagesController.DIALOG_FILTER_FLAG_CHANNELS) != 0) {
            flags &= ~MessagesController.DIALOG_FILTER_FLAG_CHANNELS;
            if (flags == 0) {
                return "\uD83D\uDCE2";
            }
        }
        return "";
    }

    public static Pair<String, String> getEmoticonFromFlags(int newFilterFlags) {
        int flags = newFilterFlags & MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS;
        String newName = "";
        String newEmoticon = "";
        if ((flags & MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS) == MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS) {
            if ((newFilterFlags & MessagesController.DIALOG_FILTER_FLAG_EXCLUDE_READ) != 0) {
                newName = getString(R.string.FilterNameUnread);
                newEmoticon = "\u2705";
            } else if ((newFilterFlags & MessagesController.DIALOG_FILTER_FLAG_EXCLUDE_MUTED) != 0) {
                newName = getString(R.string.FilterNameNonMuted);
                newEmoticon = "\uD83D\uDD14";
            }
        } else if ((flags & MessagesController.DIALOG_FILTER_FLAG_CONTACTS) != 0) {
            flags &= ~MessagesController.DIALOG_FILTER_FLAG_CONTACTS;
            if (flags == 0) {
                newName = getString(R.string.FilterContacts);
                newEmoticon = "\uD83D\uDC64";
            } else if ((flags & MessagesController.DIALOG_FILTER_FLAG_NON_CONTACTS) != 0) {
                flags &= ~MessagesController.DIALOG_FILTER_FLAG_NON_CONTACTS;
                if (flags == 0) {
                    newName = getString(R.string.FilterContacts);
                    newEmoticon = "\uD83D\uDC64";
                }
            }
        } else if ((flags & MessagesController.DIALOG_FILTER_FLAG_NON_CONTACTS) != 0) {
            flags &= ~MessagesController.DIALOG_FILTER_FLAG_NON_CONTACTS;
            if (flags == 0) {
                newName = getString(R.string.FilterNonContacts);
                newEmoticon = "\uD83D\uDC64";
            }
        } else if ((flags & MessagesController.DIALOG_FILTER_FLAG_GROUPS) != 0) {
            flags &= ~MessagesController.DIALOG_FILTER_FLAG_GROUPS;
            if (flags == 0) {
                newName = getString(R.string.FilterGroups);
                newEmoticon = "\uD83D\uDC65";
            }
        } else if ((flags & MessagesController.DIALOG_FILTER_FLAG_BOTS) != 0) {
            flags &= ~MessagesController.DIALOG_FILTER_FLAG_BOTS;
            if (flags == 0) {
                newName = getString(R.string.FilterBots);
                newEmoticon = "\uD83E\uDD16";
            }
        } else if ((flags & MessagesController.DIALOG_FILTER_FLAG_CHANNELS) != 0) {
            flags &= ~MessagesController.DIALOG_FILTER_FLAG_CHANNELS;
            if (flags == 0) {
                newName = getString(R.string.FilterChannels);
                newEmoticon = "\uD83D\uDCE2";
            }
        }
        return Pair.create(newName, newEmoticon);
    }

    public static int getIconWidth() {
        return dp(28);
    }

    public static int getPaddingDp(int tabsTitleType) {
        return tabsTitleType == TAB_TITLE_MIX ? 3 : 0;
    }

    public static int getPadding(int tabsTitleType) {
        int paddingDp = getPaddingDp(tabsTitleType);
        return paddingDp == 0 ? 0 : dp(paddingDp);
    }

    public static float getTabInternalPadding(int tabsTitleType) {
        float padding = FilterTabsView.TAB_INTERNAL_PADDING;
        if (tabsTitleType != TAB_TITLE_ICON) {
            return padding;
        }
        return padding / 2f;
    }

    public static int getTotalIconWidth(int tabsTitleType) {
        if (tabsTitleType != TAB_TITLE_TEXT) {
            return getIconWidth() + getPadding(tabsTitleType);
        }
        return 0;
    }

    public static float getTabPadding(int tabsTitleType) {
        if (tabsTitleType != TAB_TITLE_ICON) {
            return FilterTabsView.TAB_PADDING_WIDTH;
        }
        return 16f;
    }

    public static int getTabIcon(@Nullable String emoji) {
        if (emoji != null) {
            Integer folderIcon = folderIcons.get(emoji);
            if (folderIcon != null) {
                return folderIcon;
            }
        }
        return R.drawable.filter_custom;
    }
}
