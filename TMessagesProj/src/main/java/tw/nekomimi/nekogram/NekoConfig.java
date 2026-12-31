package tw.nekomimi.nekogram;

import static tw.nekomimi.nekogram.config.ConfigItem.configTypeBool;
import static tw.nekomimi.nekogram.config.ConfigItem.configTypeFloat;
import static tw.nekomimi.nekogram.config.ConfigItem.configTypeInt;
import static tw.nekomimi.nekogram.config.ConfigItem.configTypeLong;
import static tw.nekomimi.nekogram.config.ConfigItem.configTypeMapIntInt;
import static tw.nekomimi.nekogram.config.ConfigItem.configTypeSetInt;
import static tw.nekomimi.nekogram.config.ConfigItem.configTypeString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import android.util.Pair;

import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostModeController;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.UserConfig;

import java.io.ByteArrayInputStream;
import java.io.ObjectInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.chiyomeow.chiyogram.core.network.NetworkConfig;
import io.github.chiyomeow.chiyogram.features.appearance.AppearanceConfig;
import io.github.chiyomeow.chiyogram.features.appearance.dialogs.DialogAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.appearance.fonts.FontConfig;
import io.github.chiyomeow.chiyogram.features.appearance.emoji.EmojiConfig;
import io.github.chiyomeow.chiyogram.features.appearance.peer.LocalPeerAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.appearance.theme.ThemeConfig;
import io.github.chiyomeow.chiyogram.features.experimental.ExperimentalConfig;
import io.github.chiyomeow.chiyogram.features.filters.FilterConfig;
import io.github.chiyomeow.chiyogram.features.general.GeneralConfig;
import io.github.chiyomeow.chiyogram.features.media.MediaConfig;
import io.github.chiyomeow.chiyogram.features.media.download.DownloadFilterPolicy;
import io.github.chiyomeow.chiyogram.features.messages.ChatBehaviorConfig;
import io.github.chiyomeow.chiyogram.features.messages.ChatInteractionConfig;
import io.github.chiyomeow.chiyogram.features.messages.MessageBehaviorConfig;
import io.github.chiyomeow.chiyogram.features.messages.menus.ChatMenuConfig;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostConfig;
import io.github.chiyomeow.chiyogram.features.stickers.StickerDisplayConfig;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;

import tw.nekomimi.nekogram.config.ConfigItem;
import tw.nekomimi.nekogram.config.LegacyConfigItemAdapter;

@SuppressLint("ApplySharedPref")
@SuppressWarnings("unused")
public class NekoConfig {

    public static final int TABLET_AUTO = 0;
    public static final int TABLET_ENABLE = 1;

    public static final int DIALOG_FILTER_EXCLUDE_NONE = 0;
    public static final int DIALOG_FILTER_EXCLUDE_MUTED = 1;
    public static final int DIALOG_FILTER_EXCLUDE_ALL = 2;

    public static final int MARKDOWN_PARSER_TELEGRAM = 0;
    public static final int MARKDOWN_PARSER_NEKO = 1;

    public static final int DRAWER_BACKGROUND_DEFAULT = 0;
    public static final int DRAWER_BACKGROUND_AVATAR = 1;
    public static final int DRAWER_BACKGROUND_BIG_AVATAR = 2;
    public static final int DRAWER_BACKGROUND_WALLPAPER = 3;

    public static final int DNS_TYPE_DEFAULT = 0;
    public static final int DNS_TYPE_NAX = 1;
    public static final int DNS_TYPE_SYSTEM = 2;
    public static final int DNS_TYPE_CUSTOM_DOH = 3;

    public static final int ID_TYPE_HIDDEN = 0;
    public static final int ID_TYPE_API = 1;
    public static final int ID_TYPE_BOT_API = 2;

    private static SharedPreferences preferences;

    public static SharedPreferences getPreferences() {
        if (preferences == null) {
            preferences = ApplicationLoader.applicationContext.getSharedPreferences("nkmrcfg", Context.MODE_PRIVATE);
        }
        return preferences;
    }

    public static final Object sync = new Object();

    private static boolean configLoaded = false;
    private static final ArrayList<ConfigItem> configs = new ArrayList<>();

