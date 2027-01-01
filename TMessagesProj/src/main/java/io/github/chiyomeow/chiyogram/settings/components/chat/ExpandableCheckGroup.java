package io.github.chiyomeow.chiyogram.settings.components.chat;

import androidx.annotation.Nullable;

import org.telegram.ui.Components.UItem;

import java.util.List;
import java.util.Locale;

import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Reusable helper mapping expandable multi-checkbox setting groups (such as Premium Elements and
 * Disable Swipe to Next) onto native Telegram Core {@link UItem#asExpandableSwitch} and
 * {@link UItem#asRoundCheckbox} items while preserving exact legacy toggle-all semantics.
 */
public final class ExpandableCheckGroup {

    public record ChildSpec(
            int itemId,
            String rowKey,
            ConfigKey.BooleanKey key,
            int titleResId
    ) {
    }

    private ExpandableCheckGroup() {
    }

    public static int countSelected(List<ChildSpec> children) {
        if (children == null || children.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (ChildSpec child : children) {
            if (child != null && Boolean.TRUE.equals(child.key().get())) {
                count++;
            }
        }
        return count;
    }

    /**
     * Matches legacy {@code ConfigCellTextCheck2}: the parent switch is ON whenever at least one
     * child checkbox is enabled.
     */
    public static boolean isGroupChecked(List<ChildSpec> children) {
        return countSelected(children) > 0;
    }

    /**
     * Matches legacy {@code ConfigCellTextCheck2.toggleFullChecked()}: turns all children ON only
     * when none are enabled; otherwise turns all children OFF.
     */
    public static boolean nextBulkToggleValue(List<ChildSpec> children) {
        return countSelected(children) == 0;
    }

    public static String formatBadge(List<ChildSpec> children) {
        int total = children != null ? children.size() : 0;
        return String.format(Locale.US, "%d/%d", countSelected(children), total);
    }

    /**
     * Atomically applies {@link #nextBulkToggleValue(List)} across all child keys in one batch
     * edit and returns the applied boolean state.
     */
    public static boolean applyBulkToggle(List<ChildSpec> children) {
        boolean nextValue = nextBulkToggleValue(children);
        if (children != null && !children.isEmpty()) {
            ConfigStores.main().edit(editor -> {
                for (ChildSpec child : children) {
                    if (child != null) {
                        editor.putBoolean(child.key().getKey(), nextValue);
                    }
                }
            });
        }
        return nextValue;
    }

    public static UItem buildHeaderItem(
            int headerItemId,
            CharSequence title,
            List<ChildSpec> children,
            boolean expanded,
            @Nullable Runnable onBulkToggled
    ) {
        return UItem.asExpandableSwitch(headerItemId, title, formatBadge(children))
                .setChecked(isGroupChecked(children))
                .setCollapsed(!expanded)
                .setClickCallback(v -> {
                    applyBulkToggle(children);
                    if (onBulkToggled != null) {
                        onBulkToggled.run();
                    }
                });
    }

    public static UItem buildChildItem(ChildSpec spec, CharSequence title) {
        return UItem.asRoundCheckbox(spec.itemId(), title)
                .setChecked(Boolean.TRUE.equals(spec.key().get()))
                .setPad(1);
    }
}
