package io.github.chiyomeow.chiyogram.settings.base;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Parcelable;
import android.text.TextUtils;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Components.Bulletin;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.AppRestartBridge;
import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;

/**
 * Modern Telegram-Core-native settings base built directly on {@link UniversalFragment},
 * {@code SimpleActionBar}, sectioned cards ({@code listView.setSections()}), and {@link UItem}.
 *
 * <p>Provides uniform deep-link row highlighting, validated value import confirmation,
 * long-press copy-link / copy-value actions, and app-restart bulletins without any dependency
 * on legacy {@code CellGroup} or {@code ConfigItem}.
 */
public abstract class BaseChiyoSettingsActivity extends UniversalFragment implements SettingsNavigation {

    protected static final class RowMeta {
        public final String rowKey;
        @Nullable
        public final ConfigKey<?> configKey;

        RowMeta(String rowKey, @Nullable ConfigKey<?> configKey) {
            this.rowKey = rowKey;
            this.configKey = configKey;
        }
    }

    private final Map<Integer, RowMeta> rowMetaById = new HashMap<>();
    private final Map<String, Integer> rowIdByKey = new HashMap<>();

    @Nullable
    private Runnable pendingDeepLinkAction;

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    protected RecyclerListView getListViewForSimpleGlass() {
        return listView;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    /**
     * Hook invoked BEFORE {@link UniversalFragment#createView(Context)} builds {@code listView}
     * and invokes the initial {@link #fillItems(ArrayList, UniversalAdapter)}. Subclasses that
     * embed custom preview views should initialize them here.
     */
    protected void onPrepareViews(Context context) {
    }

    /**
     * Hook invoked AFTER {@link UniversalFragment#createView(Context)} finishes configuring
     * {@code simpleActionBar} and sectioned {@code listView}.
     */
    protected void onViewCreated(Context context) {
    }

    protected void onActionBarItemClick(int id) {
    }

    @Nullable
    protected String getSettingsPrefix() {
        return null;
    }

    protected abstract void buildItems(ArrayList<UItem> items, UniversalAdapter adapter);

    protected void onConfigImported(String rowKey, Object value) {
    }

    @Override
    public View createView(Context context) {
        onPrepareViews(context);
        setHasOwnBackground(true);
        fragmentView = super.createView(context);

        if (simpleActionBar != null) {
            if (AndroidUtilities.isTablet()) {
                simpleActionBar.setOccupyStatusBar(false);
            }
            simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
                @Override
                public void onItemClick(int id) {
                    if (id == -1) {
                        finishFragment();
                    } else {
                        onActionBarItemClick(id);
                    }
                }
            });
        }

        listView.setVerticalScrollBarEnabled(false);
        listView.setSections();
        listView.setSectionsDrawBackground(true);

        onViewCreated(context);