    // Configs
    public static ConfigItem unreadBadgeOnBackButton = addConfig(LegacyConfigItemAdapter.forBoolean(ChatBehaviorConfig.UNREAD_BADGE_ON_BACK_BUTTON));
    public static ConfigItem useCustomEmoji = addConfig("useCustomEmoji", configTypeBool, false);
    public static ConfigItem repeatConfirm = addConfig(LegacyConfigItemAdapter.forBoolean(ChatInteractionConfig.REPEAT_CONFIRM));
    public static ConfigItem disableInstantCamera = addConfig(LegacyConfigItemAdapter.forBoolean(MediaConfig.DISABLE_INSTANT_CAMERA));
    public static ConfigItem showSeconds = addConfig(LegacyConfigItemAdapter.forBoolean(ChatBehaviorConfig.SHOW_SECONDS));

    // From NekoConfig
    public static ConfigItem useIPv6 = addConfig(LegacyConfigItemAdapter.forBoolean(NetworkConfig.USE_IPV6));
    public static ConfigItem hidePhone = addConfig(LegacyConfigItemAdapter.forBoolean(GeneralConfig.HIDE_PHONE));
    public static ConfigItem ignoreBlocked = addConfig(LegacyConfigItemAdapter.forBoolean(FilterConfig.IGNORE_BLOCKED));
    public static ConfigItem tabletMode = addConfig(LegacyConfigItemAdapter.forInt(ThemeConfig.TABLET_MODE));

    public static ConfigItem typeface = addConfig(LegacyConfigItemAdapter.forBoolean(FontConfig.USE_SYSTEM_TYPEFACE));
    public static ConfigItem forceFontWeightFallback = addConfig(LegacyConfigItemAdapter.forBoolean(FontConfig.FORCE_FONT_WEIGHT_FALLBACK));
    public static ConfigItem nameOrder = addConfig(LegacyConfigItemAdapter.forInt(GeneralConfig.NAME_ORDER));
    public static ConfigItem mapPreviewProvider = addConfig(LegacyConfigItemAdapter.forInt(GeneralConfig.MAP_PREVIEW_PROVIDER));
    public static ConfigItem showAddToSavedMessages = addConfig(LegacyConfigItemAdapter.forBoolean(ChatMenuConfig.SHOW_ADD_TO_SAVED_MESSAGES));
    public static ConfigItem showReport = addConfig(LegacyConfigItemAdapter.forBoolean(ChatMenuConfig.SHOW_REPORT));
    public static ConfigItem showViewHistory = addConfig(LegacyConfigItemAdapter.forBoolean(ChatMenuConfig.SHOW_VIEW_HISTORY));
    public static ConfigItem showAdminActions = addConfig(LegacyConfigItemAdapter.forBoolean(ChatMenuConfig.SHOW_ADMIN_ACTIONS));
    public static ConfigItem showChangePermissions = addConfig(LegacyConfigItemAdapter.forBoolean(ChatMenuConfig.SHOW_CHANGE_PERMISSIONS));
    public static ConfigItem showDeleteDownloadedFile = addConfig(LegacyConfigItemAdapter.forBoolean(ChatMenuConfig.SHOW_DELETE_DOWNLOADED_FILE));
    public static ConfigItem showMessageDetails = addConfig(LegacyConfigItemAdapter.forBoolean(ChatMenuConfig.SHOW_MESSAGE_DETAILS));
    public static ConfigItem showTranslate = addConfig(LegacyConfigItemAdapter.forBoolean(ChatMenuConfig.SHOW_TRANSLATE));
    public static ConfigItem showRepeat = addConfig(LegacyConfigItemAdapter.forBoolean(ChatMenuConfig.SHOW_REPEAT));
    public static ConfigItem showShareMessages = addConfig(LegacyConfigItemAdapter.forBoolean(ChatMenuConfig.SHOW_SHARE_MESSAGES));
    public static ConfigItem showMessageHide = addConfig(LegacyConfigItemAdapter.forBoolean(ChatMenuConfig.SHOW_MESSAGE_HIDE));

