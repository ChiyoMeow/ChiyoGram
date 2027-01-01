package io.github.chiyomeow.chiyogram.settings.base;

import androidx.annotation.Nullable;

/**
 * Unified deep-link navigation contract implemented by modern {@link BaseChiyoSettingsActivity}
 * screens so routers such as {@code SettingsHelper} can highlight rows and import setting values
 * without legacy base-class coupling.
 */
public interface SettingsNavigation {

    boolean hasRowKey(@Nullable String key);

    void scrollToRow(@Nullable String key, @Nullable Runnable unknown);

    void importToRow(@Nullable String key, @Nullable String value, @Nullable Runnable unknown);
}
