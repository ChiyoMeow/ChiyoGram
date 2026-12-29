package io.github.chiyomeow.chiyogram.settings.screens;

import static org.telegram.messenger.LocaleController.getString;

import android.os.Build;
import android.view.View;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;
import java.util.Arrays;

import io.github.chiyomeow.chiyogram.features.appearance.fonts.FontConfig;
import io.github.chiyomeow.chiyogram.features.experimental.ExperimentalConfig;
import io.github.chiyomeow.chiyogram.features.media.MediaConfig;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.SettingsDialogs;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;

/**
 * Modern {@code UniversalFragment}-based Experimental settings screen replacing legacy
 * {@code NekoExperimentalSettingsActivity}.
 */
public class ExperimentalSettingsActivity extends BaseChiyoSettingsActivity {

    public static final String SCREEN_KEY = "experimental";
    public static final int BASE_GUID = 11000;

    public static final String ROW_CUSTOM_AUDIO_BITRATE = "customGroupVoipAudioBitrate";
    public static final String ROW_SENSITIVE_DISABLE_FILTERING = "SensitiveDisableFiltering";

    private static final int ID_BACK_ANIMATION_STYLE = 1;
    private static final int ID_SPRING_ANIMATION_CROSSFADE = 2;
    private static final int ID_UNLIMITED_PINNED_DIALOGS = 3;
    private static final int ID_UNLIMITED_FAVED_STICKERS = 4;

    private static final int ID_UPLOAD_BOOST = 10;
    private static final int ID_ENHANCED_FILE_LOADER = 11;

    private static final int ID_AUDIO_ENHANCE = 20;
    private static final int ID_SEND_MP4_AS_VIDEO = 21;
    private static final int ID_ENHANCED_VIDEO_BITRATE = 22;
    private static final int ID_CUSTOM_AUDIO_BITRATE = 23;
    private static final int ID_PLAYER_DECODER = 24;

    private static final int ID_SHOW_RPC_ERROR = 30;
    private static final int ID_FORCE_FONT_WEIGHT_FALLBACK = 31;
    private static final int ID_DISABLE_CHOOSING_STICKER = 32;
    private static final int ID_SENSITIVE_DISABLE_FILTERING = 33;
    private static final int ID_PERFORMANCE_CLASS = 34;

    private static final int ID_DISABLE_STORIES = 40;
    private static final int ID_HIDE_STORIES_FROM_HEADER = 41;

    private static final int ID_ENABLE_PANGU_ON_SENDING = 50;

    private boolean sensitiveCanChange = false;
    private boolean sensitiveEnabled = false;