    public static ConfigItem actionBarDecoration = addConfig(LegacyConfigItemAdapter.forInt(DialogAppearanceConfig.ACTION_BAR_DECORATION));
    public static ConfigItem stickerSize = addConfig(LegacyConfigItemAdapter.forFloat(StickerDisplayConfig.STICKER_SIZE));
    public static ConfigItem unlimitedFavedStickers = addConfig(LegacyConfigItemAdapter.forBoolean(ExperimentalConfig.UNLIMITED_FAVORED_STICKERS));
    public static ConfigItem unlimitedPinnedDialogs = addConfig(LegacyConfigItemAdapter.forBoolean(ExperimentalConfig.UNLIMITED_PINNED_DIALOGS));
    public static ConfigItem openArchiveOnPull = addConfig(LegacyConfigItemAdapter.forBoolean(DialogAppearanceConfig.OPEN_ARCHIVE_ON_PULL));
    public static ConfigItem hideKeyboardOnChatScroll = addConfig(LegacyConfigItemAdapter.forBoolean(ChatInteractionConfig.HIDE_KEYBOARD_ON_CHAT_SCROLL));
    public static ConfigItem useSystemEmoji = addConfig(LegacyConfigItemAdapter.forBoolean(EmojiConfig.USE_SYSTEM_EMOJI));
    public static ConfigItem rearVideoMessages = addConfig("RearVideoMessages", configTypeBool, false);
    public static ConfigItem hideAllTab = addConfig(LegacyConfigItemAdapter.forBoolean(DialogAppearanceConfig.HIDE_ALL_TAB));

    public static ConfigItem sortByUnread = addConfig("sort_by_unread", configTypeBool, false);
    public static ConfigItem sortByUnmuted = addConfig("sort_by_unmuted", configTypeBool, true);
    public static ConfigItem sortByUser = addConfig("sort_by_user", configTypeBool, true);
    public static ConfigItem sortByContacts = addConfig("sort_by_contacts", configTypeBool, true);

    public static ConfigItem disableSystemAccount = addConfig(LegacyConfigItemAdapter.forBoolean(GeneralConfig.DISABLE_SYSTEM_ACCOUNT));
    public static ConfigItem skipOpenLinkConfirm = addConfig(LegacyConfigItemAdapter.forBoolean(ChatInteractionConfig.SKIP_OPEN_LINK_CONFIRM));

    public static ConfigItem showIdAndDc = addConfig("ShowIdAndDc", configTypeBool, true);

    public static ConfigItem cachePath = addConfig(LegacyConfigItemAdapter.forString(GeneralConfig.CACHE_PATH));
    public static ConfigItem customSavePath = addConfig(LegacyConfigItemAdapter.forString(GeneralConfig.CUSTOM_SAVE_PATH));

    public static ConfigItem translationProvider = addConfig(LegacyConfigItemAdapter.forInt(TranslatorConfig.TRANSLATION_PROVIDER));
    public static ConfigItem translateToLang = addConfig(LegacyConfigItemAdapter.forString(TranslatorConfig.TRANSLATE_TO_LANG));
    public static ConfigItem translateInputLang = addConfig(LegacyConfigItemAdapter.forString(TranslatorConfig.TRANSLATE_INPUT_LANG));
    public static ConfigItem googleCloudTranslateKey = addConfig(LegacyConfigItemAdapter.forString(TranslatorConfig.GOOGLE_CLOUD_TRANSLATE_KEY));

    public static ConfigItem disableNotificationBubbles = addConfig(LegacyConfigItemAdapter.forBoolean(GeneralConfig.DISABLE_NOTIFICATION_BUBBLES));

    public static ConfigItem tabsTitleType = addConfig(LegacyConfigItemAdapter.forInt(DialogAppearanceConfig.TAB_TITLE_TYPE));
    public static ConfigItem confirmAVMessage = addConfig(LegacyConfigItemAdapter.forBoolean(ChatInteractionConfig.CONFIRM_AV_MESSAGE));
    public static ConfigItem askBeforeCall = addConfig(LegacyConfigItemAdapter.forBoolean(ChatInteractionConfig.ASK_BEFORE_CALLING));
    public static ConfigItem disableNumberRounding = addConfig(LegacyConfigItemAdapter.forBoolean(GeneralConfig.DISABLE_NUMBER_ROUNDING));

