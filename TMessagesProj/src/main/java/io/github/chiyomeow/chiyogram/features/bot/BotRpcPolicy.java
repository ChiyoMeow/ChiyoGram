package io.github.chiyomeow.chiyogram.features.bot;

import org.telegram.tgnet.TLObject;
import org.telegram.tlgen.*;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * RPC filter policy blocking user-only Telegram methods when signed in as a bot account.
 */
public final class BotRpcPolicy {

    private static final Set<Class<?>> BLOCKED_BOT_RPCS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            TLMethod_account_getAutoDownloadSettings.class,
            TLMethod_contacts_getBirthdays.class,
            TLMethod_account_getContactSignUpNotification.class,
            TLMethod_account_getDefaultProfilePhotoEmojis.class,
            TLMethod_account_getGlobalPrivacySettings.class,
            TLMethod_account_getNotifySettings.class,
            TLMethod_account_getReactionsNotifySettings.class,
            TLMethod_users_getRequirementsToContact.class,
            TLMethod_account_getSavedRingtones.class,
            TLMethod_account_getThemes.class,
            TLMethod_account_getWebBrowserSettings.class,
            TLMethod_account_registerDevice.class,
            TLMethod_account_unregisterDevice.class,
            TLMethod_account_updateStatus.class,
            TLMethod_bots_getBotRecommendations.class,
            TLMethod_stories_getAllReadPeerStories.class,
            TLMethod_stories_getAllStories.class,
            TLMethod_stories_getPeerMaxIDs.class,
            TLMethod_stories_getAlbums.class,
            TLMethod_premium_getBoostsStatus.class,
            TLMethod_payments_getStarsStatus.class,
            TLMethod_payments_getStarGiftCollections.class,
            TLMethod_wallet_getExistingWaltBalance.class,
            TLMethod_wallet_getGaslessInfo.class,
            TLMethod_wallet_getState.class,
            TLMethod_wallet_tonConnectGetSessions.class,
            TLMethod_channels_getChannelRecommendations.class,
            TLMethod_channels_getSendAs.class,
            TLMethod_channels_readHistory.class,
            TLMethod_channels_readMessageContents.class,
            TLMethod_contacts_getBlocked.class,
            TLMethod_contacts_getContacts.class,
            TLMethod_contacts_getTopPeers.class,
            TLMethod_help_getAppConfig.class,
            TLMethod_help_getInviteText.class,
            TLMethod_help_getPeerColors.class,
            TLMethod_help_getPromoData.class,
            TLMethod_help_getTermsOfServiceUpdate.class,
            TLMethod_help_getTimezonesList.class,
            TLMethod_help_saveAppLog.class,
            TLMethod_langpack_getLangPack.class,
            TLMethod_langpack_getLanguages.class,
            TLMethod_messages_getAllStickers.class,
            TLMethod_messages_getAttachMenuBots.class,
            TLMethod_messages_getAvailableEffects.class,
            TLMethod_messages_getAvailableReactions.class,
            TLMethod_messages_getDefaultTagReactions.class,
            TLMethod_messages_getDialogFilters.class,
            TLMethod_messages_getDialogs.class,
            TLMethod_messages_getEmojiKeywords.class,
            TLMethod_messages_getEmojiStickers.class,
            TLMethod_messages_getFavedStickers.class,
            TLMethod_messages_getHistory.class,
            TLMethod_messages_getMaskStickers.class,
            TLMethod_messages_getMessageReactionsList.class,
            TLMethod_messages_getMessageReadParticipants.class,
            TLMethod_messages_getMessagesReactions.class,
            TLMethod_messages_getMessagesViews.class,
            TLMethod_messages_getOnlines.class,
            TLMethod_messages_getOutboxReadDate.class,
            TLMethod_messages_getPeerDialogs.class,
            TLMethod_messages_getPeerSettings.class,
            TLMethod_messages_getPinnedDialogs.class,
            TLMethod_messages_getQuickReplies.class,
            TLMethod_messages_getRecentReactions.class,
            TLMethod_messages_getSavedDialogs.class,
            TLMethod_messages_getSavedHistory.class,
            TLMethod_messages_getSavedReactionTags.class,
            TLMethod_messages_getScheduledHistory.class,
            TLMethod_messages_getSearchCounters.class,
            TLMethod_messages_getSearchResultsPositions.class,
            TLMethod_messages_getStickers.class,
            TLMethod_messages_getTopReactions.class,
            TLMethod_messages_getTranscriptionModels.class,
            TLMethod_messages_getUnreadMentions.class,
            TLMethod_messages_installStickerSet.class,
            TLMethod_messages_readDiscussion.class,
            TLMethod_messages_readEncryptedHistory.class,
            TLMethod_messages_readHistory.class,
            TLMethod_messages_readMentions.class,
            TLMethod_messages_readMessageContents.class,
            TLMethod_messages_readPollVotes.class,
            TLMethod_messages_readReactions.class,
            TLMethod_messages_readSavedHistory.class,
            TLMethod_messages_search.class,
            TLMethod_messages_uninstallStickerSet.class,
            TLMethod_messages_reportMessagesDelivery.class
    )));

    private BotRpcPolicy() {
    }

    public static boolean isBlockedForBot(TLObject object) {
        return object != null && BLOCKED_BOT_RPCS.contains(object.getClass());
    }
}
