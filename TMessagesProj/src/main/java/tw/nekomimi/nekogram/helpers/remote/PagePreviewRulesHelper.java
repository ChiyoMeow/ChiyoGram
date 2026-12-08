package tw.nekomimi.nekogram.helpers.remote;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class PagePreviewRulesHelper {
    private static final Pattern X_TWITTER_URL_PATTERN =
            Pattern.compile("(?i)\\bhttps?://(?:(?:www|mobile)\\.)?(?:x|twitter)\\.com(?=/)");
    private static final String X_TWITTER_REPLACEMENT = "https://fixupx.com";

    private static volatile PagePreviewRulesHelper Instance;

    public static PagePreviewRulesHelper getInstance() {
        PagePreviewRulesHelper localInstance = Instance;
        if (localInstance == null) {
            synchronized (PagePreviewRulesHelper.class) {
                localInstance = Instance;
                if (localInstance == null) {
                    Instance = localInstance = new PagePreviewRulesHelper();
                }
                return localInstance;
            }
        }
        return localInstance;
    }

    public String doRegex(CharSequence textToCheck) {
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
