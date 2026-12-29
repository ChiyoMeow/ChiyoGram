package io.github.chiyomeow.chiyogram.settings.screens;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.os.Environment;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.View;

import androidx.annotation.Nullable;

import org.telegram.messenger.ContactsController;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.PushListenerController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UnifiedPushService;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;

import io.github.chiyomeow.chiyogram.core.network.NetworkConfig;
import io.github.chiyomeow.chiyogram.features.general.GeneralConfig;
import io.github.chiyomeow.chiyogram.features.general.PushServiceCoordinator;
import io.github.chiyomeow.chiyogram.features.media.download.DownloadFilterPolicy;
import io.github.chiyomeow.chiyogram.features.proxy.ProxyConfig;
import io.github.chiyomeow.chiyogram.features.proxy.ProxyNetworkMonitor;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.SettingsDialogs;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;

/**
 * Modern {@code UniversalFragment}-based General settings screen replacing legacy
 * {@code NekoGeneralSettingsActivity}.
 */
public class GeneralSettingsActivity extends BaseChiyoSettingsActivity {

    public static final String SCREEN_KEY = "general";
    public static final int BASE_GUID = 12000;

    private static final int ID_DISABLE_NUMBER_ROUNDING = 1;
    private static final int ID_PREFER_COMMON_GROUPS_TAB = 2;
    private static final int ID_USE_PERSIAN_CALENDAR = 3;
    private static final int ID_DISPLAY_PERSIAN_CALENDAR_BY_LATIN = 4;
    private static final int ID_SHOW_ID_AND_DC = 5;
    private static final int ID_NAME_ORDER = 6;

    private static final int ID_SAVE_TO_CHAT_SUBFOLDER = 10;
    private static final int ID_CUSTOM_SAVE_PATH = 11;

    private static final int ID_USE_IPV6 = 20;
    private static final int ID_DISABLE_PROXY_WHEN_VPN_ENABLED = 21;
    private static final int ID_DEFAULT_HLS_VIDEO_QUALITY = 22;
    private static final int ID_DNS_TYPE = 23;
    private static final int ID_CUSTOM_DOH = 24;

    private static final int ID_USE_OSMDROID_MAP = 30;
    private static final int ID_MAP_DRIFTING_FIX = 31;
    private static final int ID_MAP_PREVIEW_PROVIDER = 32;

    private static final int ID_HIDE_PHONE = 40;
    private static final int ID_DISABLE_SYSTEM_ACCOUNT = 41;

    private static final int ID_PUSH_SERVICE_TYPE = 50;
    private static final int ID_PUSH_SERVICE_UNIFIED_GATEWAY = 51;
    private static final int ID_PUSH_SERVICE_IN_APP_DIALOG = 52;
    private static final int ID_DISABLE_NOTIFICATION_BUBBLES = 53;

    private static final int ID_WIN32_EXECUTABLES = 60;
    private static final int ID_ARCHIVE_FILES = 61;