    public static ConfigItem dnsType = addConfig(LegacyConfigItemAdapter.forInt(NetworkConfig.DNS_TYPE));
    public static ConfigItem customDoH = addConfig(LegacyConfigItemAdapter.forString(NetworkConfig.CUSTOM_DOH));

    public static ConfigItem mediaPreview = addConfig(LegacyConfigItemAdapter.forBoolean(DialogAppearanceConfig.MEDIA_PREVIEW));

    public static ConfigItem disableVibration = addConfig(LegacyConfigItemAdapter.forBoolean(ChatInteractionConfig.DISABLE_VIBRATION));
    public static ConfigItem autoPauseVideo = addConfig(LegacyConfigItemAdapter.forBoolean(MediaConfig.AUTO_PAUSE_VIDEO));
    public static ConfigItem disableProximityEvents = addConfig(LegacyConfigItemAdapter.forBoolean(ChatInteractionConfig.DISABLE_PROXIMITY_EVENTS));

    public static ConfigItem ignoreContentRestrictions = addConfig(LegacyConfigItemAdapter.forBoolean(MessageBehaviorConfig.IGNORE_CONTENT_RESTRICTIONS));
    public static ConfigItem useChatAttachMediaMenu = addConfig(LegacyConfigItemAdapter.forBoolean(ChatBehaviorConfig.USE_CHAT_ATTACH_ENTER_MENU));
    public static ConfigItem disableLinkPreviewByDefault = addConfig(LegacyConfigItemAdapter.forBoolean(ChatBehaviorConfig.DISABLE_LINK_PREVIEW_BY_DEFAULT));
    public static ConfigItem sendCommentAfterForward = addConfig(LegacyConfigItemAdapter.forBoolean(ChatBehaviorConfig.SEND_COMMENT_AFTER_FORWARD));
    public static ConfigItem disableTrending = addConfig(LegacyConfigItemAdapter.forBoolean(ChatBehaviorConfig.DISABLE_TRENDING));
    public static ConfigItem dontSendGreetingSticker = addConfig(LegacyConfigItemAdapter.forBoolean(StickerDisplayConfig.DONT_SEND_GREETING_STICKER));
    public static ConfigItem hideTimeForSticker = addConfig(LegacyConfigItemAdapter.forBoolean(StickerDisplayConfig.HIDE_TIME_FOR_STICKER));
    public static ConfigItem takeGIFasVideo = addConfig(LegacyConfigItemAdapter.forBoolean(MediaConfig.TAKE_GIF_AS_VIDEO));
    public static ConfigItem maxRecentStickerCount = addConfig(LegacyConfigItemAdapter.forInt(StickerDisplayConfig.MAX_RECENT_STICKER_COUNT));
    public static ConfigItem disableSwipeToNext = addConfig(LegacyConfigItemAdapter.forBoolean(MessageBehaviorConfig.DISABLE_SWIPE_TO_NEXT_CHANNEL));
    public static ConfigItem disableSwipeToNextTopic = addConfig(LegacyConfigItemAdapter.forBoolean(MessageBehaviorConfig.DISABLE_SWIPE_TO_NEXT_TOPIC));
    public static ConfigItem disableChoosingSticker = addConfig(LegacyConfigItemAdapter.forBoolean(ExperimentalConfig.DISABLE_CHOOSING_STICKER));
    public static ConfigItem hideGroupSticker = addConfig(LegacyConfigItemAdapter.forBoolean(StickerDisplayConfig.HIDE_GROUP_STICKER));
    public static ConfigItem rememberAllBackMessages = addConfig(LegacyConfigItemAdapter.forBoolean(ChatInteractionConfig.REMEMBER_ALL_BACK_MESSAGES));
    public static ConfigItem hideSendAsChannel = addConfig(LegacyConfigItemAdapter.forBoolean(ChatInteractionConfig.HIDE_SEND_AS_CHANNEL));
    public static ConfigItem showSpoilersDirectly = addConfig(LegacyConfigItemAdapter.forBoolean(MediaConfig.SHOW_SPOILERS_DIRECTLY));

