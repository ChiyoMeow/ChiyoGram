package io.github.chiyomeow.chiyogram.settings.screens.history;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Components.ColoredImageSpan;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;
import java.util.Arrays;

import io.github.chiyomeow.chiyogram.features.appearance.peer.LocalPeerAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.history.HistoryConfig;
import io.github.chiyomeow.chiyogram.features.messages.MessageBehaviorConfig;
import io.github.chiyomeow.chiyogram.features.messages.TimeStringHelper;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostConfig;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;
import io.github.chiyomeow.chiyogram.settings.components.ayu.DeletedMarkColorCell;
import io.github.chiyomeow.chiyogram.settings.components.ayu.DeletedMessagePreviewCell;
import io.github.chiyomeow.chiyogram.settings.screens.filters.RegexFiltersSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.privacy.GhostModeSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;

/**
 * Modern Telegram-Core-native AyuMoments settings screen built on
 * {@link BaseChiyoSettingsActivity}, preserving search GUID {@code 17000} and legacy
 * {@code ayu} / {@code ayumoments} deep-link aliases.
 */
public class AyuSettingsActivity extends BaseChiyoSettingsActivity {

    public static final String SCREEN_KEY = "ayu";
    public static final String ALIAS_AYUMOMENTS = "ayumoments";
    public static final int BASE_GUID = 17000;
    public static final String TITLE_LITERAL = "AyuMoments";

    public static final String ROW_GHOST_MODE = "GhostMode";
    public static final String ROW_REGEX_FILTERS = "RegexFilters";
    public static final String ROW_SPY_SETTINGS = "SpySettings";
    public static final String ROW_DELETED_MARK = "DeletedMark";
    public static final String ROW_DELETED_MARK_COLOR = "DeletedMarkColor";

    private static final int ID_GHOST_MODE = 1;
    private static final int ID_REGEX_FILTERS = 2;
    private static final int ID_SPY_SETTINGS = 3;
    private static final int ID_DELETED_PREVIEW = 4;
    private static final int ID_TRANSLUCENT_DELETED = 5;
    private static final int ID_DELETED_MARK = 6;
    private static final int ID_DELETED_MARK_COLOR = 7;
    private static final int ID_LOCAL_PREMIUM = 8;
    private static final int ID_DISABLE_ADS = 9;
    private static final int ID_GHOST_MODE_INDICATOR = 10;

    public static final SettingsSearchIndex.ScreenDescriptor SEARCH_DESCRIPTOR =
            new SettingsSearchIndex.ScreenDescriptor(
                    SCREEN_KEY,
                    SettingsSearchIndex.aliases(ALIAS_AYUMOMENTS),
                    BASE_GUID,
                    R.drawable.msg_reactions2,
                    0,
                    TITLE_LITERAL,
                    Arrays.asList(
                            new SettingsSearchIndex.RowDescriptor(ROW_GHOST_MODE, R.string.GhostMode, 1),
                            new SettingsSearchIndex.RowDescriptor(ROW_REGEX_FILTERS, R.string.RegexFilters, 2),
                            new SettingsSearchIndex.RowDescriptor(ROW_SPY_SETTINGS, R.string.SpySettings, 3),
                            new SettingsSearchIndex.RowDescriptor(
                                    HistoryConfig.KEY_TRANSLUCENT_DELETED_MESSAGES,
                                    R.string.TranslucentDeletedMessages,
                                    7
                            ),
                            new SettingsSearchIndex.RowDescriptor(ROW_DELETED_MARK, R.string.DeletedMark, 8),
                            new SettingsSearchIndex.RowDescriptor(ROW_DELETED_MARK_COLOR, R.string.DeletedMarkColor, 9),
                            new SettingsSearchIndex.RowDescriptor(
                                    LocalPeerAppearanceConfig.KEY_LOCAL_PREMIUM,
                                    R.string.localPremium,
                                    11
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    HistoryConfig.KEY_DISABLE_ADS,
                                    R.string.DisableAds,
                                    12
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    GhostConfig.KEY_SHOW_GHOST_MODE_STATUS,
                                    R.string.GhostModeStatusIndicator,
                                    13
                            )
                    ),
                    AyuSettingsActivity::new
            );

    private DeletedMessagePreviewCell previewCell;
    private DeletedMarkColorCell markColorCell;

    @Override
    protected String getSettingsPrefix() {
        return SCREEN_KEY;
    }

    @Override
    protected CharSequence getTitle() {
        return TITLE_LITERAL;
    }

    @Nullable
    @Override
    protected String resolveLegacyRowIndex(int legacyIndex) {
        return SEARCH_DESCRIPTOR.findRowKeyByGuidOffset(legacyIndex);
    }