    /**
     * Preserves legacy {@code 12000 + defaultRowPosition} GUIDs for persisted
     * {@code settingsSearchRecent2} entries while gating conditional rows with {@code visibleWhen}.
     */
    public static final SettingsSearchIndex.ScreenDescriptor SEARCH_DESCRIPTOR =
            new SettingsSearchIndex.ScreenDescriptor(
                    SCREEN_KEY,
                    SettingsSearchIndex.aliases("g"),
                    BASE_GUID,
                    R.drawable.msg_media,
                    R.string.General,
                    Arrays.asList(
                            new SettingsSearchIndex.RowDescriptor(GeneralConfig.KEY_DISABLE_NUMBER_ROUNDING, R.string.DisableNumberRounding, 1),
                            new SettingsSearchIndex.RowDescriptor(GeneralConfig.KEY_PREFER_COMMON_GROUPS_TAB, R.string.PreferCommonGroupsTab, 2),
                            new SettingsSearchIndex.RowDescriptor(GeneralConfig.KEY_LEGACY_SHOW_ID_AND_DC, R.string.ShowIdAndDc, 3),
                            new SettingsSearchIndex.RowDescriptor(GeneralConfig.KEY_NAME_ORDER, R.string.NameOrder, 4),

                            new SettingsSearchIndex.RowDescriptor(GeneralConfig.KEY_SAVE_TO_CHAT_SUBFOLDER, R.string.SaveToChatSubfolder, 7),
                            new SettingsSearchIndex.RowDescriptor(GeneralConfig.KEY_CUSTOM_SAVE_PATH, R.string.customSavePath, 8),

                            new SettingsSearchIndex.RowDescriptor(NetworkConfig.KEY_USE_IPV6, R.string.IPv6, 11),
                            new SettingsSearchIndex.RowDescriptor(ProxyConfig.KEY_DISABLE_PROXY_WHEN_VPN_ENABLED, R.string.DisableProxyWhenVpnEnabled, 12),
                            new SettingsSearchIndex.RowDescriptor(GeneralConfig.KEY_DEFAULT_HLS_VIDEO_QUALITY, R.string.DefaultHlsVideoQuality, 13),
                            new SettingsSearchIndex.RowDescriptor(NetworkConfig.KEY_DNS_TYPE, R.string.DnsType, 14),

                            new SettingsSearchIndex.RowDescriptor(GeneralConfig.KEY_USE_OSMDROID_MAP, R.string.useOSMDroidMap, 17),
                            new SettingsSearchIndex.RowDescriptor(
                                    GeneralConfig.KEY_MAP_DRIFTING_FIX_FOR_GOOGLE_MAPS,
                                    R.string.mapDriftingFixForGoogleMaps,
                                    18,
                                    () -> !GeneralConfig.USE_OSMDROID_MAP.get(),
                                    GeneralConfig.KEY_USE_OSMDROID_MAP
                            ),
                            new SettingsSearchIndex.RowDescriptor(GeneralConfig.KEY_MAP_PREVIEW_PROVIDER, R.string.MapPreviewProvider, 19),

                            new SettingsSearchIndex.RowDescriptor(GeneralConfig.KEY_HIDE_PHONE, R.string.HidePhone, 22),
                            new SettingsSearchIndex.RowDescriptor(GeneralConfig.KEY_DISABLE_SYSTEM_ACCOUNT, R.string.DisableSystemAccount, 23),

                            new SettingsSearchIndex.RowDescriptor(PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE, R.string.PushServiceType, 26),
                            new SettingsSearchIndex.RowDescriptor(GeneralConfig.KEY_DISABLE_NOTIFICATION_BUBBLES, R.string.disableNotificationBubbles, 27),

                            new SettingsSearchIndex.RowDescriptor(DownloadFilterPolicy.KEY_WIN32_EXECUTABLE_FILES, R.string.Win32ExecutableFiles, 30),
                            new SettingsSearchIndex.RowDescriptor(DownloadFilterPolicy.KEY_ARCHIVE_FILES, R.string.ArchiveFiles, 31),

                            // Conditional rows (hidden in default configuration)
                            new SettingsSearchIndex.RowDescriptor(
                                    GeneralConfig.KEY_USE_PERSIAN_CALENDAR,
                                    R.string.UsePersianCalendar,
                                    50,
                                    GeneralSettingsActivity::shouldShowPersian,
                                    null
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    GeneralConfig.KEY_DISPLAY_PERSIAN_CALENDAR_BY_LATIN,
                                    R.string.DisplayPersianCalendarByLatin,
                                    51,
                                    GeneralSettingsActivity::shouldShowPersian,
                                    null
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    NetworkConfig.KEY_CUSTOM_DOH,
                                    R.string.CustomDoH,
                                    52,
                                    () -> NetworkConfig.DNS_TYPE.get() == NetworkConfig.DNS_TYPE_CUSTOM_DOH,
                                    NetworkConfig.KEY_DNS_TYPE
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE_UNIFIED_GATEWAY,
                                    R.string.PushServiceTypeUnifiedGateway,
                                    53,
                                    () -> PushServiceCoordinator.PUSH_SERVICE_TYPE.get() == PushServiceCoordinator.PUSH_UNIFIED,
                                    PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE_IN_APP_DIALOG,
                                    R.string.PushServiceTypeInAppDialog,
                                    54,
                                    () -> PushServiceCoordinator.PUSH_SERVICE_TYPE.get() == PushServiceCoordinator.PUSH_IN_APP,
                                    PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE
                            )
                    ),
                    GeneralSettingsActivity::new
            );