    public static ConfigItem disableAutoDownloadingWin32Executable = addConfig(LegacyConfigItemAdapter.forBoolean(DownloadFilterPolicy.DISABLE_AUTO_DOWNLOAD_WIN32_EXECUTABLE));
    public static ConfigItem disableAutoDownloadingArchive = addConfig(LegacyConfigItemAdapter.forBoolean(DownloadFilterPolicy.DISABLE_AUTO_DOWNLOAD_ARCHIVE));

    public static ConfigItem customAudioBitrate = addConfig(LegacyConfigItemAdapter.forInt(ExperimentalConfig.CUSTOM_AUDIO_BITRATE));
    public static ConfigItem enhancedFileLoader = addConfig(LegacyConfigItemAdapter.forBoolean(ExperimentalConfig.ENHANCED_FILE_LOADER));
    public static ConfigItem uploadBoost = addConfig(LegacyConfigItemAdapter.forBoolean(ExperimentalConfig.UPLOAD_BOOST));
    public static ConfigItem useOSMDroidMap = addConfig(LegacyConfigItemAdapter.forBoolean(GeneralConfig.USE_OSMDROID_MAP));
    public static ConfigItem mapDriftingFixForGoogleMaps = addConfig(LegacyConfigItemAdapter.forBoolean(GeneralConfig.MAP_DRIFTING_FIX_FOR_GOOGLE_MAPS));

    public static ConfigItem localPremium = addConfig(LegacyConfigItemAdapter.forBoolean(LocalPeerAppearanceConfig.LOCAL_PREMIUM));

    public static ConfigItem usePersianCalendar = addConfig(LegacyConfigItemAdapter.forBoolean(GeneralConfig.USE_PERSIAN_CALENDAR));
    public static ConfigItem displayPersianCalendarByLatin = addConfig(LegacyConfigItemAdapter.forBoolean(GeneralConfig.DISPLAY_PERSIAN_CALENDAR_BY_LATIN));

    public static ConfigItem minimizedStickerCreator = addConfig(LegacyConfigItemAdapter.forBoolean(StickerDisplayConfig.MINIMIZED_STICKER_CREATOR));

    // --- Ghost Mode ---
    public static ConfigItem sendReadMessagePackets = addConfig(LegacyConfigItemAdapter.forBoolean(GhostConfig.SEND_READ_MESSAGE_PACKETS));
    public static ConfigItem sendReadStoriesPackets = addConfig(LegacyConfigItemAdapter.forBoolean(GhostConfig.SEND_READ_STORIES_PACKETS));
    public static ConfigItem sendOnlinePackets = addConfig(LegacyConfigItemAdapter.forBoolean(GhostConfig.SEND_ONLINE_PACKETS));
    public static ConfigItem sendUploadProgress = addConfig(LegacyConfigItemAdapter.forBoolean(GhostConfig.SEND_UPLOAD_PROGRESS));
    public static ConfigItem sendOfflinePacketAfterOnline = addConfig(LegacyConfigItemAdapter.forBoolean(GhostConfig.SEND_OFFLINE_PACKET_AFTER_ONLINE));
    public static ConfigItem markReadAfterSend = addConfig(LegacyConfigItemAdapter.forBoolean(GhostConfig.MARK_READ_AFTER_SEND));
    public static ConfigItem showGhostInDrawer = addConfig(LegacyConfigItemAdapter.forBoolean(GhostConfig.SHOW_GHOST_IN_DRAWER));
    public static ConfigItem showGhostModeStatus = addConfig(LegacyConfigItemAdapter.forBoolean(GhostConfig.SHOW_GHOST_MODE_STATUS));

    // --- Locked Status ---
    public static ConfigItem sendReadMessagePacketsLocked = addConfig(LegacyConfigItemAdapter.forBoolean(GhostConfig.SEND_READ_MESSAGE_PACKETS_LOCKED));
    public static ConfigItem sendReadStoriesPacketsLocked = addConfig(LegacyConfigItemAdapter.forBoolean(GhostConfig.SEND_READ_STORIES_PACKETS_LOCKED));
    public static ConfigItem sendOnlinePacketsLocked = addConfig(LegacyConfigItemAdapter.forBoolean(GhostConfig.SEND_ONLINE_PACKETS_LOCKED));
    public static ConfigItem sendUploadProgressLocked = addConfig(LegacyConfigItemAdapter.forBoolean(GhostConfig.SEND_UPLOAD_PROGRESS_LOCKED));
    public static ConfigItem sendOfflinePacketAfterOnlineLocked = addConfig(LegacyConfigItemAdapter.forBoolean(GhostConfig.SEND_OFFLINE_PACKET_AFTER_ONLINE_LOCKED));
    // --- Ghost Mode ---

