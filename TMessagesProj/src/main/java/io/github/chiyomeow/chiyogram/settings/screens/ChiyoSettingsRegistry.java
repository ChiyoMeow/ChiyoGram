package io.github.chiyomeow.chiyogram.settings.screens;

import io.github.chiyomeow.chiyogram.settings.screens.filters.RegexFiltersSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.history.AyuSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.history.SpySettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.privacy.GhostModeSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.privacy.PasscodeSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.privacy.SaveExclusionsSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;

/**
 * Registers static metadata descriptors for all modern ChiyoGram settings screens
 * into {@link SettingsSearchIndex} without instantiating any fragment.
 */
public final class ChiyoSettingsRegistry {

    private ChiyoSettingsRegistry() {
    }

    public static void registerAll() {
        SettingsSearchIndex.register(GeneralSettingsActivity.SEARCH_DESCRIPTOR);
        SettingsSearchIndex.register(ExperimentalSettingsActivity.SEARCH_DESCRIPTOR);
        SettingsSearchIndex.register(AppearanceSettingsActivity.SEARCH_DESCRIPTOR);
        SettingsSearchIndex.register(BottomBarSettingsActivity.SEARCH_DESCRIPTOR);
        SettingsSearchIndex.register(ChatSettingsActivity.SEARCH_DESCRIPTOR);
        SettingsSearchIndex.register(TranslatorSettingsActivity.SEARCH_DESCRIPTOR);
        SettingsSearchIndex.register(AboutSettingsActivity.SEARCH_DESCRIPTOR);
        SettingsSearchIndex.register(EmojiSettingsActivity.SEARCH_DESCRIPTOR);
        SettingsSearchIndex.register(RegexFiltersSettingsActivity.SEARCH_DESCRIPTOR);
        SettingsSearchIndex.register(GhostModeSettingsActivity.SEARCH_DESCRIPTOR);
        SettingsSearchIndex.register(SaveExclusionsSettingsActivity.SEARCH_DESCRIPTOR);
        SettingsSearchIndex.register(AyuSettingsActivity.SEARCH_DESCRIPTOR);
        SettingsSearchIndex.register(SpySettingsActivity.SEARCH_DESCRIPTOR);
        SettingsSearchIndex.register(PasscodeSettingsActivity.SEARCH_DESCRIPTOR);
    }
}
