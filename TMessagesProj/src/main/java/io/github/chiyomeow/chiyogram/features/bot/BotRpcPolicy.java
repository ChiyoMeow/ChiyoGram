package io.github.chiyomeow.chiyogram.features.bot;

import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.tgnet.tl.TL_bots;
import org.telegram.tgnet.tl.TL_stars;
import org.telegram.tgnet.tl.TL_stories;
import org.telegram.tgnet.tl.TL_wallet;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * RPC filter policy blocking user-only Telegram methods when signed in as a bot account.
 */
public final class BotRpcPolicy {

    private static final Set<Class<?>> BLOCKED_BOT_RPCS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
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
    )));

    private BotRpcPolicy() {
    }

    public static boolean isBlockedForBot(TLObject object) {
        return object != null && BLOCKED_BOT_RPCS.contains(object.getClass());
    }
}