    static {
        init();
    }

    public static void init() {
        io.github.chiyomeow.chiyogram.integrations.telegram.ChiyoConfigBootstrap.initialize();
        loadConfig(false);
    }

    public static ConfigItem addConfig(String k, int t, Object d) {
        ConfigItem a = new ConfigItem(k, t, d);
        configs.add(a);
        return a;
    }

    public static ConfigItem addConfig(ConfigItem item) {
        configs.add(item);
        return item;
    }

    public static void loadConfig(boolean force) {
        synchronized (sync) {
            if (configLoaded && !force) {
                return;
            }
            if (ApplicationLoader.applicationContext == null) {
                return;
            }
            for (int i = 0; i < configs.size(); i++) {
                ConfigItem o = configs.get(i);
                if (o instanceof LegacyConfigItemAdapter) {
                    continue;
                }

                try {
                    if (o.type == configTypeBool) {
                        o.value = getPreferences().getBoolean(o.key, (boolean) o.defaultValue);
                    }
                    if (o.type == configTypeInt) {
                        o.value = getPreferences().getInt(o.key, (int) o.defaultValue);
                    }
                    if (o.type == configTypeLong) {
                        o.value = getPreferences().getLong(o.key, (Long) o.defaultValue);
                    }
                    if (o.type == configTypeFloat) {
                        o.value = getPreferences().getFloat(o.key, (Float) o.defaultValue);
                    }
                    if (o.type == configTypeString) {
                        o.value = getPreferences().getString(o.key, (String) o.defaultValue);
                    }
                    if (o.type == configTypeSetInt) {
                        Set<String> ss = getPreferences().getStringSet(o.key, new HashSet<>());
                        HashSet<Integer> si = new HashSet<>();
                        for (String s : ss) {
                            si.add(Integer.parseInt(s));
                        }
                        o.value = si;
                    }
                    if (o.type == configTypeMapIntInt) {
                        String cv = getPreferences().getString(o.key, "");
                        if (cv.isEmpty()) {
                            o.value = new HashMap<Integer, Integer>();
                        } else {
                            try {
                                byte[] data = Base64.decode(cv, Base64.DEFAULT);
                                ObjectInputStream ois = new ObjectInputStream(
                                        new ByteArrayInputStream(data));
                                o.value = ois.readObject();
                                if (o.value == null) {
                                    o.value = new HashMap<Integer, Integer>();
                                }
                                ois.close();
                            } catch (Exception e) {
                                o.value = new HashMap<Integer, Integer>();
                            }
                        }
                    }
                } catch (ClassCastException | NumberFormatException e) {
                    FileLog.e("Invalid config value for " + o.key, e);
                    o.value = o.defaultValue;
                    getPreferences().edit().remove(o.key).apply();
                }
            }
            configLoaded = true;
        }
    }

    public static boolean fixDriftingForGoogleMaps() {
        return !useOSMDroidMap.Bool() && mapDriftingFixForGoogleMaps.Bool();
    }

    // --- Ghost Mode ---
    public static boolean isGhostModeActive() {
        return GhostConfig.isGhostModeActive();
    }

    public static void setGhostMode(boolean enabled) {
        GhostConfig.setGhostMode(enabled);
    }

    public static void toggleGhostMode() {
        GhostModeController.toggleGhostMode(UserConfig.selectedAccount);
    }
    // --- Ghost Mode ---

    public static Map<String, Integer> getConfigTypes() {
        synchronized (sync) {
            Map<String, Integer> types = new HashMap<>();
            for (ConfigItem o : configs) {
                types.put(o.getKey(), o.type);
            }
            return types;
        }
    }
}