    @Nullable
    public static String mapLegacyRowIndex(int legacyIndex) {
        return SEARCH_DESCRIPTOR.findRowKeyByGuidOffset(legacyIndex);
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.General);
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
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        // General
        items.add(SettingsItems.header(getString(R.string.General)));
        addRow(items,
                SettingsItems.toggleWithSubtitle(
                        ID_DISABLE_NUMBER_ROUNDING,
                        getString(R.string.DisableNumberRounding),
                        "4.8K -> 4777",
                        GeneralConfig.DISABLE_NUMBER_ROUNDING.get()
                ),
                GeneralConfig.KEY_DISABLE_NUMBER_ROUNDING,
                GeneralConfig.DISABLE_NUMBER_ROUNDING);
        addRow(items,
                SettingsItems.toggleWithSubtitle(
                        ID_PREFER_COMMON_GROUPS_TAB,
                        getString(R.string.PreferCommonGroupsTab),
                        getString(R.string.PreferCommonGroupsTabNotice),
                        GeneralConfig.PREFER_COMMON_GROUPS_TAB.get()
                ),
                GeneralConfig.KEY_PREFER_COMMON_GROUPS_TAB,
                GeneralConfig.PREFER_COMMON_GROUPS_TAB);
        if (shouldShowPersian()) {
            addRow(items,
                    SettingsItems.toggleWithSubtitle(
                            ID_USE_PERSIAN_CALENDAR,
                            getString(R.string.UsePersianCalendar),
                            getString(R.string.UsePersianCalendarInfo),
                            GeneralConfig.USE_PERSIAN_CALENDAR.get()
                    ),
                    GeneralConfig.KEY_USE_PERSIAN_CALENDAR,
                    GeneralConfig.USE_PERSIAN_CALENDAR);
            addRow(items,
                    SettingsItems.toggle(
                            ID_DISPLAY_PERSIAN_CALENDAR_BY_LATIN,
                            getString(R.string.DisplayPersianCalendarByLatin),
                            GeneralConfig.DISPLAY_PERSIAN_CALENDAR_BY_LATIN.get()
                    ),
                    GeneralConfig.KEY_DISPLAY_PERSIAN_CALENDAR_BY_LATIN,
                    GeneralConfig.DISPLAY_PERSIAN_CALENDAR_BY_LATIN);
        }
        CharSequence[] idDcOptions = getIdDcOptions();
        int idDcIndex = clampIndex(GeneralConfig.ID_DC_TYPE.get(), idDcOptions.length);
        addRow(items,
                SettingsItems.select(ID_SHOW_ID_AND_DC, getString(R.string.ShowIdAndDc), idDcOptions[idDcIndex]),
                GeneralConfig.KEY_LEGACY_SHOW_ID_AND_DC,
                GeneralConfig.ID_DC_TYPE);
        CharSequence[] nameOrderOptions = getNameOrderOptions();
        int nameOrderIndex = clampIndex(GeneralConfig.NAME_ORDER.get(), nameOrderOptions.length);
        addRow(items,
                SettingsItems.select(ID_NAME_ORDER, getString(R.string.NameOrder), nameOrderOptions[nameOrderIndex]),
                GeneralConfig.KEY_NAME_ORDER,
                GeneralConfig.NAME_ORDER);
        items.add(SettingsItems.shadow(null));

        // Storage
        items.add(SettingsItems.header(getString(R.string.StorageSettings)));
        addRow(items,
                SettingsItems.toggle(
                        ID_SAVE_TO_CHAT_SUBFOLDER,
                        getString(R.string.SaveToChatSubfolder),
                        GeneralConfig.SAVE_TO_CHAT_SUBFOLDER.get()
                ),
                GeneralConfig.KEY_SAVE_TO_CHAT_SUBFOLDER,
                GeneralConfig.SAVE_TO_CHAT_SUBFOLDER);
        addRow(items,
                UItem.asButton(
                        ID_CUSTOM_SAVE_PATH,
                        getString(R.string.customSavePath),
                        formatCustomSavePathDetail(GeneralConfig.CUSTOM_SAVE_PATH.get())
                ),
                GeneralConfig.KEY_CUSTOM_SAVE_PATH,
                GeneralConfig.CUSTOM_SAVE_PATH);
        items.add(SettingsItems.shadow(null));

