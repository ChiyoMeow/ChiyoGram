package tw.nekomimi.nekogram.helpers;

import android.text.TextUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import xyz.nextalone.nagram.NaConfig;

public final class MainTabsHelper {
    public static final int MAIN_TABS_HEIGHT = 56;
    public static final int MAIN_TABS_MARGIN = 8;
    public static final int MAIN_TABS_MARGIN_COMPACT = 4;
    public static final int FILTER_TABS_HEIGHT = 36;
    public static final int TAB_WIDTH = 80;
    public static final int TAB_PADDING = 4;

    public static final String TAB_CHATS = "chats";
    public static final String TAB_CONTACTS = "contacts";
    public static final String TAB_SETTINGS = "settings";
    public static final String TAB_PROFILE = "profile";
    public static final String TAB_CALLS = "calls";

    public static final List<String> ALL_TABS = Collections.unmodifiableList(Arrays.asList(
            TAB_CHATS, TAB_CONTACTS, TAB_CALLS, TAB_SETTINGS, TAB_PROFILE
    ));

    public static final int DISPLAY_MODE_SHOW = 0;
    public static final int DISPLAY_MODE_HIDE_ON_SCROLL = 1;
    public static final int DISPLAY_MODE_HIDE = 2;

    private MainTabsHelper() {
    }

    public static boolean isMainTabsHideTitleStyle() {
        return NaConfig.INSTANCE.getMainTabsHideTitles().Bool();
    }

    public static int getMainTabsHeight() {
        return isMainTabsHideTitleStyle() ? FILTER_TABS_HEIGHT : MAIN_TABS_HEIGHT;
    }

    public static int getMainTabsMargin() {
        return isMainTabsHideTitleStyle() ? MAIN_TABS_MARGIN_COMPACT : MAIN_TABS_MARGIN;
    }

    public static int getMainTabsHeightWithMargins() {
        return getMainTabsHeight() + getMainTabsMargin() * 2;
    }

    public static int getDisplayMode() {
        int mode = NaConfig.INSTANCE.getMainTabsDisplayMode().Int();
        if (mode < DISPLAY_MODE_SHOW || mode > DISPLAY_MODE_HIDE) {
            return NaConfig.INSTANCE.getHideBottomNavigationBar().Bool() ? DISPLAY_MODE_HIDE : DISPLAY_MODE_SHOW;
        }
        return mode;
    }

    public static void setDisplayMode(int mode) {
        if (mode < DISPLAY_MODE_SHOW || mode > DISPLAY_MODE_HIDE) {
            mode = DISPLAY_MODE_SHOW;
        }
        NaConfig.INSTANCE.getMainTabsDisplayMode().setConfigInt(mode);
        NaConfig.INSTANCE.getHideBottomNavigationBar().setConfigBool(mode == DISPLAY_MODE_HIDE);
    }

    public static boolean isBottomBarHidden() {
        return getDisplayMode() == DISPLAY_MODE_HIDE || NaConfig.INSTANCE.getHideBottomNavigationBar().Bool();
    }

    public static boolean isHideOnScroll() {
        return getDisplayMode() == DISPLAY_MODE_HIDE_ON_SCROLL && !isBottomBarHidden();
    }

    public static List<String> getOrderedAllTabs() {
        String raw = NaConfig.INSTANCE.getMainTabsOrder().String();
        ArrayList<String> result = new ArrayList<>(ALL_TABS.size());
        if (!TextUtils.isEmpty(raw)) {
            for (String part : raw.split(",")) {
                String key = part.trim();
                if (ALL_TABS.contains(key) && !result.contains(key)) {
                    result.add(key);
                }
            }
        }
        for (String key : ALL_TABS) {
            if (!result.contains(key)) {
                result.add(key);
            }
        }
        normalizeSettingsPosition(result, getHiddenTabs());
        return result;
    }

    public static void normalizeSettingsPosition(List<String> list) {
        normalizeSettingsPosition(list, getHiddenTabs());
    }

    public static void normalizeSettingsPosition(List<String> list, Set<String> hidden) {
        int settingsIdx = list.indexOf(TAB_SETTINGS);
        if (settingsIdx < 0 || list.size() < 2) {
            return;
        }
        list.remove(settingsIdx);
        int lastVisibleIdx = -1;
        for (int i = list.size() - 1; i >= 0; i--) {
            String key = list.get(i);
            if (TAB_CHATS.equals(key) || !hidden.contains(key)) {
                lastVisibleIdx = i;
                break;
            }
        }
        int targetIdx = lastVisibleIdx >= 0 ? lastVisibleIdx : (list.size() - 1);
        list.add(targetIdx, TAB_SETTINGS);
    }

