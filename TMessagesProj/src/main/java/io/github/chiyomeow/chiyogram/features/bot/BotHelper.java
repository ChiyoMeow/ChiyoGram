package io.github.chiyomeow.chiyogram.features.bot;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.KeepAliveJob;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.Vector;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.tgnet.tl.TL_bot_updates;
import org.telegram.tgnet.tl.TL_bots;
import org.telegram.tgnet.tl.TL_stars;
import org.telegram.tgnet.tl.TL_stories;
import org.telegram.tgnet.tl.TL_update;
import org.telegram.tgnet.tl.TL_wallet;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.StickersAlert;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class BotHelper {

    private static final Set<Class<?>> BLOCKED_BOT_RPCS = new HashSet<>(Arrays.asList(
            TL_account.getAutoDownloadSettings.class,
            TL_account.getBirthdays.class,
            TL_account.getContactSignUpNotification.class,
            TL_account.getDefaultProfilePhotoEmojis.class,
            TL_account.getGlobalPrivacySettings.class,
            TL_account.getNotifySettings.class,
            TL_account.getReactionsNotifySettings.class,
            TL_account.getRequirementsToContact.class,
            TL_account.getSavedRingtones.class,
            TL_account.getThemes.class,
            TL_account.getWebBrowserSettings.class,
            TL_account.registerDevice.class,
            TL_account.unregisterDevice.class,
            TL_account.updateStatus.class,
            TL_bots.getBotRecommendations.class,
            TL_stories.TL_stories_getAllReadPeerStories.class,
            TL_stories.TL_stories_getAllStories.class,
            TL_stories.TL_stories_getPeerMaxIDs.class,
            TL_stories.TL_getAlbums.class,
            TL_stories.TL_premium_getBoostsStatus.class,
            TL_stars.TL_payments_getStarsStatus.class,
            TL_stars.getStarGiftCollections.class,
            TL_wallet.getExistingWaltBalance.class,
            TL_wallet.getGaslessInfo.class,
            TL_wallet.getState.class,
            TL_wallet.tonConnectGetSessions.class,
            TLRPC.TL_channels_getChannelRecommendations.class,
            TLRPC.TL_channels_getSendAs.class,
            TLRPC.TL_channels_readHistory.class,
            TLRPC.TL_channels_readMessageContents.class,
            TLRPC.TL_contacts_getBlocked.class,
            TLRPC.TL_contacts_getContacts.class,
            TLRPC.TL_contacts_getTopPeers.class,
            TLRPC.TL_help_getAppConfig.class,
            TLRPC.TL_help_getInviteText.class,
            TLRPC.TL_help_getPeerColors.class,
            TLRPC.TL_help_getPromoData.class,
            TLRPC.TL_help_getTermsOfServiceUpdate.class,
            TLRPC.TL_help_getTimezonesList.class,
            TLRPC.TL_help_saveAppLog.class,
            TLRPC.TL_langpack_getLangPack.class,
            TLRPC.TL_langpack_getLanguages.class,
            TLRPC.TL_messages_getAllStickers.class,
            TLRPC.TL_messages_getAttachMenuBots.class,
            TLRPC.TL_messages_getAvailableEffects.class,
            TLRPC.TL_messages_getAvailableReactions.class,
            TLRPC.TL_messages_getDefaultTagReactions.class,
            TLRPC.TL_messages_getDialogFilters.class,
            TLRPC.TL_messages_getDialogs.class,
            TLRPC.TL_messages_getEmojiKeywords.class,
            TLRPC.TL_messages_getEmojiStickers.class,
            TLRPC.TL_messages_getFavedStickers.class,
            TLRPC.TL_messages_getHistory.class,
            TLRPC.TL_messages_getMaskStickers.class,
            TLRPC.TL_messages_getMessageReactionsList.class,
            TLRPC.TL_messages_getMessageReadParticipants.class,
            TLRPC.TL_messages_getMessagesReactions.class,
            TLRPC.TL_messages_getMessagesViews.class,
            TLRPC.TL_messages_getOnlines.class,
            TLRPC.TL_messages_getOutboxReadDate.class,
            TLRPC.TL_messages_getPeerDialogs.class,
            TLRPC.TL_messages_getPeerSettings.class,
            TLRPC.TL_messages_getPinnedDialogs.class,
            TLRPC.TL_messages_getQuickReplies.class,
            TLRPC.TL_messages_getRecentReactions.class,
            TLRPC.TL_messages_getSavedDialogs.class,
            TLRPC.TL_messages_getSavedHistory.class,
            TLRPC.TL_messages_getSavedReactionTags.class,
            TLRPC.TL_messages_getScheduledHistory.class,
            TLRPC.TL_messages_getSearchCounters.class,
            TLRPC.TL_messages_getSearchResultsPositions.class,
            TLRPC.TL_messages_getStickers.class,
            TLRPC.TL_messages_getTopReactions.class,
            TLRPC.TL_messages_getTranscriptionModels.class,
            TLRPC.TL_messages_getUnreadMentions.class,
            TLRPC.TL_messages_installStickerSet.class,
            TLRPC.TL_messages_readDiscussion.class,
            TLRPC.TL_messages_readEncryptedHistory.class,
            TLRPC.TL_messages_readHistory.class,
            TLRPC.TL_messages_readMentions.class,
            TLRPC.TL_messages_readMessageContents.class,
            TLRPC.TL_messages_readPollVotes.class,
            TLRPC.TL_messages_readReactions.class,
            TLRPC.TL_messages_readSavedHistory.class,
            TLRPC.TL_messages_search.class,
            TLRPC.TL_messages_uninstallStickerSet.class,
            TLRPC.TL_reportMessagesDelivery.class
    ));

    public static boolean isBlockedForBot(TLObject object) {
        return object != null && BLOCKED_BOT_RPCS.contains(object.getClass());
    }

    private static final Object BOT_KEEPALIVE_LOCK = new Object();
    private static final boolean[] botForegroundResumed = new boolean[UserConfig.MAX_ACCOUNT_COUNT];
    private static long lastBotPushWakeTime = 0L;

    public static void syncBotForegroundConnections(boolean appForeground, int activeAccount) {
        synchronized (BOT_KEEPALIVE_LOCK) {
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                boolean shouldResume = appForeground
                        && a != activeAccount
                        && UserConfig.getInstance(a).isClientActivated()
                        && UserConfig.isBot(a);
                if (shouldResume && !botForegroundResumed[a]) {
                    botForegroundResumed[a] = true;
                    ConnectionsManager.getInstance(a).setAppPaused(false, false);
                    final int account = a;
                    Utilities.stageQueue.postRunnable(() -> MessagesController.getInstance(account).getDifference());
                    if (BuildVars.LOGS_ENABLED) {
                        FileLog.d("BotKeepAlive: foreground resumed bot account " + a);
                    }
                } else if (!shouldResume && botForegroundResumed[a]) {
                    botForegroundResumed[a] = false;
                    ConnectionsManager.getInstance(a).setAppPaused(true, false);
                    if (BuildVars.LOGS_ENABLED) {
                        FileLog.d("BotKeepAlive: foreground paused bot account " + a);
                    }
                }
            }
        }
    }

    public static void onScreenStateChanged(boolean screenOn) {
        synchronized (BOT_KEEPALIVE_LOCK) {
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                if (botForegroundResumed[a]) {
                    ConnectionsManager.getInstance(a).setAppPaused(!screenOn, true);
                }
            }
        }
    }

    public static void wakeBotAccountsForPush() {
        long now = SystemClock.elapsedRealtime();
        synchronized (BOT_KEEPALIVE_LOCK) {
            if (now - lastBotPushWakeTime < 2000L) {
                return;
            }
            lastBotPushWakeTime = now;
        }
        boolean wokeAny = false;
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            UserConfig userConfig = UserConfig.getInstance(a);
            if (!userConfig.isClientActivated() || !userConfig.isBot()) {
                continue;
            }
            boolean alreadyActiveForeground;
            synchronized (BOT_KEEPALIVE_LOCK) {
                alreadyActiveForeground = botForegroundResumed[a];
            }
            if (alreadyActiveForeground || (a == UserConfig.selectedAccount && !ApplicationLoader.mainInterfacePaused)) {
                continue;
            }
            ConnectionsManager.getInstance(a).resumeNetworkMaybe();
            MessagesController.getInstance(a).getDifference();
            wokeAny = true;
            if (BuildVars.LOGS_ENABLED) {
                FileLog.d("BotKeepAlive: piggybacked push wakeup for bot account " + a);
            }
        }
        if (wokeAny) {
            KeepAliveJob.startJob();
        }
    }

    public static void showOpenChatByIdDialog(BaseFragment fragment) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        Theme.ResourcesProvider resourcesProvider = fragment.getResourceProvider();

        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(getString(R.string.BotOpenChatById));

        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);

        final EditTextBoldCursor editText = new EditTextBoldCursor(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(dp(52), MeasureSpec.EXACTLY));
            }
        };
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        editText.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        editText.setHintColor(Theme.getColor(Theme.key_windowBackgroundWhiteHintText, resourcesProvider));
        editText.setHeaderHintColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader, resourcesProvider));
        editText.setHintText(getString(R.string.BotOpenChatByIdHint));
        editText.setSingleLine(true);
        editText.setFocusable(true);
        editText.setTransformHintToHeader(true);
        editText.setLineColors(
                Theme.getColor(Theme.key_windowBackgroundWhiteInputField, resourcesProvider),
                Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated, resourcesProvider),
                Theme.getColor(Theme.key_text_RedRegular, resourcesProvider)
        );
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editText.setImeOptions(EditorInfo.IME_ACTION_GO);
        editText.setBackground(null);
        editText.setPadding(0, 0, 0, 0);
        layout.addView(editText, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 52, 24, 4, 24, 0));

        TextView noticeView = new TextView(context);
        noticeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        noticeView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
        noticeView.setText(getString(R.string.BotOpenChatByIdNotice));
        noticeView.setLineSpacing(dp(2), 1.0f);
        layout.addView(noticeView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 10, 24, 4));

        builder.setView(layout);

        Runnable submit = () -> {
            String input = editText.getText() != null ? editText.getText().toString().trim() : "";
            if (TextUtils.isEmpty(input)) {
                return;
            }
            openChatByInput(fragment, input);
        };

        builder.setPositiveButton(getString(R.string.OK), (dialogInterface, i) -> submit.run());
        builder.setNegativeButton(getString(R.string.Cancel), null);
        AlertDialog dialog = builder.create();
        editText.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                dialog.dismiss();
                submit.run();
                return true;
            }
            return false;
        });
        dialog.setOnShowListener(d -> {
            editText.requestFocus();
            AndroidUtilities.showKeyboard(editText);
        });
        fragment.showDialog(dialog);
    }

    public static void openChatByInput(BaseFragment fragment, String rawInput) {
        if (fragment == null || fragment.getParentActivity() == null || TextUtils.isEmpty(rawInput)) {
            return;
        }
        String input = rawInput.trim();
        if (input.startsWith("https://t.me/")) {
            input = input.substring("https://t.me/".length());
        } else if (input.startsWith("http://t.me/")) {
            input = input.substring("http://t.me/".length());
        } else if (input.startsWith("t.me/")) {
            input = input.substring("t.me/".length());
        }
        int slash = input.indexOf('/');
        if (slash > 0) {
            input = input.substring(0, slash);
        }
        if (input.startsWith("@")) {
            input = input.substring(1);
        }
        input = input.trim();
        if (TextUtils.isEmpty(input)) {
            return;
        }

        int currentAccount = fragment.getCurrentAccount();
        MessagesController mc = MessagesController.getInstance(currentAccount);

        if (isSignedInteger(input)) {
            openByNumericId(fragment, currentAccount, input);
        } else {
            mc.openByUserName(input, fragment, 0);
        }
    }

    private static boolean isSignedInteger(String s) {
        if (TextUtils.isEmpty(s)) {
            return false;
        }
        int start = (s.charAt(0) == '-') ? 1 : 0;
        if (start == s.length()) {
            return false;
        }
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private static void openByNumericId(BaseFragment fragment, int currentAccount, String numericStr) {
        MessagesController mc = MessagesController.getInstance(currentAccount);
        MessagesStorage ms = MessagesStorage.getInstance(currentAccount);

        final boolean isChannelPrefixed = numericStr.startsWith("-100") && numericStr.length() > 4;
        final boolean isNegative = numericStr.startsWith("-");
        final long parsedId;
        try {
            if (isChannelPrefixed) {
                parsedId = Long.parseLong(numericStr.substring(4));
            } else if (isNegative) {
                parsedId = Long.parseLong(numericStr.substring(1));
            } else {
                parsedId = Long.parseLong(numericStr);
            }
        } catch (NumberFormatException e) {
            showNotFound(fragment);
            return;
        }
        if (parsedId <= 0) {
            showNotFound(fragment);
            return;
        }

        // 1. Check in-memory cache first
        if (isChannelPrefixed || isNegative) {
            if (mc.getChat(parsedId) != null) {
                openChatFragment(fragment, false, parsedId);
                return;
            }
        } else {
            if (mc.getUser(parsedId) != null) {
                openChatFragment(fragment, true, parsedId);
                return;
            }
            if (mc.getChat(parsedId) != null) {
                openChatFragment(fragment, false, parsedId);
                return;
            }
        }

        final AlertDialog progressDialog = new AlertDialog(fragment.getParentActivity(), AlertDialog.ALERT_TYPE_SPINNER);
        final int[] activeReqId = new int[]{0};
        final boolean[] cancelled = new boolean[]{false};
        progressDialog.setOnCancelListener(d -> {
            cancelled[0] = true;
            if (activeReqId[0] != 0) {
                ConnectionsManager.getInstance(currentAccount).cancelRequest(activeReqId[0], true);
            }
        });
        progressDialog.showDelayed(300);

        // 2. Check local SQLite storage before hitting network
        ms.getStorageQueue().postRunnable(() -> {
            if (cancelled[0]) {
                return;
            }
            TLRPC.User localUser = (!isChannelPrefixed && !isNegative) ? ms.getUser(parsedId) : null;
            TLRPC.Chat localChat = (localUser == null) ? ms.getChat(parsedId) : null;
            AndroidUtilities.runOnUIThread(() -> {
                if (cancelled[0] || fragment.getParentActivity() == null) {
                    return;
                }
                if (localUser != null) {
                    dismissProgress(progressDialog);
                    mc.putUser(localUser, true);
                    openChatFragment(fragment, true, localUser.id);
                    return;
                }
                if (localChat != null) {
                    dismissProgress(progressDialog);
                    mc.putChat(localChat, true);
                    openChatFragment(fragment, false, localChat.id);
                    return;
                }

                // 3. Resolve from network
                if (isChannelPrefixed) {
                    resolveChannel(fragment, currentAccount, parsedId, progressDialog, activeReqId, cancelled, () -> showNotFound(fragment));
                } else if (isNegative) {
                    resolveBasicChat(fragment, currentAccount, parsedId, progressDialog, activeReqId, cancelled, () ->
                            resolveChannel(fragment, currentAccount, parsedId, progressDialog, activeReqId, cancelled, () -> showNotFound(fragment)));
                } else {
                    resolveUser(fragment, currentAccount, parsedId, progressDialog, activeReqId, cancelled, () ->
                            resolveBasicChat(fragment, currentAccount, parsedId, progressDialog, activeReqId, cancelled, () ->
                                    resolveChannel(fragment, currentAccount, parsedId, progressDialog, activeReqId, cancelled, () -> showNotFound(fragment))));
                }
            });
        });
    }

    private static void resolveUser(BaseFragment fragment, int currentAccount, long userId,
                                    AlertDialog progressDialog, int[] activeReqId, boolean[] cancelled, Runnable onFailed) {
        TLRPC.TL_users_getUsers req = new TLRPC.TL_users_getUsers();
        TLRPC.TL_inputUser inputUser = new TLRPC.TL_inputUser();
        inputUser.user_id = userId;
        inputUser.access_hash = 0;
        req.id.add(inputUser);
        activeReqId[0] = ConnectionsManager.getInstance(currentAccount).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (cancelled[0] || fragment.getParentActivity() == null) {
                return;
            }
            if (response instanceof Vector) {
                Vector<?> vector = (Vector<?>) response;
                for (Object obj : vector.objects) {
                    if (obj instanceof TLRPC.User && !(obj instanceof TLRPC.TL_userEmpty)) {
                        TLRPC.User user = (TLRPC.User) obj;
                        MessagesController.getInstance(currentAccount).putUser(user, false);
                        MessagesStorage.getInstance(currentAccount).putUsersAndChats(new ArrayList<>(Collections.singletonList(user)), null, true, true);
                        dismissProgress(progressDialog);
                        openChatFragment(fragment, true, user.id);
                        return;
                    }
                }
            }
            onFailed.run();
        }), ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    private static void resolveBasicChat(BaseFragment fragment, int currentAccount, long chatId,
                                         AlertDialog progressDialog, int[] activeReqId, boolean[] cancelled, Runnable onFailed) {
        TLRPC.TL_messages_getChats req = new TLRPC.TL_messages_getChats();
        req.id.add(chatId);
        activeReqId[0] = ConnectionsManager.getInstance(currentAccount).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (cancelled[0] || fragment.getParentActivity() == null) {
                return;
            }
            if (response instanceof TLRPC.messages_Chats) {
                TLRPC.messages_Chats chats = (TLRPC.messages_Chats) response;
                for (TLRPC.Chat chat : chats.chats) {
                    if (chat != null && !(chat instanceof TLRPC.TL_chatEmpty)) {
                        MessagesController.getInstance(currentAccount).putChat(chat, false);
                        MessagesStorage.getInstance(currentAccount).putUsersAndChats(null, new ArrayList<>(Collections.singletonList(chat)), true, true);
                        dismissProgress(progressDialog);
                        openChatFragment(fragment, false, chat.id);
                        return;
                    }
                }
            }
            onFailed.run();
        }), ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    private static void resolveChannel(BaseFragment fragment, int currentAccount, long channelId,
                                       AlertDialog progressDialog, int[] activeReqId, boolean[] cancelled, Runnable onFailed) {
        TLRPC.TL_channels_getChannels req = new TLRPC.TL_channels_getChannels();
        TLRPC.TL_inputChannel inputChannel = new TLRPC.TL_inputChannel();
        inputChannel.channel_id = channelId;
        inputChannel.access_hash = 0;
        req.id.add(inputChannel);
        activeReqId[0] = ConnectionsManager.getInstance(currentAccount).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (cancelled[0] || fragment.getParentActivity() == null) {
                return;
            }
            if (response instanceof TLRPC.messages_Chats) {
                TLRPC.messages_Chats chats = (TLRPC.messages_Chats) response;
                for (TLRPC.Chat chat : chats.chats) {
                    if (chat != null && !(chat instanceof TLRPC.TL_chatEmpty)) {
                        MessagesController.getInstance(currentAccount).putChat(chat, false);
                        MessagesStorage.getInstance(currentAccount).putUsersAndChats(null, new ArrayList<>(Collections.singletonList(chat)), true, true);
                        dismissProgress(progressDialog);
                        openChatFragment(fragment, false, chat.id);
                        return;
                    }
                }
            }
            dismissProgress(progressDialog);
            onFailed.run();
        }), ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    private static void dismissProgress(AlertDialog dialog) {
        try {
            dialog.dismiss();
        } catch (Exception ignore) {
        }
    }

    private static void openChatFragment(BaseFragment fragment, boolean isUser, long id) {
        if (fragment.getParentActivity() == null) {
            return;
        }
        Bundle args = new Bundle();
        if (isUser) {
            args.putLong("user_id", id);
        } else {
            args.putLong("chat_id", id);
        }
        fragment.presentFragment(new ChatActivity(args));
    }

    private static void showNotFound(BaseFragment fragment) {
        if (fragment.getParentActivity() == null) {
            return;
        }
        BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.BotChatNotFound)).show();
    }

    // --- Bot Free Official Standard Reactions ---

    private static final String[] BOT_STANDARD_REACTIONS = new String[]{
            "👍", "👎", "❤", "🔥", "🥰", "👏", "😁", "🤔", "🤯", "😱", "🤬", "😢", "🎉", "🤩", "🤮", "💩",
            "🙏", "👌", "🕊", "🤡", "🥱", "🥴", "😍", "🐳", "❤‍🔥", "🌚", "🌭", "💯", "🤣", "⚡", "🍌", "🏆",
            "💔", "🤨", "😐", "🍓", "🍾", "💋", "🖕", "😈", "😴", "😭", "🤓", "👻", "👨‍💻", "👀", "🎃", "🙈",
            "😇", "😨", "🤝", "✍", "🤗", "🫡", "🎅", "🎄", "☃", "💅", "🤪", "🗿", "🆒", "💘", "🙉", "🦄",
            "😘", "💊", "🙊", "😎", "👾", "🤷‍♂", "🤷", "🤷‍♀", "😡"
    };

    private static final Set<String> BOT_STANDARD_REACTION_SET = new HashSet<>();
    private static List<TLRPC.TL_availableReaction> fallbackBotReactionsList;
    private static HashMap<String, TLRPC.TL_availableReaction> fallbackBotReactionsMap;

    static {
        for (String emoji : BOT_STANDARD_REACTIONS) {
            BOT_STANDARD_REACTION_SET.add(normalizeReactionEmoji(emoji));
        }
    }

    public static String normalizeReactionEmoji(String emoticon) {
        return emoticon == null ? "" : emoticon.replace("\uFE0F", "");
    }

    public static boolean isFreeBotStandardReaction(String emoticon) {
        return !TextUtils.isEmpty(emoticon) && BOT_STANDARD_REACTION_SET.contains(normalizeReactionEmoji(emoticon));
    }

    private static synchronized void ensureFallbackBotReactions() {
        if (fallbackBotReactionsList != null) {
            return;
        }
        ArrayList<TLRPC.TL_availableReaction> list = new ArrayList<>(BOT_STANDARD_REACTIONS.length);
        HashMap<String, TLRPC.TL_availableReaction> map = new HashMap<>(BOT_STANDARD_REACTIONS.length * 2);
        for (int i = 0; i < BOT_STANDARD_REACTIONS.length; i++) {
            String emoji = BOT_STANDARD_REACTIONS[i];
            TLRPC.TL_availableReaction r = new TLRPC.TL_availableReaction();
            r.reaction = emoji;
            r.title = emoji;
            r.inactive = false;
            r.premium = false;
            r.positionInList = i;
            list.add(r);
            map.put(emoji, r);
            if (i < 16) {
                org.telegram.messenger.Emoji.preloadEmoji(emoji);
            }
        }
        fallbackBotReactionsList = Collections.unmodifiableList(list);
        fallbackBotReactionsMap = map;
    }

    /**
     * Returns only official, free, non-inactive standard reactions usable by bots.
     * Uses local Emoji drawables (null TGS document refs) so bots never fail on
     * cross-account file_references or render blank/grey circles in the picker.
     */
    public static List<TLRPC.TL_availableReaction> getBotAvailableReactions(int botAccount) {
        ensureFallbackBotReactions();
        return fallbackBotReactionsList;
    }

    public static HashMap<String, TLRPC.TL_availableReaction> getBotReactionsMap(int botAccount) {
        ensureFallbackBotReactions();
        return fallbackBotReactionsMap;
    }

    public static Drawable getReactionEmojiDrawable(String emoticon, int insetDp) {
        if (TextUtils.isEmpty(emoticon)) {
            return null;
        }
        Drawable d = org.telegram.messenger.Emoji.getEmojiBigDrawable(emoticon);
        if (d instanceof org.telegram.messenger.Emoji.EmojiDrawable) {
            ((org.telegram.messenger.Emoji.EmojiDrawable) d).fullSize = false;
        }
        if (d != null && insetDp > 0) {
            return new InsetDrawable(d, dp(insetDp));
        }
        return d;
    }

    private static boolean sameReaction(TLRPC.Reaction a, TLRPC.Reaction b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        if (a instanceof TLRPC.TL_reactionEmoji && b instanceof TLRPC.TL_reactionEmoji) {
            return normalizeReactionEmoji(((TLRPC.TL_reactionEmoji) a).emoticon)
                    .equals(normalizeReactionEmoji(((TLRPC.TL_reactionEmoji) b).emoticon));
        }
        if (a instanceof TLRPC.TL_reactionCustomEmoji && b instanceof TLRPC.TL_reactionCustomEmoji) {
            return ((TLRPC.TL_reactionCustomEmoji) a).document_id == ((TLRPC.TL_reactionCustomEmoji) b).document_id;
        }
        return a instanceof TLRPC.TL_reactionPaid && b instanceof TLRPC.TL_reactionPaid;
    }

    private static TLRPC.ReactionCount findReactionCount(TLRPC.MessageReactions mr, TLRPC.Reaction target) {
        if (mr == null || mr.results == null || target == null) {
            return null;
        }
        for (int i = 0; i < mr.results.size(); i++) {
            TLRPC.ReactionCount rc = mr.results.get(i);
            if (rc != null && sameReaction(rc.reaction, target)) {
                return rc;
            }
        }
        return null;
    }

    /**
     * Converts Telegram bot-only reaction updates (updateBotMessageReaction / updateBotMessageReactions)
     * into a standard TL_updateMessageReactions merged with locally cached message reactions.
     * Must be called on stageQueue (same thread as MessagesController.processUpdateArray).
     */
    public static TL_update.TL_updateMessageReactions convertBotReactionUpdate(int currentAccount, TLRPC.Update baseUpdate) {
        if (baseUpdate instanceof TL_bot_updates.TL_updateBotMessageReactions) {
            TL_bot_updates.TL_updateBotMessageReactions upd = (TL_bot_updates.TL_updateBotMessageReactions) baseUpdate;
            if (upd.peer == null) {
                return null;
            }
            long dialogId = MessageObject.getPeerId(upd.peer);
            TLRPC.Message existingMsg = MessagesStorage.getInstance(currentAccount).getMessage(dialogId, upd.msg_id);
            TLRPC.MessageReactions existingReactions = existingMsg != null ? existingMsg.reactions : null;

            TLRPC.TL_messageReactions mr = new TLRPC.TL_messageReactions();
            mr.results = new ArrayList<>();
            if (upd.reactions != null) {
                for (int i = 0; i < upd.reactions.size(); i++) {
                    TLRPC.ReactionCount incoming = upd.reactions.get(i);
                    if (incoming == null || incoming.reaction == null || incoming.count <= 0) {
                        continue;
                    }
                    TLRPC.ReactionCount prev = findReactionCount(existingReactions, incoming.reaction);
                    if (prev != null && prev.chosen) {
                        incoming.chosen = true;
                        incoming.flags |= 1;
                        incoming.chosen_order = prev.chosen_order;
                    }
                    mr.results.add(incoming);
                }
            }
            TL_update.TL_updateMessageReactions synthetic = new TL_update.TL_updateMessageReactions();
            synthetic.peer = upd.peer;
            synthetic.msg_id = upd.msg_id;
            synthetic.reactions = mr;
            synthetic.updateUnreadState = false;
            return synthetic;
        }

        if (baseUpdate instanceof TL_bot_updates.TL_updateBotMessageReaction) {
            TL_bot_updates.TL_updateBotMessageReaction upd = (TL_bot_updates.TL_updateBotMessageReaction) baseUpdate;
            if (upd.peer == null) {
                return null;
            }
            long dialogId = MessageObject.getPeerId(upd.peer);
            long actorId = upd.actor != null ? MessageObject.getPeerId(upd.actor) : 0;
            long selfId = UserConfig.getInstance(currentAccount).getClientUserId();
            boolean isSelf = actorId != 0 && actorId == selfId;

            TLRPC.Message existingMsg = MessagesStorage.getInstance(currentAccount).getMessage(dialogId, upd.msg_id);
            TLRPC.TL_messageReactions mr;
            if (existingMsg != null && existingMsg.reactions instanceof TLRPC.TL_messageReactions) {
                mr = (TLRPC.TL_messageReactions) existingMsg.reactions;
            } else {
                mr = new TLRPC.TL_messageReactions();
                if (existingMsg != null && existingMsg.reactions != null) {
                    if (existingMsg.reactions.results != null) {
                        mr.results.addAll(existingMsg.reactions.results);
                    }
                    if (existingMsg.reactions.recent_reactions != null) {
                        mr.recent_reactions.addAll(existingMsg.reactions.recent_reactions);
                    }
                }
            }
            mr.can_see_list = true;
            mr.flags |= 4;

            if (upd.old_reactions != null) {
                for (int i = 0; i < upd.old_reactions.size(); i++) {
                    TLRPC.Reaction oldR = upd.old_reactions.get(i);
                    if (oldR == null) {
                        continue;
                    }
                    boolean removedRecent = false;
                    if (actorId != 0 && mr.recent_reactions != null) {
                        for (int j = 0; j < mr.recent_reactions.size(); j++) {
                            TLRPC.MessagePeerReaction pr = mr.recent_reactions.get(j);
                            if (pr != null && pr.peer_id != null && MessageObject.getPeerId(pr.peer_id) == actorId && sameReaction(pr.reaction, oldR)) {
                                mr.recent_reactions.remove(j);
                                removedRecent = true;
                                j--;
                            }
                        }
                    }
                    TLRPC.ReactionCount rc = findReactionCount(mr, oldR);
                    if (rc != null) {
                        if (isSelf) {
                            if (rc.chosen) {
                                rc.chosen = false;
                                rc.flags &= ~1;
                                rc.count--;
                            }
                        } else if (removedRecent || rc.count > 0) {
                            rc.count--;
                        }
                        if (rc.count <= 0) {
                            mr.results.remove(rc);
                        }
                    }
                }
            }

            if (upd.new_reactions != null) {
                for (int i = 0; i < upd.new_reactions.size(); i++) {
                    TLRPC.Reaction newR = upd.new_reactions.get(i);
                    if (newR == null) {
                        continue;
                    }
                    boolean alreadyTrackedForActor = false;
                    if (actorId != 0 && mr.recent_reactions != null) {
                        for (int j = 0; j < mr.recent_reactions.size(); j++) {
                            TLRPC.MessagePeerReaction pr = mr.recent_reactions.get(j);
                            if (pr != null && pr.peer_id != null && MessageObject.getPeerId(pr.peer_id) == actorId && sameReaction(pr.reaction, newR)) {
                                alreadyTrackedForActor = true;
                                break;
                            }
                        }
                    }
                    TLRPC.ReactionCount rc = findReactionCount(mr, newR);
                    if (isSelf) {
                        if (rc == null) {
                            rc = new TLRPC.TL_reactionCount();
                            rc.reaction = newR;
                            rc.count = 1;
                            rc.chosen = true;
                            rc.flags |= 1;
                            mr.results.add(rc);
                        } else if (!rc.chosen) {
                            rc.chosen = true;
                            rc.flags |= 1;
                            rc.count++;
                        }
                    } else if (!alreadyTrackedForActor) {
                        if (rc == null) {
                            rc = new TLRPC.TL_reactionCount();
                            rc.reaction = newR;
                            rc.count = 1;
                            mr.results.add(rc);
                        } else {
                            rc.count++;
                        }
                    }
                    if (upd.actor != null && !alreadyTrackedForActor) {
                        TLRPC.TL_messagePeerReaction pr = new TLRPC.TL_messagePeerReaction();
                        pr.peer_id = upd.actor;
                        pr.date = upd.date;
                        pr.reaction = newR;
                        mr.recent_reactions.add(0, pr);
                        while (mr.recent_reactions.size() > 10) {
                            mr.recent_reactions.remove(mr.recent_reactions.size() - 1);
                        }
                    }
                }
            }

            if (!mr.recent_reactions.isEmpty()) {
                mr.flags |= 2;
            } else {
                mr.flags &= ~2;
            }

            TL_update.TL_updateMessageReactions synthetic = new TL_update.TL_updateMessageReactions();
            synthetic.peer = upd.peer;
            synthetic.msg_id = upd.msg_id;
            synthetic.reactions = mr;
            synthetic.updateUnreadState = false;
            return synthetic;
        }
        return null;
    }

    // --- Bot Local Sticker Packs ---

    public static final String SAMPLE_BOT_STICKER_PACK = "Animals";

    public static String parseStickerPackShortName(String raw) {
        if (TextUtils.isEmpty(raw)) {
            return null;
        }
        String s = raw.trim();
        if (s.startsWith("https://")) {
            s = s.substring(8);
        } else if (s.startsWith("http://")) {
            s = s.substring(7);
        } else if (s.startsWith("tg://addstickers?set=")) {
            s = s.substring("tg://addstickers?set=".length());
        }
        String lower = s.toLowerCase(Locale.US);
        int idx = lower.indexOf("addstickers/");
        if (idx >= 0) {
            s = s.substring(idx + "addstickers/".length());
        }
        int q = s.indexOf('?');
        if (q >= 0) {
            s = s.substring(0, q);
        }
        int h = s.indexOf('#');
        if (h >= 0) {
            s = s.substring(0, h);
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        s = s.trim();
        if (TextUtils.isEmpty(s) || !s.matches("[A-Za-z0-9_]+")) {
            return null;
        }
        return s;
    }

    public static void openStickerPackPreview(Context context, BaseFragment fragment, Theme.ResourcesProvider resourcesProvider, String shortName) {
        if (context == null || TextUtils.isEmpty(shortName)) {
            return;
        }
        TLRPC.TL_inputStickerSetShortName inputSet = new TLRPC.TL_inputStickerSetShortName();
        inputSet.short_name = shortName;
        StickersAlert alert = new StickersAlert(context, fragment, inputSet, null, null, resourcesProvider, false);
        alert.show();
    }

    public static void showAddStickerPackDialog(Context context, BaseFragment fragment, Theme.ResourcesProvider resourcesProvider) {
        Context dialogContext = fragment != null && fragment.getParentActivity() != null ? fragment.getParentActivity() : context;
        if (dialogContext == null) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(dialogContext, resourcesProvider);
        builder.setTitle(getString(R.string.BotAddStickerPack));

        LinearLayout layout = new LinearLayout(dialogContext);
        layout.setOrientation(LinearLayout.VERTICAL);

        final EditTextBoldCursor editText = new EditTextBoldCursor(dialogContext) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(dp(52), MeasureSpec.EXACTLY));
            }
        };
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        editText.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        editText.setHintColor(Theme.getColor(Theme.key_windowBackgroundWhiteHintText, resourcesProvider));
        editText.setHeaderHintColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader, resourcesProvider));
        editText.setHintText(getString(R.string.BotAddStickerPackHint));
        editText.setSingleLine(true);
        editText.setFocusable(true);
        editText.setTransformHintToHeader(true);
        editText.setLineColors(
                Theme.getColor(Theme.key_windowBackgroundWhiteInputField, resourcesProvider),
                Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated, resourcesProvider),
                Theme.getColor(Theme.key_text_RedRegular, resourcesProvider)
        );
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editText.setImeOptions(EditorInfo.IME_ACTION_GO);
        editText.setBackground(null);
        editText.setPadding(0, 0, 0, 0);
        layout.addView(editText, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 52, 24, 4, 24, 0));

        TextView noticeView = new TextView(dialogContext);
        noticeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        noticeView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
        noticeView.setText(getString(R.string.BotAddStickerPackNotice));
        noticeView.setLineSpacing(dp(2), 1.0f);
        layout.addView(noticeView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 10, 24, 4));

        builder.setView(layout);

        Runnable submit = () -> {
            String raw = editText.getText() != null ? editText.getText().toString() : "";
            String shortName = parseStickerPackShortName(raw);
            if (shortName == null) {
                if (fragment != null) {
                    BulletinFactory.of(fragment).createErrorBulletin(getString(R.string.BotStickerPackInvalid)).show();
                }
                return;
            }
            openStickerPackPreview(dialogContext, fragment, resourcesProvider, shortName);
        };

        builder.setPositiveButton(getString(R.string.OK), (d, w) -> submit.run());
        builder.setNegativeButton(getString(R.string.Cancel), null);
        AlertDialog dialog = builder.create();
        editText.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                dialog.dismiss();
                submit.run();
                return true;
            }
            return false;
        });
        dialog.setOnShowListener(d -> {
            editText.requestFocus();
            AndroidUtilities.showKeyboard(editText);
        });
        if (fragment != null) {
            fragment.showDialog(dialog);
        } else {
            dialog.show();
        }
    }

    public static View createBotEmptyStickersView(Context context, BaseFragment fragment, Theme.ResourcesProvider resourcesProvider) {
        FrameLayout root = new FrameLayout(context);
        root.setPadding(dp(20), dp(6), dp(20), dp(82));

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setGravity(Gravity.CENTER_HORIZONTAL);

        ImageView icon = new ImageView(context);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setImageResource(R.drawable.stickers_empty);
        icon.setColorFilter(Theme.getColor(Theme.key_chat_emojiPanelEmptyText, resourcesProvider), PorterDuff.Mode.MULTIPLY);
        container.addView(icon, LayoutHelper.createLinear(38, 38, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 8));

        TextView title = new TextView(context);
        title.setText(getString(R.string.BotStickersEmptyTitle));
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        title.setTypeface(AndroidUtilities.bold());
        title.setGravity(Gravity.CENTER);
        title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
        container.addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 4));

        TextView subtitle = new TextView(context);
        subtitle.setText(getString(R.string.BotStickersEmptyHint));
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setLineSpacing(dp(1.5f), 1.0f);
        subtitle.setTextColor(Theme.getColor(Theme.key_chat_emojiPanelEmptyText, resourcesProvider));
        container.addView(subtitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 6, 0, 6, 12));

        LinearLayout buttonsRow = new LinearLayout(context);
        buttonsRow.setOrientation(LinearLayout.HORIZONTAL);
        buttonsRow.setGravity(Gravity.CENTER);

        TextView addBtn = new TextView(context);
        addBtn.setText(getString(R.string.BotAddStickerPack));
        addBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        addBtn.setTypeface(AndroidUtilities.bold());
        addBtn.setGravity(Gravity.CENTER);
        addBtn.setPadding(dp(16), dp(9), dp(16), dp(9));
        addBtn.setTextColor(Theme.getColor(Theme.key_featuredStickers_buttonText, resourcesProvider));
        addBtn.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                dp(18),
                Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider),
                Theme.getColor(Theme.key_featuredStickers_addButtonPressed, resourcesProvider)
        ));
        ScaleStateListAnimator.apply(addBtn);
        addBtn.setOnClickListener(v -> showAddStickerPackDialog(context, fragment, resourcesProvider));
        buttonsRow.addView(addBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 8, 0));

        TextView sampleBtn = new TextView(context);
        sampleBtn.setText(getString(R.string.BotStickersTrySample));
        sampleBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        sampleBtn.setTypeface(AndroidUtilities.bold());
        sampleBtn.setGravity(Gravity.CENTER);
        sampleBtn.setPadding(dp(16), dp(9), dp(16), dp(9));
        int accent = Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider);
        sampleBtn.setTextColor(accent);
        sampleBtn.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                dp(18),
                Theme.multAlpha(accent, 0.12f),
                Theme.multAlpha(accent, 0.22f)
        ));
        ScaleStateListAnimator.apply(sampleBtn);
        sampleBtn.setOnClickListener(v -> openStickerPackPreview(context, fragment, resourcesProvider, SAMPLE_BOT_STICKER_PACK));
        buttonsRow.addView(sampleBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        container.addView(buttonsRow, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        root.addView(container, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER));
        return root;
    }
}