        // Connection
        items.add(SettingsItems.header(getString(R.string.Connection)));
        addRow(items,
                SettingsItems.toggle(ID_USE_IPV6, getString(R.string.IPv6), NetworkConfig.USE_IPV6.get()),
                NetworkConfig.KEY_USE_IPV6,
                NetworkConfig.USE_IPV6);
        addRow(items,
                SettingsItems.toggle(
                        ID_DISABLE_PROXY_WHEN_VPN_ENABLED,
                        getString(R.string.DisableProxyWhenVpnEnabled),
                        ProxyConfig.DISABLE_PROXY_WHEN_VPN_ENABLED.get()
                ),
                ProxyConfig.KEY_DISABLE_PROXY_WHEN_VPN_ENABLED,
                ProxyConfig.DISABLE_PROXY_WHEN_VPN_ENABLED);
        CharSequence[] hlsOptions = getHlsQualityOptions();
        int hlsIndex = clampIndex(GeneralConfig.DEFAULT_HLS_VIDEO_QUALITY.get(), hlsOptions.length);
        addRow(items,
                SettingsItems.select(ID_DEFAULT_HLS_VIDEO_QUALITY, getString(R.string.DefaultHlsVideoQuality), hlsOptions[hlsIndex]),
                GeneralConfig.KEY_DEFAULT_HLS_VIDEO_QUALITY,
                GeneralConfig.DEFAULT_HLS_VIDEO_QUALITY);
        CharSequence[] dnsOptions = getDnsTypeOptions();
        int dnsIndex = clampIndex(NetworkConfig.DNS_TYPE.get(), dnsOptions.length);
        addRow(items,
                SettingsItems.select(ID_DNS_TYPE, getString(R.string.DnsType), dnsOptions[dnsIndex]),
                NetworkConfig.KEY_DNS_TYPE,
                NetworkConfig.DNS_TYPE);
        if (NetworkConfig.DNS_TYPE.get() == NetworkConfig.DNS_TYPE_CUSTOM_DOH) {
            String dohVal = NetworkConfig.CUSTOM_DOH.get();
            addRow(items,
                    SettingsItems.textValue(
                            ID_CUSTOM_DOH,
                            getString(R.string.CustomDoH),
                            TextUtils.isEmpty(dohVal) ? "https://1.0.0.1/dns-query" : dohVal
                    ),
                    NetworkConfig.KEY_CUSTOM_DOH,
                    NetworkConfig.CUSTOM_DOH);
        }
        items.add(SettingsItems.shadow(null));

        // Map
        items.add(SettingsItems.header(getString(R.string.Map)));
        addRow(items,
                SettingsItems.toggle(ID_USE_OSMDROID_MAP, getString(R.string.useOSMDroidMap), GeneralConfig.USE_OSMDROID_MAP.get()),
                GeneralConfig.KEY_USE_OSMDROID_MAP,
                GeneralConfig.USE_OSMDROID_MAP);
        if (!GeneralConfig.USE_OSMDROID_MAP.get()) {
            addRow(items,
                    SettingsItems.toggle(
                            ID_MAP_DRIFTING_FIX,
                            getString(R.string.mapDriftingFixForGoogleMaps),
                            GeneralConfig.MAP_DRIFTING_FIX_FOR_GOOGLE_MAPS.get()
                    ),
                    GeneralConfig.KEY_MAP_DRIFTING_FIX_FOR_GOOGLE_MAPS,
                    GeneralConfig.MAP_DRIFTING_FIX_FOR_GOOGLE_MAPS);
        }
        CharSequence[] mapPreviewOptions = getMapPreviewOptions();
        int mapPreviewIndex = clampIndex(GeneralConfig.MAP_PREVIEW_PROVIDER.get(), mapPreviewOptions.length);
        addRow(items,
                SettingsItems.select(ID_MAP_PREVIEW_PROVIDER, getString(R.string.MapPreviewProvider), mapPreviewOptions[mapPreviewIndex]),
                GeneralConfig.KEY_MAP_PREVIEW_PROVIDER,
                GeneralConfig.MAP_PREVIEW_PROVIDER);
        items.add(SettingsItems.shadow(null));