    /**
     * Preserves legacy {@code 11000 + defaultRowPosition} GUIDs for persisted
     * {@code settingsSearchRecent2} entries while gating conditional rows with {@code visibleWhen}.
     */
    public static final SettingsSearchIndex.ScreenDescriptor SEARCH_DESCRIPTOR =
            new SettingsSearchIndex.ScreenDescriptor(
                    SCREEN_KEY,
                    SettingsSearchIndex.aliases("e"),
                    BASE_GUID,
                    R.drawable.msg_fave,
                    R.string.Experimental,
                    Arrays.asList(
                            new SettingsSearchIndex.RowDescriptor(ExperimentalConfig.KEY_BACK_ANIMATION_STYLE, R.string.BackAnimationStyle, 1),
                            new SettingsSearchIndex.RowDescriptor(ExperimentalConfig.KEY_UNLIMITED_PINNED_DIALOGS, R.string.UnlimitedPinnedDialogs, 2),
                            new SettingsSearchIndex.RowDescriptor(ExperimentalConfig.KEY_UNLIMITED_FAVORED_STICKERS, R.string.UnlimitedFavoredStickers, 3),

                            new SettingsSearchIndex.RowDescriptor(ExperimentalConfig.KEY_UPLOAD_BOOST, R.string.uploadBoost, 6),
                            new SettingsSearchIndex.RowDescriptor(ExperimentalConfig.KEY_ENHANCED_FILE_LOADER, R.string.enhancedFileLoader, 7),

                            new SettingsSearchIndex.RowDescriptor(MediaConfig.NOISE_SUPPRESS_AND_VOICE_ENHANCE.getKey(), R.string.NoiseSuppressAndVoiceEnhance, 10),
                            new SettingsSearchIndex.RowDescriptor(ExperimentalConfig.KEY_SEND_MP4_DOCUMENT_AS_VIDEO, R.string.SendMp4DocumentAsVideo, 11),
                            new SettingsSearchIndex.RowDescriptor(ExperimentalConfig.KEY_ENHANCED_VIDEO_BITRATE, R.string.EnhancedVideoBitrate, 12),
                            new SettingsSearchIndex.RowDescriptor(ROW_CUSTOM_AUDIO_BITRATE, R.string.customGroupVoipAudioBitrate, 13),
                            new SettingsSearchIndex.RowDescriptor(ExperimentalConfig.KEY_VIDEO_PLAYER_DECODER, R.string.VideoPlayerDecoder, 14),

                            new SettingsSearchIndex.RowDescriptor(ExperimentalConfig.KEY_SHOW_RPC_ERROR, R.string.ShowRPCError, 17),
                            new SettingsSearchIndex.RowDescriptor(FontConfig.FORCE_FONT_WEIGHT_FALLBACK.getKey(), R.string.ForceFontWeightFallback, 18),
                            new SettingsSearchIndex.RowDescriptor(ExperimentalConfig.KEY_DISABLE_CHOOSING_STICKER, R.string.disableChoosingSticker, 19),
                            new SettingsSearchIndex.RowDescriptor(ROW_SENSITIVE_DISABLE_FILTERING, R.string.SensitiveDisableFiltering, 20),
                            new SettingsSearchIndex.RowDescriptor(ExperimentalConfig.KEY_PERFORMANCE_CLASS, R.string.PerformanceClass, 21),

                            new SettingsSearchIndex.RowDescriptor(ExperimentalConfig.KEY_DISABLE_STORIES, R.string.DisableStories, 24),
                            new SettingsSearchIndex.RowDescriptor(
                                    ExperimentalConfig.KEY_HIDE_STORIES_FROM_HEADER,
                                    R.string.HideStoriesFromHeader,
                                    25,
                                    () -> !ExperimentalConfig.DISABLE_STORIES.get(),
                                    ExperimentalConfig.KEY_DISABLE_STORIES
                            ),

                            new SettingsSearchIndex.RowDescriptor(ExperimentalConfig.KEY_ENABLE_PANGU_ON_SENDING, R.string.EnablePanguOnSending, 28),

                            // Conditional row (hidden when BackAnimationStyle != SPRING)
                            new SettingsSearchIndex.RowDescriptor(
                                    ExperimentalConfig.KEY_SPRING_ANIMATION_CROSSFADE,
                                    R.string.SpringAnimationCrossfade,
                                    50,
                                    () -> ExperimentalConfig.BACK_ANIMATION_STYLE.get() == ExperimentalConfig.BACK_ANIMATION_SPRING,
                                    ExperimentalConfig.KEY_BACK_ANIMATION_STYLE
                            )
                    ),
                    ExperimentalSettingsActivity::new
            );

