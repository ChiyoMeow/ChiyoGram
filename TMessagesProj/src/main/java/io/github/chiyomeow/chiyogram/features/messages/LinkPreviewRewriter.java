package io.github.chiyomeow.chiyogram.features.messages;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites X/Twitter URLs containing a path to {@code fixupx.com} when link preview fixing is
 * enabled.
 */
public final class LinkPreviewRewriter {
    private static final Pattern X_TWITTER_URL_PATTERN =
            Pattern.compile("(?i)\\bhttps?://(?:(?:www|mobile)\\.)?(?:x|twitter)\\.com(?=/)");
    private static final String X_TWITTER_REPLACEMENT = "https://fixupx.com";

    private static volatile LinkPreviewRewriter instance;

    public static LinkPreviewRewriter getInstance() {
        LinkPreviewRewriter localInstance = instance;
        if (localInstance == null) {
            synchronized (LinkPreviewRewriter.class) {
                localInstance = instance;
                if (localInstance == null) {
                    instance = localInstance = new LinkPreviewRewriter();
                }
                return localInstance;
            }
        }
        return localInstance;
    }

    public String rewrite(CharSequence textToCheck) {
        if (textToCheck == null) {
            return "";
        }
        String input = textToCheck instanceof String ? (String) textToCheck : textToCheck.toString();
        Matcher matcher = X_TWITTER_URL_PATTERN.matcher(input);
        if (matcher.find()) {
            return matcher.replaceAll(X_TWITTER_REPLACEMENT);
        }
        return input;
    }
}
