package tw.nekomimi.nekogram.settings;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.ColoredImageSpan;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import tw.nekomimi.nekogram.NekoConfig;
import tw.nekomimi.nekogram.config.CellGroup;
import tw.nekomimi.nekogram.config.cell.AbstractConfigCell;
import tw.nekomimi.nekogram.config.cell.ConfigCellCustom;
import tw.nekomimi.nekogram.config.cell.ConfigCellDivider;
import tw.nekomimi.nekogram.config.cell.ConfigCellHeader;
import tw.nekomimi.nekogram.config.cell.ConfigCellTextCheck;
import tw.nekomimi.nekogram.config.cell.ConfigCellTextCheckIcon;
import io.github.chiyomeow.chiyogram.settings.screens.filters.RegexFiltersSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.privacy.GhostModeSettingsActivity;
import io.github.chiyomeow.chiyogram.features.messages.TimeStringHelper;
import io.github.chiyomeow.chiyogram.settings.components.ayu.DeletedMarkColorCell;
import io.github.chiyomeow.chiyogram.settings.components.ayu.DeletedMessagePreviewCell;
import xyz.nextalone.nagram.NaConfig;

@SuppressLint("RtlHardcoded")
@SuppressWarnings({"unused", "FieldCanBeLocal"})
public class NekoAyuSettingsActivity extends BaseNekoXSettingsActivity {

    private static final int CUSTOM_ITEM_DELETED_PREVIEW = 980;
    private static final int CUSTOM_ITEM_DELETED_MARK = 981;
    private static final int CUSTOM_ITEM_DELETED_MARK_COLOR = 982;

    private ListAdapter listAdapter;
    private DeletedMessagePreviewCell previewCell;

    @Override
    protected RecyclerListView.SelectionAdapter getListAdapter() {
        return listAdapter;
    }

    @Override
    protected CellGroup getCellGroup() {
        return cellGroup;
    }

    @Override
    protected String getSettingsPrefix() {
        return "ayu";
    }

    private final CellGroup cellGroup = new CellGroup(this);

    // AyuMoments navigation
    private final AbstractConfigCell headerAyuMoments = cellGroup.appendCell(new ConfigCellHeader("AyuMoments"));
    private final AbstractConfigCell ghostModeRow = cellGroup.appendCell(new ConfigCellTextCheckIcon(
            null, "GhostMode", getString(R.string.GhostMode), R.drawable.ayu_ghost, true,
            () -> presentFragment(new GhostModeSettingsActivity())));
    private final AbstractConfigCell regexFiltersRow = cellGroup.appendCell(new ConfigCellTextCheckIcon(
            null, "RegexFilters", getString(R.string.RegexFilters), R.drawable.menu_tag_filter, true,
            () -> presentFragment(new RegexFiltersSettingsActivity())));
    private final AbstractConfigCell spySettingsRow = cellGroup.appendCell(new ConfigCellTextCheckIcon(
            null, "SpySettings", getString(R.string.SpySettings), R.drawable.msg_bot, false,
            () -> presentFragment(new NekoSpySettingsActivity())));
    private final AbstractConfigCell dividerAyuMoments = cellGroup.appendCell(new ConfigCellDivider());

    // Customization
    private final AbstractConfigCell headerCustomization = cellGroup.appendCell(new ConfigCellHeader(getString(R.string.AyuCustomization)));
    private final AbstractConfigCell deletedPreviewRow = cellGroup.appendCell(new ConfigCellCustom(null, CUSTOM_ITEM_DELETED_PREVIEW, false));
    private final AbstractConfigCell translucentDeletedMessagesRow = cellGroup.appendCell(new ConfigCellTextCheck(NaConfig.INSTANCE.getTranslucentDeletedMessages()));
    private final AbstractConfigCell deletedMarkRow = cellGroup.appendCell(new ConfigCellCustom("DeletedMark", CUSTOM_ITEM_DELETED_MARK, true));
    private final AbstractConfigCell deletedMarkColorRow = cellGroup.appendCell(new ConfigCellCustom("DeletedMarkColor", CUSTOM_ITEM_DELETED_MARK_COLOR, false));
    private final AbstractConfigCell dividerCustomization = cellGroup.appendCell(new ConfigCellDivider());

    // Extras
    private final AbstractConfigCell localPremiumRow = cellGroup.appendCell(new ConfigCellTextCheck(NekoConfig.localPremium));
    private final AbstractConfigCell disableAdsRow = cellGroup.appendCell(new ConfigCellTextCheck(NaConfig.INSTANCE.getDisableAds()));
    private final AbstractConfigCell ghostModeIndicatorRow = cellGroup.appendCell(new ConfigCellTextCheck(NekoConfig.showGhostModeStatus, null, getString(R.string.GhostModeStatusIndicator)));
    private final AbstractConfigCell dividerExtras = cellGroup.appendCell(new ConfigCellDivider());

    public NekoAyuSettingsActivity() {
        addRowsToMap(cellGroup);
    }