        if (pendingDeepLinkAction != null) {
            Runnable action = pendingDeepLinkAction;
            pendingDeepLinkAction = null;
            AndroidUtilities.runOnUIThread(action);
        }

        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        updateItems(false);
    }

    @Override
    protected final void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        rowMetaById.clear();
        rowIdByKey.clear();
        buildItems(items, adapter);
    }

    protected final UItem addRow(
            ArrayList<UItem> items,
            UItem item,
            @Nullable String rowKey,
            @Nullable ConfigKey<?> configKey
    ) {
        if (rowKey != null && !rowKey.isEmpty()) {
            rowMetaById.put(item.id, new RowMeta(rowKey, configKey));
            rowIdByKey.put(rowKey, item.id);
        }
        items.add(item);
        return item;
    }

    protected final void updateItems(boolean animated) {
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(animated);
        }
    }

    protected final void showRestartBulletin() {
        Context context = getParentActivity();
        if (context == null) {
            return;
        }
        BulletinFactory.of(this).createSimpleBulletin(
                R.raw.chats_infotip,
                getString(R.string.RestartAppToTakeEffect),
                getString(R.string.RestartApp),
                Bulletin.DURATION_PROLONG,
                () -> AppRestartBridge.requestRestart(context)
        ).show();
    }

    protected final void rebuildParentFragments(int flags) {
        if (parentLayout == null) {
            return;
        }
        if (listView == null || listView.getLayoutManager() == null) {
            parentLayout.rebuildFragments(flags);
            return;
        }
        RecyclerView.LayoutManager lm = listView.getLayoutManager();
        Parcelable state = lm.onSaveInstanceState();
        parentLayout.rebuildFragments(flags);
        if (state != null) {
            lm.onRestoreInstanceState(state);
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        String prefix = getSettingsPrefix();
        if (prefix == null || prefix.isEmpty() || item == null) {
            return false;
        }
        RowMeta meta = rowMetaById.get(item.id);
        if (meta == null || meta.rowKey == null || meta.rowKey.isEmpty()) {
            return false;
        }
        ItemOptions options = ItemOptions.makeOptions(this, view);
        Drawable scrimBg = listView != null ? listView.getClipBackground(view) : null;
        options.setScrimViewBackground(scrimBg);

        String linkPrefix = getMessagesController().linkPrefix;
        String key = meta.rowKey;
        options.add(R.drawable.msg_link2, getString(R.string.CopyLink), () -> {
            AndroidUtilities.addToClipboard(String.format(
                    Locale.US, "https://%s/nasettings/%s?r=%s", linkPrefix, prefix, key));
            BulletinFactory.of(this).createCopyLinkBulletin().show();
        });

        String exportableValue = formatShareableValue(meta.configKey);
        options.addIf(exportableValue != null && !exportableValue.isEmpty(),
                R.drawable.msg_copy,
                getString(R.string.BackupSettings),
                () -> {
                    AndroidUtilities.addToClipboard(String.format(
                            Locale.US, "https://%s/nasettings/%s?r=%s&v=%s",
                            linkPrefix, prefix, key, exportableValue));
                    BulletinFactory.of(this).createCopyLinkBulletin().show();
                });

        options.show();
        return true;
    }

    @Override
    public boolean hasRowKey(@Nullable String key) {
        return key != null && rowIdByKey.containsKey(key);
    }

    @Override
    public void scrollToRow(@Nullable String key, @Nullable Runnable unknown) {
        if (TextUtils.isEmpty(key)) {
            if (unknown != null) {
                unknown.run();
            }
            return;
        }
        if (listView == null || listView.adapter == null || listView.layoutManager == null) {
            pendingDeepLinkAction = () -> scrollToRow(key, unknown);
            return;
        }
        int position = resolveAdapterPosition(key);
        if (position >= 0) {
            final int finalPosition = position;
            listView.highlightRow(() -> {
                listView.layoutManager.scrollToPositionWithOffset(finalPosition, dp(60));
                return finalPosition;
            });
        } else if (unknown != null) {
            unknown.run();
        }
    }

    @Override
    public void importToRow(@Nullable String key, @Nullable String value, @Nullable Runnable unknown) {
        if (TextUtils.isEmpty(key)) {
            if (unknown != null) {
                unknown.run();
            }
            return;
        }
        if (listView == null || listView.adapter == null) {
            pendingDeepLinkAction = () -> importToRow(key, value, unknown);
            return;
        }
        Integer itemId = rowIdByKey.get(key);
        RowMeta meta = itemId != null ? rowMetaById.get(itemId) : null;
        Context context = getParentActivity();
        if (context == null || meta == null || meta.configKey == null) {
            scrollToRow(key, unknown);
            return;
        }
        Object parsed = parseImportValue(meta.configKey, value);
        if (parsed == null) {
            scrollToRow(key, unknown);
            return;
        }
        ConfigKey<?> targetKey = meta.configKey;
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(getString(R.string.ImportSettings));
        builder.setMessage(getString(R.string.ImportSettingsAlert));
        builder.setNegativeButton(getString(R.string.Cancel), (dialog, which) -> scrollToRow(key, unknown));
        builder.setPositiveButton(getString(R.string.Import), (dialog, which) -> {
            applyParsedValue(targetKey, parsed);
            onConfigImported(key, parsed);
            updateItems(true);
            scrollToRow(key, unknown);
        });
        builder.show();
    }

    private int resolveAdapterPosition(String key) {
        Integer itemId = rowIdByKey.get(key);
        if (itemId != null) {
            int count = listView.adapter.getItemCount();
            for (int i = 0; i < count; i++) {
                UItem item = listView.adapter.getItem(i);
                if (item != null && item.id == itemId) {
                    return i;
                }
            }
        }
        try {
            int numericPos = Integer.parseInt(key);
            if (numericPos >= 0 && numericPos < listView.adapter.getItemCount()) {
                return numericPos;
            }
        } catch (NumberFormatException ignore) {
        }
        return -1;
    }

    @Nullable
    public static String formatShareableValue(@Nullable ConfigKey<?> configKey) {
        if (configKey == null || configKey.getBackupPolicy() != BackupPolicy.NORMAL) {
            return null;
        }
        Object value = configKey.get();
        return value != null ? String.valueOf(value) : null;
    }

    /**
     * Parses and validates a deep-link {@code v=} value string against {@code configKey}.
     *
     * <p>Only {@link BackupPolicy#NORMAL} keys are importable via URL deep links so sensitive
     * credentials ({@code EXPLICIT_OPT_IN}), device-local state ({@code DEVICE_ONLY}), and
     * secrets ({@code NEVER}) can never be overwritten through external links.
     */
    @Nullable
    public static Object parseImportValue(@Nullable ConfigKey<?> configKey, @Nullable String rawValue) {
        if (configKey == null || rawValue == null || configKey.getBackupPolicy() != BackupPolicy.NORMAL) {
            return null;
        }
        Object parsed;
        switch (configKey.getValueType()) {
            case BOOLEAN:
                if ("true".equalsIgnoreCase(rawValue)) {
                    parsed = Boolean.TRUE;
                } else if ("false".equalsIgnoreCase(rawValue)) {
                    parsed = Boolean.FALSE;
                } else {
                    return null;
                }
                break;
            case INT:
                try {
                    parsed = new BigDecimal(rawValue.trim()).intValueExact();
                } catch (NumberFormatException | ArithmeticException e) {
                    return null;
                }
                break;
            case LONG:
                try {
                    parsed = new BigDecimal(rawValue.trim()).longValueExact();
                } catch (NumberFormatException | ArithmeticException e) {
                    return null;
                }
                break;
            case FLOAT:
                try {
                    float f = Float.parseFloat(rawValue.trim());
                    if (Float.isNaN(f) || Float.isInfinite(f)) {
                        return null;
                    }
                    parsed = f;
                } catch (NumberFormatException e) {
                    return null;
                }
                break;
            case STRING:
                parsed = rawValue;
                break;
            default:
                return null;
        }
        return configKey.isValidRawObject(parsed) ? parsed : null;
    }

    @SuppressWarnings("unchecked")
    public static <T> void applyParsedValue(ConfigKey<T> configKey, Object parsedValue) {
        if (configKey == null || !configKey.isValidRawObject(parsedValue)) {
            return;
        }
        configKey.set((T) parsedValue);
    }
}
