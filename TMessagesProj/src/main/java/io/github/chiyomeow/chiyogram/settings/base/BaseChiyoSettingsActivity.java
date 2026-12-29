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
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.function.Supplier;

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
        @Nullable
        public final Supplier<Object> effectiveValueSupplier;

        RowMeta(
                String rowKey,
                @Nullable ConfigKey<?> configKey,
                @Nullable Supplier<Object> effectiveValueSupplier
        ) {
            this.rowKey = rowKey;
            this.configKey = configKey;
            this.effectiveValueSupplier = effectiveValueSupplier;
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

    /**
     * Pre-write validation hook invoked before deep-link value import writes to {@code configKey}.
     * Subclasses with dynamic invariants (such as locked Ghost Mode switches) override this to
     * reject disallowed imports before mutating persisted state.
     */
    protected boolean canImportConfig(String rowKey, ConfigKey<?> configKey, Object parsedValue) {
        return true;
    }

    @FunctionalInterface
    public interface ImportPreWriteValidator {
        boolean allow(String rowKey, ConfigKey<?> configKey, Object parsedValue);
    }

    /**
     * Optional compatibility mapping from legacy numeric {@code r=<index>} deep-link indices
     * to canonical string row keys.
     */
    @Nullable
    protected String resolveLegacyRowIndex(int legacyIndex) {
        return null;
    }

    /**
     * Optional fallback row key (for example, a controlling parent toggle) to highlight when a
     * deep link targets a conditional row that is currently hidden.
     */
    @Nullable
    protected String resolveHiddenRowFallback(String rowKey) {
        return null;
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
        return addRow(items, item, rowKey, configKey, null);
    }

    protected final UItem addRow(
            ArrayList<UItem> items,
            UItem item,
            @Nullable String rowKey,
            @Nullable ConfigKey<?> configKey,
            @Nullable Supplier<Object> effectiveValueSupplier
    ) {
        if (rowKey != null && !rowKey.isEmpty()) {
            rowMetaById.put(item.id, new RowMeta(rowKey, configKey, effectiveValueSupplier));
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
        ItemOptions options = makeRowLongClickOptions(view);
        addDefaultLongClickOptions(options, item);
        options.show();
        return true;
    }

    protected final ItemOptions makeRowLongClickOptions(View view) {
        ItemOptions options = ItemOptions.makeOptions(this, view);
        Drawable scrimBg = listView != null ? listView.getClipBackground(view) : null;
        options.setScrimViewBackground(scrimBg);
        return options;
    }

    protected final void addDefaultLongClickOptions(ItemOptions options, @Nullable UItem item) {
        String prefix = getSettingsPrefix();
        if (prefix == null || prefix.isEmpty() || item == null) {
            return;
        }
        RowMeta meta = rowMetaById.get(item.id);
        if (meta == null || meta.rowKey == null || meta.rowKey.isEmpty()) {
            return;
        }
        String linkPrefix = getMessagesController().linkPrefix;
        String key = meta.rowKey;
        options.add(R.drawable.msg_link2, getString(R.string.CopyLink), () -> {
            AndroidUtilities.addToClipboard(buildSettingsLink(linkPrefix, prefix, key, null));
            BulletinFactory.of(this).createCopyLinkBulletin().show();
        });

        String exportableValue = formatShareableValue(meta.configKey, meta.effectiveValueSupplier);
        options.addIf(exportableValue != null && !exportableValue.isEmpty(),
                R.drawable.msg_copy,
                getString(R.string.BackupSettings),
                () -> {
                    AndroidUtilities.addToClipboard(buildSettingsLink(linkPrefix, prefix, key, exportableValue));
                    BulletinFactory.of(this).createCopyLinkBulletin().show();
                });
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

    /**
     * Whether {@link #importToRow(String, String, Runnable)} accepts legacy numeric row indices
     * in addition to explicitly registered stable string {@code rowKey}s.
     *
     * <p>Subclasses with conditional or expandable layouts override this to return {@code false}
     * so numeric links navigate only and only an exact registered stable {@code rowKey} may enter
     * the config import confirmation flow.
     */
    protected boolean allowLegacyNumericImport() {
        return true;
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
        RowMeta meta = resolveRowMetaForImport(key);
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
        String resolvedKey = meta.rowKey;
        ConfigKey<?> targetKey = meta.configKey;
        if (!canImportConfig(resolvedKey, targetKey, parsed)) {
            scrollToRow(resolvedKey, unknown);
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(getString(R.string.ImportSettings));
        builder.setMessage(getString(R.string.ImportSettingsAlert));
        builder.setNegativeButton(getString(R.string.Cancel), (dialog, which) -> scrollToRow(resolvedKey, unknown));
        builder.setPositiveButton(getString(R.string.Import), (dialog, which) -> {
            if (applyValidatedImport(resolvedKey, targetKey, parsed, this::canImportConfig)) {
                onConfigImported(resolvedKey, parsed);
            }
            updateItems(true);
            scrollToRow(resolvedKey, unknown);
        });
        builder.show();
    }

    @Nullable
    private RowMeta resolveRowMetaForImport(@Nullable String rawKey) {
        if (rawKey == null || rawKey.isEmpty()) {
            return null;
        }
        if (!allowLegacyNumericImport()) {
            // Strictly require an exact explicitly registered stable string rowKey; never map
            // legacy numeric indices or fall back to raw adapter positions during value import.
            if (parseNonNegativeInt(rawKey) != null) {
                return null;
            }
            Integer itemId = rowIdByKey.get(rawKey);
            return itemId != null ? rowMetaById.get(itemId) : null;
        }
        return resolveRowMeta(rawKey);
    }

    @Nullable
    private RowMeta resolveRowMeta(@Nullable String rawKey) {
        if (rawKey == null || rawKey.isEmpty()) {
            return null;
        }
        String effectiveKey = resolveRowKey(rawKey, this::resolveLegacyRowIndex);
        Integer itemId = effectiveKey != null ? rowIdByKey.get(effectiveKey) : null;
        if (itemId != null) {
            return rowMetaById.get(itemId);
        }
        if (listView != null && listView.adapter != null) {
            Integer numericPos = parseNonNegativeInt(rawKey);
            if (numericPos != null && numericPos < listView.adapter.getItemCount()) {
                UItem item = listView.adapter.getItem(numericPos);
                if (item != null) {
                    return rowMetaById.get(item.id);
                }
            }
        }
        return null;
    }

    private int resolveAdapterPosition(String key) {
        String effectiveKey = resolveRowKey(key, this::resolveLegacyRowIndex);
        int position = findAdapterPositionByRowKey(effectiveKey);
        if (position >= 0) {
            return position;
        }
        if (effectiveKey != null) {
            String fallbackKey = resolveHiddenRowFallback(effectiveKey);
            if (fallbackKey != null && !fallbackKey.equals(effectiveKey)) {
                int fallbackPos = findAdapterPositionByRowKey(fallbackKey);
                if (fallbackPos >= 0) {
                    return fallbackPos;
                }
            }
        }
        Integer numericPos = parseNonNegativeInt(key);
        if (numericPos != null && numericPos < listView.adapter.getItemCount()) {
            return numericPos;
        }
        return -1;
    }

    private int findAdapterPositionByRowKey(@Nullable String rowKey) {
        Integer itemId = rowKey != null ? rowIdByKey.get(rowKey) : null;
        if (itemId == null) {
            return -1;
        }
        int count = listView.adapter.getItemCount();
        for (int i = 0; i < count; i++) {
            UItem item = listView.adapter.getItem(i);
            if (item != null && item.id == itemId) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Parses a strictly ASCII non-negative decimal integer (rejecting signs such as {@code +2}
     * and non-ASCII Unicode digits such as fullwidth {@code ２} or Arabic-Indic {@code ٢}).
     */
    @Nullable
    public static Integer parseNonNegativeInt(@Nullable String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') {
                return null;
            }
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException ignore) {
            return null;
        }
    }

    /**
     * Resolves a deep-link {@code r=} parameter for value import. When
     * {@code allowLegacyNumericImport} is {@code false}, only an explicitly registered non-numeric
     * stable string {@code rowKey} resolves; all numeric or unknown inputs return {@code null}.
     */
    @Nullable
    public static String resolveImportRowKey(
            @Nullable String rawKey,
            boolean allowLegacyNumericImport,
            @Nullable IntFunction<String> legacyIndexResolver,
            @Nullable java.util.function.Predicate<String> registeredRowKeyCheck
    ) {
        if (rawKey == null || rawKey.isEmpty()) {
            return null;
        }
        if (!allowLegacyNumericImport) {
            if (parseNonNegativeInt(rawKey) != null) {
                return null;
            }
            if (registeredRowKeyCheck != null && !registeredRowKeyCheck.test(rawKey)) {
                return null;
            }
            return rawKey;
        }
        return resolveRowKey(rawKey, legacyIndexResolver);
    }

    /**
     * Resolves a deep-link {@code r=} parameter, translating legacy numeric row indices via
     * {@code legacyIndexResolver} when available.
     */
    @Nullable
    public static String resolveRowKey(
            @Nullable String rawKey,
            @Nullable IntFunction<String> legacyIndexResolver
    ) {
        if (rawKey == null || rawKey.isEmpty()) {
            return null;
        }
        if (legacyIndexResolver != null) {
            Integer numeric = parseNonNegativeInt(rawKey);
            if (numeric != null) {
                String mapped = legacyIndexResolver.apply(numeric);
                if (mapped != null && !mapped.isEmpty()) {
                    return mapped;
                }
            }
        }
        return rawKey;
    }

    /**
     * Builds a properly percent-encoded ChiyoGram settings deep link.
     */
    public static String buildSettingsLink(
            String linkPrefix,
            String screenPrefix,
            String rowKey,
            @Nullable String exportableValue
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("https://")
                .append(linkPrefix)
                .append("/nasettings/")
                .append(encodeQueryComponent(screenPrefix))
                .append("?r=")
                .append(encodeQueryComponent(rowKey));
        if (exportableValue != null && !exportableValue.isEmpty()) {
            sb.append("&v=").append(encodeQueryComponent(exportableValue));
        }
        return sb.toString();
    }

    /**
     * Pure-Java RFC 3986 percent-encoder for URL query parameter names and values.
     * Unreserved characters ({@code A-Z a-z 0-9 - _ . ~}) remain unencoded; all other UTF-8
     * bytes (including {@code &}, {@code #}, {@code +}, {@code =}, spaces, and non-ASCII) are
     * encoded as {@code %XX}.
     */
    public static String encodeQueryComponent(@Nullable String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        StringBuilder out = new StringBuilder(bytes.length + 8);
        for (byte b : bytes) {
            int unsigned = b & 0xFF;
            if ((unsigned >= 'A' && unsigned <= 'Z')
                    || (unsigned >= 'a' && unsigned <= 'z')
                    || (unsigned >= '0' && unsigned <= '9')
                    || unsigned == '-' || unsigned == '_' || unsigned == '.' || unsigned == '~') {
                out.append((char) unsigned);
            } else {
                out.append('%');
                out.append(Character.toUpperCase(Character.forDigit((unsigned >> 4) & 0xF, 16)));
                out.append(Character.toUpperCase(Character.forDigit(unsigned & 0xF, 16)));
            }
        }
        return out.toString();
    }

    @Nullable
    public static String formatShareableValue(@Nullable ConfigKey<?> configKey) {
        return formatShareableValue(configKey, null);
    }

    @Nullable
    public static String formatShareableValue(
            @Nullable ConfigKey<?> configKey,
            @Nullable Supplier<Object> effectiveValueSupplier
    ) {
        if (configKey == null || configKey.getBackupPolicy() != BackupPolicy.NORMAL) {
            return null;
        }
        Object value = effectiveValueSupplier != null ? effectiveValueSupplier.get() : configKey.get();
        if (value == null || !configKey.isValidRawObject(value)) {
            return null;
        }
        return String.valueOf(value);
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

    /**
     * Applies {@code parsedValue} to {@code configKey} only if {@code validator} approves the
     * mutation before write. Re-checks right before writing so state changes while a confirmation
     * dialog is visible cannot bypass subclass invariants.
     */
    public static boolean applyValidatedImport(
            String rowKey,
            ConfigKey<?> configKey,
            Object parsedValue,
            @Nullable ImportPreWriteValidator validator
    ) {
        if (configKey == null || parsedValue == null || !configKey.isValidRawObject(parsedValue)) {
            return false;
        }
        if (validator != null && !validator.allow(rowKey, configKey, parsedValue)) {
            return false;
        }
        applyParsedValue(configKey, parsedValue);
        return true;
    }
}