        // Privacy
        items.add(SettingsItems.header(getString(R.string.PrivacyTitle)));
        addRow(items,
                SettingsItems.toggle(ID_HIDE_PHONE, getString(R.string.HidePhone), GeneralConfig.HIDE_PHONE.get()),
                GeneralConfig.KEY_HIDE_PHONE,
                GeneralConfig.HIDE_PHONE);
        addRow(items,
                SettingsItems.toggle(
                        ID_DISABLE_SYSTEM_ACCOUNT,
                        getString(R.string.DisableSystemAccount),
                        GeneralConfig.DISABLE_SYSTEM_ACCOUNT.get()
                ),
                GeneralConfig.KEY_DISABLE_SYSTEM_ACCOUNT,
                GeneralConfig.DISABLE_SYSTEM_ACCOUNT);
        items.add(SettingsItems.shadow(null));

        // Notifications
        items.add(SettingsItems.header(getString(R.string.Notifications)));
        CharSequence[] pushOptions = getPushServiceOptions();
        int pushType = clampIndex(PushServiceCoordinator.PUSH_SERVICE_TYPE.get(), pushOptions.length);
        addRow(items,
                SettingsItems.select(ID_PUSH_SERVICE_TYPE, getString(R.string.PushServiceType), pushOptions[pushType]),
                PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE,
                PushServiceCoordinator.PUSH_SERVICE_TYPE);
        if (pushType == PushServiceCoordinator.PUSH_UNIFIED) {
            String gateway = PushServiceCoordinator.PUSH_SERVICE_TYPE_UNIFIED_GATEWAY.get();
            addRow(items,
                    SettingsItems.textValue(
                            ID_PUSH_SERVICE_UNIFIED_GATEWAY,
                            getString(R.string.PushServiceTypeUnifiedGateway),
                            TextUtils.isEmpty(gateway) ? UnifiedPushService.UP_GATEWAY_DEFAULT : gateway
                    ),
                    PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE_UNIFIED_GATEWAY,
                    PushServiceCoordinator.PUSH_SERVICE_TYPE_UNIFIED_GATEWAY);
        }
        if (pushType == PushServiceCoordinator.PUSH_IN_APP) {
            addRow(items,
                    SettingsItems.toggle(
                            ID_PUSH_SERVICE_IN_APP_DIALOG,
                            getString(R.string.PushServiceTypeInAppDialog),
                            PushServiceCoordinator.PUSH_SERVICE_TYPE_IN_APP_DIALOG.get()
                    ),
                    PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE_IN_APP_DIALOG,
                    PushServiceCoordinator.PUSH_SERVICE_TYPE_IN_APP_DIALOG);
        }
        addRow(items,
                SettingsItems.toggle(
                        ID_DISABLE_NOTIFICATION_BUBBLES,
                        getString(R.string.disableNotificationBubbles),
                        GeneralConfig.DISABLE_NOTIFICATION_BUBBLES.get()
                ),
                GeneralConfig.KEY_DISABLE_NOTIFICATION_BUBBLES,
                GeneralConfig.DISABLE_NOTIFICATION_BUBBLES);
        items.add(SettingsItems.shadow(null));

