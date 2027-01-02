package io.github.chiyomeow.chiyogram.features.appearance;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.tlgen.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.chiyomeow.chiyogram.features.appearance.icons.SolarIconMap;
import io.github.chiyomeow.chiyogram.features.appearance.navigation.MainTabsHelper;
import io.github.chiyomeow.chiyogram.features.messages.LinkPreviewRewriter;
import io.github.chiyomeow.chiyogram.integrations.telegram.RpcErrorToastHelper;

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
        // Generated TLMethod_messages_getHistory -> "messages.getHistory" via TLObject.getName()
        TLMethod_messages_getHistory legacyReq = new TLMethod_messages_getHistory();
        assertEquals("messages.getHistory", RpcErrorToastHelper.getMethodName(legacyReq));

        // Generated TLMethod_messages_getWebPagePreview & TLMethod_account_getAuthorizations
        TLMethod_messages_getWebPagePreview webPreviewReq = new TLMethod_messages_getWebPagePreview();
        assertEquals("messages.getWebPagePreview", RpcErrorToastHelper.getMethodName(webPreviewReq));
        TLMethod_account_getAuthorizations authReq = new TLMethod_account_getAuthorizations();
        assertEquals("account.getAuthorizations", RpcErrorToastHelper.getMethodName(authReq));

        // Generated TLMethod_stories_getAllStories -> "stories.getAllStories"
        TLMethod_stories_getAllStories storiesReq = new TLMethod_stories_getAllStories();
        assertEquals("stories.getAllStories", RpcErrorToastHelper.getMethodName(storiesReq));

        // Direct string edge cases: generated TLMethod_, top-level TL_, nested TL_*, null, and Object.toString() suffix.
        assertEquals("messages.getHistory",
                RpcErrorToastHelper.formatMethodClassName("org.telegram.tlgen.TLMethod_messages_getHistory"));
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
                SolarIconMap.getConversion(R.drawable.msg2_ask_question));
        assertEquals(R.drawable.msg_autodelete_solar,
                SolarIconMap.getConversion(R.drawable.msg_autodelete));
        assertEquals(R.drawable.msg_videocall_solar,
                SolarIconMap.getConversion(R.drawable.msg2_videocall));
        assertEquals(R.drawable.arrow_more_solar,
                SolarIconMap.getConversion(R.drawable.arrow_more));

        // Unknown drawable IDs pass through unchanged.
        assertEquals(-999999, SolarIconMap.getConversion(-999999));
    }
}