    @Nullable
    public static String mapLegacyRowIndex(int legacyIndex) {
        return SEARCH_DESCRIPTOR.findRowKeyByGuidOffset(legacyIndex);
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.Experimental);
    }

    @Override
    protected String getSettingsPrefix() {
        return SCREEN_KEY;
    }

    @Nullable
    @Override
    protected String resolveLegacyRowIndex(int legacyIndex) {
        return mapLegacyRowIndex(legacyIndex);
    }

    @Nullable
    @Override
    protected String resolveHiddenRowFallback(String rowKey) {
        SettingsSearchIndex.RowDescriptor desc = SEARCH_DESCRIPTOR.findRowByKey(rowKey);
        return desc != null ? desc.fallbackRowKey : null;
    }

    @Override
    public void onResume() {
        super.onResume();
        checkSensitive();
    }

    @Override
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        // General
        items.add(SettingsItems.header(getString(R.string.General)));
        CharSequence[] backAnimationOptions = getBackAnimationOptions();
        int backStyle = clampIndex(ExperimentalConfig.BACK_ANIMATION_STYLE.get(), backAnimationOptions.length);
        addRow(items,
                SettingsItems.select(ID_BACK_ANIMATION_STYLE, getString(R.string.BackAnimationStyle), backAnimationOptions[backStyle]),
                ExperimentalConfig.KEY_BACK_ANIMATION_STYLE,
                ExperimentalConfig.BACK_ANIMATION_STYLE);
        if (ExperimentalConfig.BACK_ANIMATION_STYLE.get() == ExperimentalConfig.BACK_ANIMATION_SPRING) {
            addRow(items,
                    SettingsItems.toggle(
                            ID_SPRING_ANIMATION_CROSSFADE,
                            getString(R.string.SpringAnimationCrossfade),
                            ExperimentalConfig.SPRING_ANIMATION_CROSSFADE.get()
                    ),
                    ExperimentalConfig.KEY_SPRING_ANIMATION_CROSSFADE,
                    ExperimentalConfig.SPRING_ANIMATION_CROSSFADE);
        }
        addRow(items,
                SettingsItems.toggleWithSubtitle(
                        ID_UNLIMITED_PINNED_DIALOGS,
                        getString(R.string.UnlimitedPinnedDialogs),
                        getString(R.string.UnlimitedPinnedDialogsAbout),
                        ExperimentalConfig.UNLIMITED_PINNED_DIALOGS.get()
                ),
                ExperimentalConfig.KEY_UNLIMITED_PINNED_DIALOGS,
                ExperimentalConfig.UNLIMITED_PINNED_DIALOGS);
        addRow(items,
                SettingsItems.toggleWithSubtitle(
                        ID_UNLIMITED_FAVED_STICKERS,
                        getString(R.string.UnlimitedFavoredStickers),
                        getString(R.string.UnlimitedFavoredStickersAbout),
                        ExperimentalConfig.UNLIMITED_FAVORED_STICKERS.get()
                ),
                ExperimentalConfig.KEY_UNLIMITED_FAVORED_STICKERS,
                ExperimentalConfig.UNLIMITED_FAVORED_STICKERS);
        items.add(SettingsItems.shadow(null));

        // Connection
        items.add(SettingsItems.header(getString(R.string.Connection)));
        addRow(items,
                SettingsItems.toggle(ID_UPLOAD_BOOST, getString(R.string.uploadBoost), ExperimentalConfig.UPLOAD_BOOST.get()),
                ExperimentalConfig.KEY_UPLOAD_BOOST,
                ExperimentalConfig.UPLOAD_BOOST);
        addRow(items,
                SettingsItems.toggle(ID_ENHANCED_FILE_LOADER, getString(R.string.enhancedFileLoader), ExperimentalConfig.ENHANCED_FILE_LOADER.get()),
                ExperimentalConfig.KEY_ENHANCED_FILE_LOADER,
                ExperimentalConfig.ENHANCED_FILE_LOADER);
        items.add(SettingsItems.shadow(null));

        // Media
        items.add(SettingsItems.header(getString(R.string.MediaSettings)));
        addRow(items,
                SettingsItems.toggle(
                        ID_AUDIO_ENHANCE,
                        getString(R.string.NoiseSuppressAndVoiceEnhance),
                        MediaConfig.NOISE_SUPPRESS_AND_VOICE_ENHANCE.get()
                ),
                MediaConfig.NOISE_SUPPRESS_AND_VOICE_ENHANCE.getKey(),
                MediaConfig.NOISE_SUPPRESS_AND_VOICE_ENHANCE);
        addRow(items,
                SettingsItems.toggle(
                        ID_SEND_MP4_AS_VIDEO,
                        getString(R.string.SendMp4DocumentAsVideo),
                        ExperimentalConfig.SEND_MP4_DOCUMENT_AS_VIDEO.get()
                ),
                ExperimentalConfig.KEY_SEND_MP4_DOCUMENT_AS_VIDEO,
                ExperimentalConfig.SEND_MP4_DOCUMENT_AS_VIDEO);
        addRow(items,
                SettingsItems.toggle(
                        ID_ENHANCED_VIDEO_BITRATE,
                        getString(R.string.EnhancedVideoBitrate),
                        ExperimentalConfig.ENHANCED_VIDEO_BITRATE.get()
                ),
                ExperimentalConfig.KEY_ENHANCED_VIDEO_BITRATE,
                ExperimentalConfig.ENHANCED_VIDEO_BITRATE);
        addRow(items,
                SettingsItems.select(
                        ID_CUSTOM_AUDIO_BITRATE,
                        getString(R.string.customGroupVoipAudioBitrate),
                        formatAudioBitrate(ExperimentalConfig.CUSTOM_AUDIO_BITRATE.get())
                ),
                ROW_CUSTOM_AUDIO_BITRATE,
                ExperimentalConfig.CUSTOM_AUDIO_BITRATE);
        CharSequence[] decoderOptions = getPlayerDecoderOptions();
        int decoderIndex = clampIndex(ExperimentalConfig.VIDEO_PLAYER_DECODER.get(), decoderOptions.length);
        addRow(items,
                SettingsItems.select(ID_PLAYER_DECODER, getString(R.string.VideoPlayerDecoder), decoderOptions[decoderIndex]),
                ExperimentalConfig.KEY_VIDEO_PLAYER_DECODER,
                ExperimentalConfig.VIDEO_PLAYER_DECODER);
        items.add(SettingsItems.shadow(null));

        // N-Config
        items.add(SettingsItems.header(getString(R.string.N_Config)));
        addRow(items,
                SettingsItems.toggle(ID_SHOW_RPC_ERROR, getString(R.string.ShowRPCError), ExperimentalConfig.SHOW_RPC_ERROR.get()),
                ExperimentalConfig.KEY_SHOW_RPC_ERROR,
                ExperimentalConfig.SHOW_RPC_ERROR);
        addRow(items,
                SettingsItems.toggle(
                        ID_FORCE_FONT_WEIGHT_FALLBACK,
                        getString(R.string.ForceFontWeightFallback),
                        FontConfig.FORCE_FONT_WEIGHT_FALLBACK.get()
                ).setEnabled(FontConfig.USE_SYSTEM_TYPEFACE.get()),
                FontConfig.FORCE_FONT_WEIGHT_FALLBACK.getKey(),
                FontConfig.FORCE_FONT_WEIGHT_FALLBACK);
        addRow(items,
                SettingsItems.toggle(
                        ID_DISABLE_CHOOSING_STICKER,
                        getString(R.string.disableChoosingSticker),
                        ExperimentalConfig.DISABLE_CHOOSING_STICKER.get()
                ),
                ExperimentalConfig.KEY_DISABLE_CHOOSING_STICKER,
                ExperimentalConfig.DISABLE_CHOOSING_STICKER);
        addRow(items,
                SettingsItems.toggleWithSubtitle(
                        ID_SENSITIVE_DISABLE_FILTERING,
                        getString(R.string.SensitiveDisableFiltering),
                        getString(R.string.SensitiveAbout),
                        sensitiveEnabled
                ).setEnabled(sensitiveCanChange),
                ROW_SENSITIVE_DISABLE_FILTERING,
                null);
        CharSequence[] perfOptions = getPerformanceClassOptions();
        int perfIndex = clampIndex(ExperimentalConfig.PERFORMANCE_CLASS.get(), perfOptions.length);
        addRow(items,
                SettingsItems.select(ID_PERFORMANCE_CLASS, getString(R.string.PerformanceClass), perfOptions[perfIndex]),
                ExperimentalConfig.KEY_PERFORMANCE_CLASS,
                ExperimentalConfig.PERFORMANCE_CLASS);
        items.add(SettingsItems.shadow(null));

        // Story
        items.add(SettingsItems.header(getString(R.string.Story)));
        addRow(items,
                SettingsItems.toggle(ID_DISABLE_STORIES, getString(R.string.DisableStories), ExperimentalConfig.DISABLE_STORIES.get()),
                ExperimentalConfig.KEY_DISABLE_STORIES,
                ExperimentalConfig.DISABLE_STORIES);
        if (!ExperimentalConfig.DISABLE_STORIES.get()) {
            addRow(items,
                    SettingsItems.toggle(
                            ID_HIDE_STORIES_FROM_HEADER,
                            getString(R.string.HideStoriesFromHeader),
                            ExperimentalConfig.HIDE_STORIES_FROM_HEADER.get()
                    ),
                    ExperimentalConfig.KEY_HIDE_STORIES_FROM_HEADER,
                    ExperimentalConfig.HIDE_STORIES_FROM_HEADER);
        }
        items.add(SettingsItems.shadow(null));

        // Pangu
        items.add(SettingsItems.header(getString(R.string.Pangu)));
        addRow(items,
                SettingsItems.toggleWithSubtitle(
                        ID_ENABLE_PANGU_ON_SENDING,
                        getString(R.string.EnablePanguOnSending),
                        getString(R.string.PanguInfo),
                        ExperimentalConfig.ENABLE_PANGU_ON_SENDING.get()
                ),
                ExperimentalConfig.KEY_ENABLE_PANGU_ON_SENDING,
                ExperimentalConfig.ENABLE_PANGU_ON_SENDING);
        items.add(SettingsItems.shadow(null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        switch (item.id) {
            case ID_BACK_ANIMATION_STYLE: {
                CharSequence[] options = getBackAnimationOptions();
                SettingsDialogs.showPopupSelector(view, options, clampIndex(ExperimentalConfig.BACK_ANIMATION_STYLE.get(), options.length), which -> {
                    ExperimentalConfig.BACK_ANIMATION_STYLE.set(which);
                    updateItems(true);
                    showRestartBulletin();
                });
                break;
            }
            case ID_SPRING_ANIMATION_CROSSFADE:
                ExperimentalConfig.SPRING_ANIMATION_CROSSFADE.toggle();
                updateItems(true);
                showRestartBulletin();
                break;
            case ID_UNLIMITED_PINNED_DIALOGS:
                ExperimentalConfig.UNLIMITED_PINNED_DIALOGS.toggle();
                updateItems(true);
                break;
            case ID_UNLIMITED_FAVED_STICKERS:
                ExperimentalConfig.UNLIMITED_FAVORED_STICKERS.toggle();
                updateItems(true);
                break;
            case ID_UPLOAD_BOOST:
                ExperimentalConfig.UPLOAD_BOOST.toggle();
                updateItems(true);
                break;
            case ID_ENHANCED_FILE_LOADER:
                ExperimentalConfig.ENHANCED_FILE_LOADER.toggle();
                updateItems(true);
                break;
            case ID_AUDIO_ENHANCE:
                MediaConfig.NOISE_SUPPRESS_AND_VOICE_ENHANCE.toggle();
                updateItems(true);
                break;
            case ID_SEND_MP4_AS_VIDEO:
                ExperimentalConfig.SEND_MP4_DOCUMENT_AS_VIDEO.toggle();
                updateItems(true);
                break;
            case ID_ENHANCED_VIDEO_BITRATE:
                ExperimentalConfig.ENHANCED_VIDEO_BITRATE.toggle();
                updateItems(true);
                break;
            case ID_CUSTOM_AUDIO_BITRATE: {
                CharSequence[] options = getAudioBitrateLabels();
                int selected = indexOfAudioBitrate(ExperimentalConfig.CUSTOM_AUDIO_BITRATE.get());
                SettingsDialogs.showPopupSelector(view, options, selected, which -> {
                    if (which >= 0 && which < ExperimentalConfig.AUDIO_BITRATE_OPTIONS.length) {
                        ExperimentalConfig.CUSTOM_AUDIO_BITRATE.set(ExperimentalConfig.AUDIO_BITRATE_OPTIONS[which]);
                        updateItems(true);
                    }
                });
                break;
            }
            case ID_PLAYER_DECODER: {
                CharSequence[] options = getPlayerDecoderOptions();
                SettingsDialogs.showPopupSelector(view, options, clampIndex(ExperimentalConfig.VIDEO_PLAYER_DECODER.get(), options.length), which -> {
                    ExperimentalConfig.VIDEO_PLAYER_DECODER.set(which);
                    updateItems(true);
                    showRestartBulletin();
                });
                break;
            }
            case ID_SHOW_RPC_ERROR:
                ExperimentalConfig.SHOW_RPC_ERROR.toggle();
                updateItems(true);
                break;
            case ID_FORCE_FONT_WEIGHT_FALLBACK:
                if (!FontConfig.USE_SYSTEM_TYPEFACE.get()) {
                    return;
                }
                FontConfig.FORCE_FONT_WEIGHT_FALLBACK.toggle();
                updateItems(true);
                showRestartBulletin();
                break;
            case ID_DISABLE_CHOOSING_STICKER:
                ExperimentalConfig.DISABLE_CHOOSING_STICKER.toggle();
                updateItems(true);
                break;
            case ID_SENSITIVE_DISABLE_FILTERING:
                toggleSensitiveFiltering();
                break;
            case ID_PERFORMANCE_CLASS: {
                CharSequence[] options = getPerformanceClassOptions();
                SettingsDialogs.showPopupSelector(view, options, clampIndex(ExperimentalConfig.PERFORMANCE_CLASS.get(), options.length), which -> {
                    ExperimentalConfig.PERFORMANCE_CLASS.set(which);
                    updateItems(true);
                    showRestartBulletin();
                });
                break;
            }
            case ID_DISABLE_STORIES:
                ExperimentalConfig.DISABLE_STORIES.toggle();
                updateItems(true);
                showRestartBulletin();
                break;
            case ID_HIDE_STORIES_FROM_HEADER:
                ExperimentalConfig.HIDE_STORIES_FROM_HEADER.toggle();
                updateItems(true);
                showRestartBulletin();
                break;
            case ID_ENABLE_PANGU_ON_SENDING:
                ExperimentalConfig.ENABLE_PANGU_ON_SENDING.toggle();
                updateItems(true);
                break;
            default:
                break;
        }
    }

    @Override
    protected void onConfigImported(String rowKey, Object value) {
        if (ExperimentalConfig.KEY_DISABLE_STORIES.equals(rowKey)
                || ExperimentalConfig.KEY_BACK_ANIMATION_STYLE.equals(rowKey)
                || ExperimentalConfig.KEY_SPRING_ANIMATION_CROSSFADE.equals(rowKey)
                || ExperimentalConfig.KEY_PERFORMANCE_CLASS.equals(rowKey)
                || ExperimentalConfig.KEY_VIDEO_PLAYER_DECODER.equals(rowKey)
                || FontConfig.FORCE_FONT_WEIGHT_FALLBACK.getKey().equals(rowKey)
                || ExperimentalConfig.KEY_HIDE_STORIES_FROM_HEADER.equals(rowKey)) {
            showRestartBulletin();
        }
    }

    private void checkSensitive() {
        TL_account.getContentSettings req = new TL_account.getContentSettings();
        getConnectionsManager().sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (error == null && response instanceof TL_account.contentSettings settings) {
                sensitiveEnabled = settings.sensitive_enabled;
                sensitiveCanChange = settings.sensitive_can_change;
                updateItems(true);
            } else if (error != null) {
                AlertsCreator.processError(currentAccount, error, this, req);
            }
        }));
    }

    private void toggleSensitiveFiltering() {
        if (!sensitiveCanChange || getParentActivity() == null) {
            return;
        }
        final boolean targetEnabled = !sensitiveEnabled;
        TL_account.setContentSettings req = new TL_account.setContentSettings();
        req.sensitive_enabled = targetEnabled;
        AlertDialog progressDialog = new AlertDialog(getParentActivity(), 3);
        progressDialog.show();
        getConnectionsManager().sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            progressDialog.dismiss();
            if (error == null) {
                if (response instanceof TLRPC.TL_boolTrue) {
                    sensitiveEnabled = targetEnabled;
                    updateItems(true);
                }
            } else {
                AlertsCreator.processError(currentAccount, error, this, req);
            }
        }));
    }

    private static CharSequence[] getBackAnimationOptions() {
        if (Build.VERSION.SDK_INT >= 34) {
            return new CharSequence[]{
                    getString(R.string.BackAnimationClassic),
                    getString(R.string.BackAnimationSpring),
                    getString(R.string.BackAnimationPredictive)
            };
        }
        return new CharSequence[]{
                getString(R.string.BackAnimationClassic),
                getString(R.string.BackAnimationSpring)
        };
    }

    private static CharSequence[] getPlayerDecoderOptions() {
        return new CharSequence[]{
                getString(R.string.VideoPlayerDecoderHardware),
                getString(R.string.VideoPlayerDecoderPreferHW),
                getString(R.string.VideoPlayerDecoderPreferSW)
        };
    }

    private static CharSequence[] getPerformanceClassOptions() {
        return new CharSequence[]{
                getString(R.string.QualityAuto) + " [" + SharedConfig.getPerformanceClassName(SharedConfig.measureDevicePerformanceClass()) + "]",
                getString(R.string.PerformanceClassHigh),
                getString(R.string.PerformanceClassAverage),
                getString(R.string.PerformanceClassLow)
        };
    }

    private static CharSequence[] getAudioBitrateLabels() {
        return new CharSequence[]{
                "32 (" + getString(R.string.Default) + ")",
                "64",
                "128",
                "192",
                "256",
                "320"
        };
    }

    private static String formatAudioBitrate(int bitrate) {
        String value = bitrate + "kbps";
        if (bitrate == 32) {
            value += " (" + getString(R.string.Default) + ")";
        }
        return value;
    }

    private static int indexOfAudioBitrate(int bitrate) {
        for (int i = 0; i < ExperimentalConfig.AUDIO_BITRATE_OPTIONS.length; i++) {
            if (ExperimentalConfig.AUDIO_BITRATE_OPTIONS[i] == bitrate) {
                return i;
            }
        }
        return 0;
    }

    private static int clampIndex(int value, int length) {
        if (value < 0 || value >= length) {
            return 0;
        }
        return value;
    }
}