        // AutoDownload
        items.add(SettingsItems.header(getString(R.string.AutoDownload)));
        addRow(items,
                SettingsItems.toggle(
                        ID_WIN32_EXECUTABLES,
                        getString(R.string.Win32ExecutableFiles),
                        DownloadFilterPolicy.DISABLE_AUTO_DOWNLOAD_WIN32_EXECUTABLE.get()
                ),
                DownloadFilterPolicy.KEY_WIN32_EXECUTABLE_FILES,
                DownloadFilterPolicy.DISABLE_AUTO_DOWNLOAD_WIN32_EXECUTABLE);
        addRow(items,
                SettingsItems.toggle(
                        ID_ARCHIVE_FILES,
                        getString(R.string.ArchiveFiles),
                        DownloadFilterPolicy.DISABLE_AUTO_DOWNLOAD_ARCHIVE.get()
                ),
                DownloadFilterPolicy.KEY_ARCHIVE_FILES,
                DownloadFilterPolicy.DISABLE_AUTO_DOWNLOAD_ARCHIVE);
        items.add(SettingsItems.shadow(null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        switch (item.id) {
            case ID_DISABLE_NUMBER_ROUNDING:
                GeneralConfig.DISABLE_NUMBER_ROUNDING.toggle();
                updateItems(true);
                break;
            case ID_PREFER_COMMON_GROUPS_TAB:
                GeneralConfig.PREFER_COMMON_GROUPS_TAB.toggle();
                updateItems(true);
                break;
            case ID_USE_PERSIAN_CALENDAR:
                GeneralConfig.USE_PERSIAN_CALENDAR.toggle();
                updateItems(true);
                showRestartBulletin();
                break;
            case ID_DISPLAY_PERSIAN_CALENDAR_BY_LATIN:
                GeneralConfig.DISPLAY_PERSIAN_CALENDAR_BY_LATIN.toggle();
                updateItems(true);
                break;
            case ID_SHOW_ID_AND_DC: {
                CharSequence[] options = getIdDcOptions();
                SettingsDialogs.showPopupSelector(view, options, clampIndex(GeneralConfig.ID_DC_TYPE.get(), options.length), which -> {
                    GeneralConfig.ID_DC_TYPE.set(which);
                    updateItems(true);
                });
                break;
            }
            case ID_NAME_ORDER: {
                CharSequence[] options = getNameOrderOptions();
                SettingsDialogs.showPopupSelector(view, options, clampIndex(GeneralConfig.NAME_ORDER.get(), options.length), which -> {
                    GeneralConfig.NAME_ORDER.set(which);
                    updateItems(true);
                });
                break;
            }
            case ID_SAVE_TO_CHAT_SUBFOLDER:
                GeneralConfig.SAVE_TO_CHAT_SUBFOLDER.toggle();
                updateItems(true);
                break;
            case ID_CUSTOM_SAVE_PATH: {
                Context context = getParentActivity();
                if (context == null) {
                    return;
                }
                SettingsDialogs.showValidatedTextInputDialog(
                        context,
                        getString(R.string.customSavePath),
                        GeneralConfig.CUSTOM_SAVE_PATH.get(),
                        getString(R.string.customSavePathHint),
                        input -> {
                            String sanitized = GeneralConfig.sanitizeCustomSavePath(input);
                            if (GeneralConfig.shouldShowCustomSavePathInputError(input, sanitized)) {
                                return false;
                            }
                            GeneralConfig.CUSTOM_SAVE_PATH.set(sanitized);
                            updateItems(true);
                            return true;
                        }
                );
                break;
            }
            case ID_USE_IPV6:
                NetworkConfig.USE_IPV6.toggle();
                updateItems(true);
                break;
            case ID_DISABLE_PROXY_WHEN_VPN_ENABLED:
                ProxyConfig.DISABLE_PROXY_WHEN_VPN_ENABLED.toggle();
                ProxyNetworkMonitor.syncRegistration();
                updateItems(true);
                break;
            case ID_DEFAULT_HLS_VIDEO_QUALITY: {
                CharSequence[] options = getHlsQualityOptions();
                SettingsDialogs.showPopupSelector(view, options, clampIndex(GeneralConfig.DEFAULT_HLS_VIDEO_QUALITY.get(), options.length), which -> {
                    GeneralConfig.DEFAULT_HLS_VIDEO_QUALITY.set(which);
                    updateItems(true);
                });
                break;
            }
            case ID_DNS_TYPE: {
                CharSequence[] options = getDnsTypeOptions();
                SettingsDialogs.showPopupSelector(view, options, clampIndex(NetworkConfig.DNS_TYPE.get(), options.length), which -> {
                    NetworkConfig.DNS_TYPE.set(which);
                    updateItems(true);
                    showRestartBulletin();
                });
                break;
            }
            case ID_CUSTOM_DOH: {
                Context context = getParentActivity();
                if (context == null) {
                    return;
                }
                SettingsDialogs.showTextInputDialog(
                        context,
                        getString(R.string.CustomDoH),
                        NetworkConfig.CUSTOM_DOH.get(),
                        "https://1.0.0.1/dns-query, https://...",
                        input -> {
                            NetworkConfig.CUSTOM_DOH.set(input != null ? input.trim() : "");
                            updateItems(true);
                            showRestartBulletin();
                        }
                );
                break;
            }
            case ID_USE_OSMDROID_MAP:
                GeneralConfig.USE_OSMDROID_MAP.toggle();
                updateItems(true);
                break;
            case ID_MAP_DRIFTING_FIX:
                GeneralConfig.MAP_DRIFTING_FIX_FOR_GOOGLE_MAPS.toggle();
                updateItems(true);
                break;
            case ID_MAP_PREVIEW_PROVIDER: {
                CharSequence[] options = getMapPreviewOptions();
                SettingsDialogs.showPopupSelector(view, options, clampIndex(GeneralConfig.MAP_PREVIEW_PROVIDER.get(), options.length), which -> {
                    GeneralConfig.MAP_PREVIEW_PROVIDER.set(which);
                    updateItems(true);
                });
                break;
            }
            case ID_HIDE_PHONE:
                GeneralConfig.HIDE_PHONE.toggle();
                updateItems(true);
                break;
            case ID_DISABLE_SYSTEM_ACCOUNT: {
                boolean enabled = GeneralConfig.DISABLE_SYSTEM_ACCOUNT.toggle();
                applyDisableSystemAccount(enabled);
                updateItems(true);
                break;
            }
            case ID_PUSH_SERVICE_TYPE: {
                CharSequence[] options = getPushServiceOptions();
                SettingsDialogs.showPopupSelector(view, options, clampIndex(PushServiceCoordinator.PUSH_SERVICE_TYPE.get(), options.length), which -> {
                    PushServiceCoordinator.PUSH_SERVICE_TYPE.set(which);
                    PushListenerController.reconcilePushRegistration();
                    if (which == PushServiceCoordinator.PUSH_IN_APP) {
                        PushServiceCoordinator.setPushService(false);
                    } else {
                        PushServiceCoordinator.PUSH_SERVICE_TYPE_IN_APP_DIALOG.set(false);
                    }
                    updateItems(true);
                    showRestartBulletin();
                });
                break;
            }
            case ID_PUSH_SERVICE_UNIFIED_GATEWAY: {
                Context context = getParentActivity();
                if (context == null) {
                    return;
                }
                SettingsDialogs.showTextInputDialog(
                        context,
                        getString(R.string.PushServiceTypeUnifiedGateway),
                        PushServiceCoordinator.PUSH_SERVICE_TYPE_UNIFIED_GATEWAY.get(),
                        UnifiedPushService.UP_GATEWAY_DEFAULT,
                        input -> {
                            String trimmed = input != null ? input.trim() : "";
                            PushServiceCoordinator.PUSH_SERVICE_TYPE_UNIFIED_GATEWAY.set(trimmed);
                            updateItems(true);
                            showRestartBulletin();
                        }
                );
                break;
            }
            case ID_PUSH_SERVICE_IN_APP_DIALOG:
                PushServiceCoordinator.PUSH_SERVICE_TYPE_IN_APP_DIALOG.toggle();
                updateItems(true);
                showRestartBulletin();
                break;
            case ID_DISABLE_NOTIFICATION_BUBBLES:
                GeneralConfig.DISABLE_NOTIFICATION_BUBBLES.toggle();
                updateItems(true);
                break;
            case ID_WIN32_EXECUTABLES:
                DownloadFilterPolicy.DISABLE_AUTO_DOWNLOAD_WIN32_EXECUTABLE.toggle();
                updateItems(true);
                break;
            case ID_ARCHIVE_FILES:
                DownloadFilterPolicy.DISABLE_AUTO_DOWNLOAD_ARCHIVE.toggle();
                updateItems(true);
                break;
            default:
                break;
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (item != null && item.id == ID_PUSH_SERVICE_UNIFIED_GATEWAY) {
            ItemOptions options = makeRowLongClickOptions(view);
            options.add(R.drawable.msg_stats, getString(R.string.Statistics), this::showUnifiedPushStatistics);
            addDefaultLongClickOptions(options, item);
            options.show();
            return true;
        }
        return super.onLongClick(item, view, position, x, y);
    }

    @Override
    protected void onConfigImported(String rowKey, Object value) {
        if (GeneralConfig.KEY_DISABLE_SYSTEM_ACCOUNT.equals(rowKey) && value instanceof Boolean b) {
            applyDisableSystemAccount(b);
        } else if (ProxyConfig.KEY_DISABLE_PROXY_WHEN_VPN_ENABLED.equals(rowKey)) {
            ProxyNetworkMonitor.syncRegistration();
        } else if (PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE.equals(rowKey)) {
            PushListenerController.reconcilePushRegistration();
            if (Integer.valueOf(PushServiceCoordinator.PUSH_IN_APP).equals(value)) {
                PushServiceCoordinator.setPushService(false);
            } else {
                PushServiceCoordinator.PUSH_SERVICE_TYPE_IN_APP_DIALOG.set(false);
            }
            showRestartBulletin();
        } else if (GeneralConfig.KEY_USE_PERSIAN_CALENDAR.equals(rowKey)
                || NetworkConfig.KEY_DNS_TYPE.equals(rowKey)
                || PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE_UNIFIED_GATEWAY.equals(rowKey)
                || PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE_IN_APP_DIALOG.equals(rowKey)) {
            showRestartBulletin();
        }
    }

    private void applyDisableSystemAccount(boolean disable) {
        if (disable) {
            getContactsController().deleteUnknownAppAccounts();
        } else {
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                ContactsController.getInstance(a).checkAppAccount();
            }
        }
    }

    private void showUnifiedPushStatistics() {
        if (getParentActivity() == null) {
            return;
        }
        String txt;
        long num = UnifiedPushService.getNumOfReceivedNotifications();
        if (num == 0) {
            txt = getString(R.string.UnifiedPushNeverReceivedNotifications);
        } else {
            txt = LocaleController.formatString(
                    R.string.UnifiedPushLastReceivedNotification,
                    (SystemClock.elapsedRealtime() - UnifiedPushService.getLastReceivedNotification()) / 1000,
                    num
            );
        }
        txt += "\n\n" + LocaleController.formatString(R.string.UnifiedPushCurrentEndpoint, SharedConfig.pushString);

        showDialog(new AlertDialog.Builder(getParentActivity())
                .setTitle(getString(R.string.PushServiceTypeUnified))
                .setMessage(txt)
                .setPositiveButton(getString(R.string.OK), null)
                .create());
    }

    private static boolean shouldShowPersian() {
        try {
            Locale locale = LocaleController.getInstance().getCurrentLocale();
            return locale != null && "fa".equals(locale.getLanguage());
        } catch (Throwable ignore) {
            return false;
        }
    }

    private String formatCustomSavePathDetail(String rawValue) {
        String folderName = rawValue == null ? "" : rawValue.trim();
        if (GeneralConfig.SAVE_TO_CHAT_SUBFOLDER.get()) {
            folderName = TextUtils.isEmpty(folderName)
                    ? "<chat_name>"
                    : folderName + File.separator + "<chat_name>";
        }
        File root = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        if (TextUtils.isEmpty(folderName)) {
            return root.getAbsolutePath();
        }
        return new File(root, folderName).getAbsolutePath();
    }

    private static CharSequence[] getIdDcOptions() {
        return new CharSequence[]{
                getString(R.string.Disable),
                "Telegram API",
                "Bot API"
        };
    }

    private static CharSequence[] getNameOrderOptions() {
        return new CharSequence[]{
                getString(R.string.LastFirst),
                getString(R.string.FirstLast)
        };
    }

    private static CharSequence[] getHlsQualityOptions() {
        return new CharSequence[]{
                getString(R.string.QualityAuto),
                getString(R.string.QualityOriginal),
                getString(R.string.Quality1440),
                getString(R.string.Quality1080),
                getString(R.string.Quality720),
                getString(R.string.Quality144)
        };
    }

    private static CharSequence[] getDnsTypeOptions() {
        return new CharSequence[]{
                getString(R.string.MapPreviewProviderTelegram),
                getString(R.string.NagramX),
                getString(R.string.DnsTypeSystem),
                getString(R.string.CustomDoH)
        };
    }

    private static CharSequence[] getMapPreviewOptions() {
        return new CharSequence[]{
                getString(R.string.MapPreviewProviderTelegram),
                getString(R.string.MapPreviewProviderYandexNax),
                getString(R.string.MapPreviewProviderNobody)
        };
    }

    private static CharSequence[] getPushServiceOptions() {
        return new CharSequence[]{
                getString(R.string.PushServiceTypeInApp),
                getString(R.string.PushServiceTypeFCM),
                getString(R.string.PushServiceTypeUnified),
                getString(R.string.PushServiceTypeMicroG)
        };
    }

    private static int clampIndex(int value, int length) {
        if (value < 0 || value >= length) {
            return 0;
        }
        return value;
    }
}
