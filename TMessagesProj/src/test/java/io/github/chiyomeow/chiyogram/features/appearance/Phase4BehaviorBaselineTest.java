package io.github.chiyomeow.chiyogram.features.appearance;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.tgnet.tl.TL_stories;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.chiyomeow.chiyogram.features.appearance.navigation.MainTabsHelper;
import io.github.chiyomeow.chiyogram.features.messages.LinkPreviewRewriter;
import io.github.chiyomeow.chiyogram.integrations.telegram.RpcErrorToastHelper;
import tw.nekomimi.nekogram.ui.icons.SolarIcons;

/**
 * Step 4.0 offline JVM behavior baseline capturing current legacy behavior before Phase 4
 * migrations begin.
 */
public class Phase4BehaviorBaselineTest {

    @Test
    public void pagePreviewRulesRewriteXAndTwitterPathsOnly() {
        LinkPreviewRewriter helper = LinkPreviewRewriter.getInstance();

        // Bare domains and query-only URLs without a trailing slash stay untouched.
        assertEquals("https://x.com", helper.rewrite("https://x.com"));
        assertEquals("https://x.com?q=1", helper.rewrite("https://x.com?q=1"));
        assertEquals("https://twitter.com", helper.rewrite("https://twitter.com"));
        assertEquals("https://notx.com/status/1", helper.rewrite("https://notx.com/status/1"));
        assertEquals("", helper.rewrite(null));

        // Paths with http/https, www/mobile subdomains, mixed case, and query params rewrite to fixupx.com.
        assertEquals(
                "https://fixupx.com/user/status/123?s=20",
                helper.rewrite("https://x.com/user/status/123?s=20")
        );
        assertEquals(
                "https://fixupx.com/user/status/456",
                helper.rewrite("http://mobile.twitter.com/user/status/456")
        );
        assertEquals(
                "Check https://fixupx.com/a/b and https://fixupx.com/c",
                helper.rewrite("Check HTTPS://WWW.X.COM/a/b and https://www.twitter.com/c")
        );
    }

    @Test
    public void mainTabsNormalizeSettingsPenultimateAmongVisibleTabs() {
        // Default visible tabs (calls hidden): settings sits penultimate right before profile.
        List<String> order = new ArrayList<>(Arrays.asList(
                MainTabsHelper.TAB_SETTINGS,
                MainTabsHelper.TAB_CHATS,
                MainTabsHelper.TAB_CONTACTS,
                MainTabsHelper.TAB_CALLS,
                MainTabsHelper.TAB_PROFILE
        ));
        Set<String> hidden = Collections.singleton(MainTabsHelper.TAB_CALLS);
        MainTabsHelper.normalizeSettingsPosition(order, hidden);
        assertEquals(
                Arrays.asList(
                        MainTabsHelper.TAB_CHATS,
                        MainTabsHelper.TAB_CONTACTS,
                        MainTabsHelper.TAB_CALLS,
                        MainTabsHelper.TAB_SETTINGS,
                        MainTabsHelper.TAB_PROFILE
                ),
                order
        );

        // When profile and calls are hidden, last visible tab is contacts -> settings sits right before contacts.
        List<String> orderNoProfile = new ArrayList<>(Arrays.asList(
                MainTabsHelper.TAB_CHATS,
                MainTabsHelper.TAB_CONTACTS,
                MainTabsHelper.TAB_SETTINGS,
                MainTabsHelper.TAB_CALLS,
                MainTabsHelper.TAB_PROFILE
        ));
        Set<String> hiddenProfileAndCalls = new HashSet<>(Arrays.asList(
                MainTabsHelper.TAB_CALLS,
                MainTabsHelper.TAB_PROFILE
        ));
        MainTabsHelper.normalizeSettingsPosition(orderNoProfile, hiddenProfileAndCalls);
        assertEquals(
                Arrays.asList(
                        MainTabsHelper.TAB_CHATS,
                        MainTabsHelper.TAB_SETTINGS,
                        MainTabsHelper.TAB_CONTACTS,
                        MainTabsHelper.TAB_CALLS,
                        MainTabsHelper.TAB_PROFILE
                ),
                orderNoProfile
        );

        // Settings itself is hideable (only chats is permanently visible); hidden set is preserved untouched.
        Set<String> hiddenSettings = new HashSet<>(Arrays.asList(
                MainTabsHelper.TAB_SETTINGS,
                MainTabsHelper.TAB_CALLS
        ));
        List<String> orderWithHiddenSettings = new ArrayList<>(MainTabsHelper.ALL_TABS);
        MainTabsHelper.normalizeSettingsPosition(orderWithHiddenSettings, hiddenSettings);
        assertEquals(5, orderWithHiddenSettings.size());
    }

    @Test
    public void rpcErrorToastHelperFormatsLegacyAndModernTlMethodNamesSafely() {
        // Legacy TLRPC$TL_messages_getHistory -> "messages.getHistory"
        TLRPC.TL_messages_getHistory legacyReq = new TLRPC.TL_messages_getHistory();
        assertEquals("messages.getHistory", RpcErrorToastHelper.getMethodName(legacyReq));

        // Modern TL_account$getWebPagePreview -> "account.getWebPagePreview" (no longer truncated!)
        TL_account.getWebPagePreview modernReq = new TL_account.getWebPagePreview();
        assertEquals("account.getWebPagePreview", RpcErrorToastHelper.getMethodName(modernReq));

        // Modern nested class whose inner name repeats the namespace prefix avoids double prefix.
        TL_stories.TL_stories_getAllStories storiesReq = new TL_stories.TL_stories_getAllStories();
        assertEquals("stories.getAllStories", RpcErrorToastHelper.getMethodName(storiesReq));

        // Direct string edge cases: top-level TL_, no '$', null, and Object.toString() suffix.
        assertEquals("account.getAuthorizations",
                RpcErrorToastHelper.formatMethodClassName("org.telegram.tgnet.tl.TL_account$TL_getAuthorizations@1a2b3c"));
        assertEquals("ping",
                RpcErrorToastHelper.formatMethodClassName("org.telegram.tgnet.TLRPC$TL_ping"));
        assertEquals("TLObject", RpcErrorToastHelper.getMethodName(new TLObject()));
        assertEquals("unknown", RpcErrorToastHelper.getMethodName(null));
        assertEquals("unknown", RpcErrorToastHelper.formatMethodClassName(""));

        // Toast suppression guard.
        assertTrue(RpcErrorToastHelper.shouldSuppressToast("FILE_REFERENCE_EXPIRED"));
        assertFalse(RpcErrorToastHelper.shouldSuppressToast("FLOOD_WAIT_30"));
        assertFalse(RpcErrorToastHelper.shouldSuppressToast(null));
    }

    @Test
    public void solarIconsBaselineResolvesKnownDuplicateKeysAndPassesThroughUnknown() {
        assertEquals(R.drawable.msg_ask_question_solar,
                SolarIcons.Companion.getConversion(R.drawable.msg2_ask_question));
        assertEquals(R.drawable.msg_autodelete_solar,
                SolarIcons.Companion.getConversion(R.drawable.msg_autodelete));
        assertEquals(R.drawable.msg_videocall_solar,
                SolarIcons.Companion.getConversion(R.drawable.msg2_videocall));
        assertEquals(R.drawable.arrow_more_solar,
                SolarIcons.Companion.getConversion(R.drawable.arrow_more));

        // Unknown drawable IDs pass through unchanged.
        assertEquals(-999999, SolarIcons.Companion.getConversion(-999999));
    }
}
