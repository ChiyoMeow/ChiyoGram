package io.github.chiyomeow.chiyogram.ui.dialogs;

import android.annotation.SuppressLint;
import android.view.View;
import android.view.ViewParent;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.LaunchActivity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Pure-Java popup menu builder anchored to a view, using Telegram Core's {@link ItemOptions}
 * when attached inside an active fragment and falling back to {@link ActionBarMenuItem} submenu.
 */
@SuppressLint("ViewConstructor")
public class PopupBuilder extends ActionBarMenuItem {

    @FunctionalInterface
    public interface OnItemSelectedListener {
        void onItemSelected(int index, CharSequence text);
    }

    static final class Entry {
        final int index;
        final CharSequence text;

        Entry(int index, CharSequence text) {
            this.index = index;
            this.text = text;
        }
    }

    private final View anchorView;
    private final boolean dialog;
    private List<Entry> entries = Collections.emptyList();
    private OnItemSelectedListener clickListener;
    private int selectedIndex = -1;

    public PopupBuilder(View anchorView) {
        this(anchorView, false);
    }

    public PopupBuilder(View anchorView, boolean dialog) {
        super(anchorView.getContext(), null, Theme.ACTION_BAR_WHITE_SELECTOR_COLOR, 0xFFB3B3B3);
        this.anchorView = anchorView;
        this.dialog = dialog;
        setAnchor(anchorView);
        setShowOnTop(dialog);
        setVerticalScrollBarEnabled(true);
    }

    public PopupBuilder setSelectedIndex(int index) {
        this.selectedIndex = index;
        return this;
    }

    public void setItems(CharSequence[] items, OnItemSelectedListener listener) {
        setItems(items == null ? Collections.emptyList() : Arrays.asList(items), listener);
    }

    public void setItems(List<? extends CharSequence> items, OnItemSelectedListener listener) {
        removeAllSubItems();
        List<CharSequence> snapshot = items == null
                ? Collections.emptyList()
                : new ArrayList<>(items);
        List<Entry> collected = collectNonNullEntries(snapshot);
        for (Entry entry : collected) {
            addSubItem(entry.index, entry.text);
        }
        this.entries = collected;
        this.clickListener = listener;
        setDelegate(index -> {
            if (listener == null || index < 0 || index >= snapshot.size()) {
                return;
            }
            CharSequence item = snapshot.get(index);
            if (item != null) {
                listener.onItemSelected(index, item);
            }
        });
    }

    public void show() {
        if (!dialog && showWithItemOptions()) {
            return;
        }
        toggleSubMenu();
    }

    static List<Entry> collectNonNullEntries(List<? extends CharSequence> items) {
        if (items == null || items.isEmpty()) {
            return Collections.emptyList();
        }
        List<Entry> collected = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            CharSequence item = items.get(i);
            if (item != null) {
                collected.add(new Entry(i, item));
            }
        }
        return collected;
    }

    private boolean showWithItemOptions() {
        if (entries.isEmpty() || !anchorView.isAttachedToWindow()) {
            return false;
        }
        BaseFragment fragment = LaunchActivity.getSafeLastFragment();
        if (fragment == null) {
            return false;
        }
        View rootView = fragment.getFragmentView();
        if (rootView == null || !isDescendantOf(anchorView, rootView)) {
            return false;
        }
        ItemOptions options = ItemOptions.makeOptions(fragment, anchorView);
        ViewParent parent = anchorView.getParent();
        if (parent instanceof RecyclerListView recyclerListView) {
            options.setScrimViewBackground(recyclerListView.getClipBackground(anchorView));
        }
        if (entries.size() > 8) {
            options.setMaxHeight(AndroidUtilities.dp(420f));
        }
        boolean useCheck = selectedIndex >= 0;
        for (Entry entry : entries) {
            final int idx = entry.index;
            final CharSequence text = entry.text;
            if (useCheck) {
                options.addChecked(idx == selectedIndex, text, () -> {
                    if (clickListener != null) {
                        clickListener.onItemSelected(idx, text);
                    }
                });
            } else {
                options.add(text, () -> {
                    if (clickListener != null) {
                        clickListener.onItemSelected(idx, text);
                    }
                });
            }
        }
        options.show();
        return true;
    }

    private static boolean isDescendantOf(View child, View ancestor) {
        ViewParent current = child != null ? child.getParent() : null;
        if (child == ancestor) {
            return true;
        }
        while (current instanceof View view) {
            if (view == ancestor) {
                return true;
            }
            current = view.getParent();
        }
        return false;
    }
}
