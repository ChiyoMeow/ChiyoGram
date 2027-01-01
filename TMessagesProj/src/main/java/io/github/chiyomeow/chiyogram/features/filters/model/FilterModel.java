package io.github.chiyomeow.chiyogram.features.filters.model;

import androidx.annotation.Nullable;

import com.google.gson.annotations.Expose;

import java.util.ArrayList;
import java.util.regex.Pattern;

/**
 * Regex filter rule model. {@link #pattern} is explicitly {@code transient} so Gson 2.14+ on
 * JDK 21+ never attempts reflective access into {@code java.util.regex.Pattern#pattern}.
 */
public class FilterModel {

    @Expose
    public String regex;

    @Expose
    public boolean caseInsensitive;

    @Expose
    public boolean enabled = true;

    @Nullable
    public transient Pattern pattern;

    // Legacy fields preserved for one-way deserialization migration only.
    @Nullable
    public ArrayList<Long> enabledGroups;

    @Nullable
    public ArrayList<Long> disabledGroups;

    public FilterModel() {
    }

    public FilterModel(String regex, boolean caseInsensitive, boolean enabled) {
        this.regex = regex;
        this.caseInsensitive = caseInsensitive;
        this.enabled = enabled;
    }

    public void buildPattern() {
        if (regex == null) {
            pattern = null;
            return;
        }
        int flags = Pattern.MULTILINE;
        if (caseInsensitive) {
            flags |= Pattern.CASE_INSENSITIVE;
        }
        try {
            pattern = Pattern.compile(regex, flags);
        } catch (Exception e) {
            pattern = null;
        }
    }

    public boolean migrateFromLegacy(long dialogId) {
        if (enabledGroups == null && disabledGroups == null) {
            return false;
        }
        boolean defaultEnabled = enabledGroups != null && enabledGroups.contains(0L);
        if (defaultEnabled) {
            enabled = disabledGroups == null || !disabledGroups.contains(dialogId);
        } else {
            enabled = enabledGroups != null && enabledGroups.contains(dialogId);
        }
        enabledGroups = null;
        disabledGroups = null;
        return true;
    }
}