    @Override
    public View createView(Context context) {
        View superView = super.createView(context);

        listAdapter = new ListAdapter(context);
        listView.setAdapter(listAdapter);

        setupDefaultListeners();

        cellGroup.callBackSettingsChanged = (key, newValue) -> {
            if (key.equals(NaConfig.INSTANCE.getTranslucentDeletedMessages().getKey())) {
                if (previewCell != null) {
                    previewCell.updatePreview();
                }
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
            } else if (key.equals(NekoConfig.localPremium.getKey()) || key.equals(NekoConfig.showGhostModeStatus.getKey())) {
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainUserInfoChanged);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
            }
        };

        return superView;
    }

    @Override
    protected void onCustomCellClick(View view, int position, float x, float y) {
        if (position == cellGroup.rows.indexOf(deletedMarkRow)) {
            showDeletedMarkDialog();
        }
    }

    private void showDeletedMarkDialog() {
        Context context = getParentActivity();
        if (context == null) {
            return;
        }

        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);

        final boolean[] useIcon = {NaConfig.INSTANCE.getUseDeletedIcon().Bool()};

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
        editText.setText(NaConfig.INSTANCE.getCustomDeletedMark().String());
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
                    NaConfig.INSTANCE.getUseDeletedIcon().setConfigBool(useIcon[0]);
                    if (!useIcon[0]) {
                        String val = editText.getText() == null ? "" : editText.getText().toString().trim();
                        NaConfig.INSTANCE.getCustomDeletedMark().setConfigString(val);
                    }
                    TimeStringHelper.resetDeletedSpan();
                    if (previewCell != null) {
                        previewCell.updatePreview();
                    }
                    int idx = cellGroup.rows.indexOf(deletedMarkRow);
                    if (idx >= 0 && listAdapter != null) {
                        listAdapter.notifyItemChanged(idx);
                    }
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                })
                .create();
        showDialog(dialog);
    }

    @Override
    public int getBaseGuid() {
        return 17000;
    }

    @Override
    public int getDrawable() {
        return R.drawable.msg_reactions2;
    }

    @Override
    public String getTitle() {
        return "AyuMoments";
    }

    private class ListAdapter extends BaseListAdapter {
        public ListAdapter(Context context) {
            super(context);
        }

        @Override
        protected View onCreateCustomViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == CUSTOM_ITEM_DELETED_PREVIEW) {
                previewCell = new DeletedMessagePreviewCell(mContext, NekoAyuSettingsActivity.this);
                return previewCell;
            } else if (viewType == CUSTOM_ITEM_DELETED_MARK) {
                return new TextSettingsCell(mContext);
            } else if (viewType == CUSTOM_ITEM_DELETED_MARK_COLOR) {
                DeletedMarkColorCell cell = new DeletedMarkColorCell(mContext);
                cell.setOnColorSelectedListener(color -> {
                    NaConfig.INSTANCE.getDeletedMarkColor().setConfigInt(color);
                    TimeStringHelper.resetDeletedSpan();
                    if (previewCell != null) {
                        previewCell.updatePreview();
                    }
                    int idx = cellGroup.rows.indexOf(deletedMarkRow);
                    if (idx >= 0) {
                        notifyItemChanged(idx);
                    }
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                });
                return cell;
            }
            return null;
        }

        @Override
        protected void onBindCustomViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            int type = holder.getItemViewType();
            if (type == CUSTOM_ITEM_DELETED_PREVIEW) {
                if (holder.itemView instanceof DeletedMessagePreviewCell cell) {
                    previewCell = cell;
                    cell.updatePreview();
                }
            } else if (type == CUSTOM_ITEM_DELETED_MARK) {
                TextSettingsCell cell = (TextSettingsCell) holder.itemView;
                boolean divider = cellGroup.needSetDivider(deletedMarkRow);
                int markColor = NaConfig.INSTANCE.getDeletedMarkColor().Int();
                if (NaConfig.INSTANCE.getUseDeletedIcon().Bool()) {
                    Drawable icon = ContextCompat.getDrawable(mContext, R.drawable.msg_delete_solar);
                    SpannableStringBuilder ssb = new SpannableStringBuilder("\u200B");
                    if (icon != null) {
                        icon = icon.mutate();
                        ColoredImageSpan span = new ColoredImageSpan(icon, true);
                        span.setSize(dp(22));
                        int tint = markColor != 0 ? markColor : Theme.getColor(Theme.key_windowBackgroundWhiteGrayText3);
                        span.setOverrideColor(tint);
                        ssb.setSpan(span, 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                    cell.setTextAndValue(getString(R.string.DeletedMark), ssb, divider);
                } else {
                    String custom = NaConfig.INSTANCE.getCustomDeletedMark().String();
                    String display = TextUtils.isEmpty(custom) ? getString(R.string.DeletedMessage) : custom;
                    if (markColor != 0) {
                        SpannableStringBuilder ssb = new SpannableStringBuilder(display);
                        ssb.setSpan(new ForegroundColorSpan(markColor), 0, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        cell.setTextAndValue(getString(R.string.DeletedMark), ssb, divider);
                    } else {
                        cell.setTextAndValue(getString(R.string.DeletedMark), display, divider);
                    }
                }
            } else if (type == CUSTOM_ITEM_DELETED_MARK_COLOR) {
                DeletedMarkColorCell cell = (DeletedMarkColorCell) holder.itemView;
                cell.setSelectedColor(NaConfig.INSTANCE.getDeletedMarkColor().Int());
            }
        }
    }
}