    public static void setOrderedAllTabs(List<String> ordered) {
        ArrayList<String> sanitized = new ArrayList<>(ALL_TABS.size());
        if (ordered != null) {
            for (String key : ordered) {
                if (ALL_TABS.contains(key) && !sanitized.contains(key)) {
                    sanitized.add(key);
                }
            }
        }
        for (String key : ALL_TABS) {
            if (!sanitized.contains(key)) {
                sanitized.add(key);
            }
        }
        normalizeSettingsPosition(sanitized, getHiddenTabs());
        NaConfig.INSTANCE.getMainTabsOrder().setConfigString(TextUtils.join(",", sanitized));
    }

    public static Set<String> getHiddenTabs() {
        String raw = NaConfig.INSTANCE.getMainTabsHidden().String();
        HashSet<String> hidden = new HashSet<>();
        if (!TextUtils.isEmpty(raw)) {
            for (String part : raw.split(",")) {
                String key = part.trim();
                if (ALL_TABS.contains(key) && !TAB_CHATS.equals(key)) {
                    hidden.add(key);
                }
            }
        }
        return hidden;
    }

    public static boolean isTabVisible(String key) {
        if (TAB_CHATS.equals(key)) {
            return true;
        }
        return ALL_TABS.contains(key) && !getHiddenTabs().contains(key);
    }

    public static void setTabVisible(String key, boolean visible) {
        if (TAB_CHATS.equals(key) || !ALL_TABS.contains(key)) {
            return;
        }
        Set<String> hidden = getHiddenTabs();
        if (visible) {
            hidden.remove(key);
        } else {
            hidden.add(key);
        }
        ArrayList<String> sorted = new ArrayList<>();
        for (String k : ALL_TABS) {
            if (hidden.contains(k)) {
                sorted.add(k);
            }
        }
        NaConfig.INSTANCE.getMainTabsHidden().setConfigString(TextUtils.join(",", sorted));
        NaConfig.INSTANCE.getMainTabsHideContacts().setConfigBool(hidden.contains(TAB_CONTACTS));
    }

    public static List<String> getVisibleTabs() {
        List<String> all = getOrderedAllTabs();
        Set<String> hidden = getHiddenTabs();
        ArrayList<String> visible = new ArrayList<>(all.size());
        for (String key : all) {
            if (TAB_CHATS.equals(key) || !hidden.contains(key)) {
                visible.add(key);
            }
        }
        if (visible.isEmpty()) {
            visible.add(TAB_CHATS);
        }
        return visible;
    }

    public static String getVisibleTabKeyAt(int position) {
        List<String> visible = getVisibleTabs();
        if (position < 0 || position >= visible.size()) {
            return TAB_CHATS;
        }
        return visible.get(position);
    }

    public static int getPositionForTab(String key) {
        return getVisibleTabs().indexOf(key);
    }

    public static String getTabsSignature() {
        return TextUtils.join(",", getVisibleTabs())
                + "|" + getDisplayMode()
                + "|" + isMainTabsHideTitleStyle();
    }

    public static boolean isContactsTabHidden() {
        return !isTabVisible(TAB_CONTACTS);
    }

    public static int getChatsPosition() {
        int pos = getPositionForTab(TAB_CHATS);
        return Math.max(pos, 0);
    }

    public static int getContactsPosition() {
        return getPositionForTab(TAB_CONTACTS);
    }

    public static int getCallsOrSettingsPosition() {
        int pos = getPositionForTab(TAB_SETTINGS);
        if (pos >= 0) return pos;
        return getPositionForTab(TAB_CALLS);
    }

    public static int getProfilePosition() {
        return getPositionForTab(TAB_PROFILE);
    }

    public static int getFragmentsCount() {
        return getVisibleTabs().size();
    }

    public static int getTabsViewWidth() {
        int count = getFragmentsCount();
        int perTabWidth = count >= 5 ? 68 : TAB_WIDTH;
        return perTabWidth * count + (getMainTabsMargin() + TAB_PADDING) * 2;
    }
}