    @Override
    protected void onPrepareViews(Context context) {
        previewCell = new DeletedMessagePreviewCell(context, this);
        markColorCell = new DeletedMarkColorCell(context);
        markColorCell.setSelectedColor(MessageBehaviorConfig.DELETED_MARK_COLOR.get());
        markColorCell.setOnColorSelectedListener(color -> {
            MessageBehaviorConfig.DELETED_MARK_COLOR.set(color);
            TimeStringHelper.resetDeletedSpan();
            if (previewCell != null) {
                previewCell.updatePreview();
            }
            updateItems(false);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
        });
    }

    @Override
    protected void onConfigImported(String rowKey, Object value) {
        if (HistoryConfig.KEY_TRANSLUCENT_DELETED_MESSAGES.equals(rowKey)) {
            if (previewCell != null) {
                previewCell.updatePreview();
            }
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
        } else if (LocalPeerAppearanceConfig.KEY_LOCAL_PREMIUM.equals(rowKey)
                || GhostConfig.KEY_SHOW_GHOST_MODE_STATUS.equals(rowKey)) {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainUserInfoChanged);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
        }
    }

    @Override
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(SettingsItems.header(TITLE_LITERAL));
        addRow(items, SettingsItems.action(ID_GHOST_MODE, R.drawable.ayu_ghost, getString(R.string.GhostMode)),
                ROW_GHOST_MODE, null);
        addRow(items, SettingsItems.action(ID_REGEX_FILTERS, R.drawable.menu_tag_filter, getString(R.string.RegexFilters)),
                ROW_REGEX_FILTERS, null);
        addRow(items, SettingsItems.action(ID_SPY_SETTINGS, R.drawable.msg_bot, getString(R.string.SpySettings)),
                ROW_SPY_SETTINGS, null);
        items.add(SettingsItems.shadow(null));

        items.add(SettingsItems.header(getString(R.string.AyuCustomization)));
        if (previewCell != null) {
            previewCell.updatePreview();
            items.add(SettingsItems.custom(ID_DELETED_PREVIEW, previewCell));
        }
        addRow(items,
                SettingsItems.toggle(
                        ID_TRANSLUCENT_DELETED,
                        getString(R.string.TranslucentDeletedMessages),
                        HistoryConfig.TRANSLUCENT_DELETED_MESSAGES.get()
                ),
                HistoryConfig.KEY_TRANSLUCENT_DELETED_MESSAGES,
                HistoryConfig.TRANSLUCENT_DELETED_MESSAGES);
        addRow(items,
                SettingsItems.textValue(
                        ID_DELETED_MARK,
                        getString(R.string.DeletedMark),
                        buildDeletedMarkDisplayValue()
                ),
                ROW_DELETED_MARK,
                null);
        if (markColorCell != null) {
            markColorCell.setSelectedColor(MessageBehaviorConfig.DELETED_MARK_COLOR.get());
            addRow(items, SettingsItems.custom(ID_DELETED_MARK_COLOR, markColorCell),
                    ROW_DELETED_MARK_COLOR, null);
        }
        items.add(SettingsItems.shadow(null));

        addRow(items,
                SettingsItems.toggle(
                        ID_LOCAL_PREMIUM,
                        getString(R.string.localPremium),
                        LocalPeerAppearanceConfig.LOCAL_PREMIUM.get()
                ),
                LocalPeerAppearanceConfig.KEY_LOCAL_PREMIUM,
                LocalPeerAppearanceConfig.LOCAL_PREMIUM);
        addRow(items,
                SettingsItems.toggle(
                        ID_DISABLE_ADS,
                        getString(R.string.DisableAds),
                        HistoryConfig.DISABLE_ADS.get()
                ),
                HistoryConfig.KEY_DISABLE_ADS,
                HistoryConfig.DISABLE_ADS);
        addRow(items,
                SettingsItems.toggle(
                        ID_GHOST_MODE_INDICATOR,
                        getString(R.string.GhostModeStatusIndicator),
                        GhostConfig.SHOW_GHOST_MODE_STATUS.get()
                ),
                GhostConfig.KEY_SHOW_GHOST_MODE_STATUS,
                GhostConfig.SHOW_GHOST_MODE_STATUS);
    }

    private CharSequence buildDeletedMarkDisplayValue() {
        Context context = getContext();
        int markColor = MessageBehaviorConfig.DELETED_MARK_COLOR.get();
        if (MessageBehaviorConfig.USE_DELETED_ICON.get() && context != null) {
            Drawable icon = ContextCompat.getDrawable(context, R.drawable.msg_delete_solar);
            SpannableStringBuilder ssb = new SpannableStringBuilder("\u200B");
            if (icon != null) {
                icon = icon.mutate();
                ColoredImageSpan span = new ColoredImageSpan(icon, true);
                span.setSize(dp(22));
                int tint = markColor != 0 ? markColor : Theme.getColor(Theme.key_windowBackgroundWhiteGrayText3);
                span.setOverrideColor(tint);
                ssb.setSpan(span, 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            return ssb;
        }
        String custom = MessageBehaviorConfig.CUSTOM_DELETED_MARK.get();
        String display = TextUtils.isEmpty(custom) ? getString(R.string.DeletedMessage) : custom;
        if (markColor != 0) {
            SpannableStringBuilder ssb = new SpannableStringBuilder(display);
            ssb.setSpan(new ForegroundColorSpan(markColor), 0, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return ssb;
        }
        return display;
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        switch (item.id) {
            case ID_GHOST_MODE:
                presentFragment(new GhostModeSettingsActivity());
                break;
            case ID_REGEX_FILTERS:
                presentFragment(new RegexFiltersSettingsActivity());
                break;
            case ID_SPY_SETTINGS:
                presentFragment(new SpySettingsActivity());
                break;
            case ID_TRANSLUCENT_DELETED:
                HistoryConfig.TRANSLUCENT_DELETED_MESSAGES.set(!HistoryConfig.TRANSLUCENT_DELETED_MESSAGES.get());
                if (previewCell != null) {
                    previewCell.updatePreview();
                }
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                updateItems(true);
                break;
            case ID_DELETED_MARK:
                showDeletedMarkDialog();
                break;
            case ID_LOCAL_PREMIUM:
                LocalPeerAppearanceConfig.LOCAL_PREMIUM.set(!LocalPeerAppearanceConfig.LOCAL_PREMIUM.get());
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainUserInfoChanged);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                updateItems(true);
                break;
            case ID_DISABLE_ADS:
                HistoryConfig.DISABLE_ADS.set(!HistoryConfig.DISABLE_ADS.get());
                updateItems(true);
                break;
            case ID_GHOST_MODE_INDICATOR:
                GhostConfig.SHOW_GHOST_MODE_STATUS.set(!GhostConfig.SHOW_GHOST_MODE_STATUS.get());
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainUserInfoChanged);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                updateItems(true);
                break;
            default:
                break;
        }
    }

    private void showDeletedMarkDialog() {
        Context context = getParentActivity();
        if (context == null) {
            return;
        }

        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);

        final boolean[] useIcon = {MessageBehaviorConfig.USE_DELETED_ICON.get()};

        TextCheckCell useIconCell = new TextCheckCell(context);
        useIconCell.setTextAndCheck(getString(R.string.UseDeletedIcon), useIcon[0], false);
        useIconCell.setBackground(Theme.getSelectorDrawable(false));
        layout.addView(useIconCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        EditTextBoldCursor editText = new EditTextBoldCursor(context);
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        editText.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        editText.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        editText.setHint(getString(R.string.DeletedMessage));
        editText.setSingleLine(true);
        editText.setText(MessageBehaviorConfig.CUSTOM_DELETED_MARK.get());
        editText.setLineColors(
                Theme.getColor(Theme.key_windowBackgroundWhiteInputField),
                Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated),
                Theme.getColor(Theme.key_text_RedRegular)
        );
        editText.setVisibility(useIcon[0] ? View.GONE : View.VISIBLE);
        layout.addView(editText, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 36, 21, 6, 21, 8));

        useIconCell.setOnClickListener(v -> {
            useIcon[0] = !useIcon[0];
            useIconCell.setChecked(useIcon[0]);
            editText.setVisibility(useIcon[0] ? View.GONE : View.VISIBLE);
            if (!useIcon[0]) {
                editText.requestFocus();
                AndroidUtilities.showKeyboard(editText);
            } else {
                AndroidUtilities.hideKeyboard(editText);
            }
        });

        AlertDialog dialog = new AlertDialog.Builder(context, getResourceProvider())
                .setTitle(getString(R.string.DeletedMark))
                .setView(layout)
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.Save), (d, which) -> {
                    MessageBehaviorConfig.USE_DELETED_ICON.set(useIcon[0]);
                    if (!useIcon[0]) {
                        String val = editText.getText() == null ? "" : editText.getText().toString().trim();
                        MessageBehaviorConfig.CUSTOM_DELETED_MARK.set(val);
                    }
                    TimeStringHelper.resetDeletedSpan();
                    if (previewCell != null) {
                        previewCell.updatePreview();
                    }
                    updateItems(false);
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                })
                .create();
        showDialog(dialog);
    }
}
