package io.github.chiyomeow.chiyogram.settings.screens.filters;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.view.View;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;

import io.github.chiyomeow.chiyogram.features.filters.FilterEngine;
import io.github.chiyomeow.chiyogram.features.filters.model.FilterModel;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;
import io.github.chiyomeow.chiyogram.settings.components.filters.RegexFilterPopup;

/**
 * Modern {@link BaseChiyoSettingsActivity} screen listing global/shared regex message filters.
 */
public class RegexSharedFiltersListActivity extends BaseChiyoSettingsActivity {

    private static final int ID_ADD_FILTER = 1;
    private static final int ID_FILTER_BASE = 1000;

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.RegexFiltersSharedHeader);
    }

    @Override
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(SettingsItems.header(getString(R.string.RegexFiltersHeader)));
        items.add(UItem.asButton(ID_ADD_FILTER, R.drawable.msg_add, getString(R.string.RegexFiltersAdd)).accent());

        ArrayList<FilterModel> filters = FilterEngine.getRegexFilters();
        for (int i = 0; i < filters.size(); i++) {
            FilterModel model = filters.get(i);
            items.add(SettingsItems.toggle(ID_FILTER_BASE + i, model.regex, model.enabled));
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        if (item.id == ID_ADD_FILTER) {
            presentFragment(new RegexFilterEditActivity());
            return;
        }
        if (item.id >= ID_FILTER_BASE) {
            int filterIndex = item.id - ID_FILTER_BASE;
            ArrayList<FilterModel> filters = FilterEngine.getRegexFilters();
            if (filterIndex < 0 || filterIndex >= filters.size()) {
                return;
            }
            boolean tappedBody = LocaleController.isRTL
                    ? x > dp(76)
                    : x < (view.getMeasuredWidth() - dp(76));
            if (tappedBody) {
                RegexFilterPopup.show(this, view, x, y, filterIndex, () -> updateItems(true));
            } else {
                FilterModel model = filters.get(filterIndex);
                model.enabled = !model.enabled;
                FilterEngine.saveFilter(filters);
                updateItems(true);
            }
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (item != null && item.id >= ID_FILTER_BASE) {
            int filterIndex = item.id - ID_FILTER_BASE;
            ArrayList<FilterModel> filters = FilterEngine.getRegexFilters();
            if (filterIndex >= 0 && filterIndex < filters.size()) {
                RegexFilterPopup.show(this, view, x, y, filterIndex, () -> updateItems(true));
                return true;
            }
        }
        return super.onLongClick(item, view, position, x, y);
    }
}
