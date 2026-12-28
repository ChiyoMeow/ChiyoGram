package io.github.chiyomeow.chiyogram.utils.text;

import android.text.Html;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.URLSpan;
import android.view.View;

import androidx.annotation.Nullable;

import org.telegram.ui.Components.URLSpanNoUnderline;

/**
 * Pure-Java HTML-to-Spannable link formatting helpers replacing legacy {@code LocaleUtil.kt}.
 */
public final class HtmlLinkUtils {

    private HtmlLinkUtils() {
    }

    public static CharSequence formatWithURLs(CharSequence charSequence) {
        Spannable spannable = new SpannableString(charSequence);
        URLSpan[] spans = spannable.getSpans(0, charSequence.length(), URLSpan.class);
        for (URLSpan urlSpan : spans) {
            int start = spannable.getSpanStart(urlSpan);
            int end = spannable.getSpanEnd(urlSpan);
            spannable.removeSpan(urlSpan);
            URLSpan replacement = new URLSpanNoUnderline(urlSpan.getURL()) {
                @Override
                public void onClick(View widget) {
                    super.onClick(widget);
                }
            };
            spannable.setSpan(replacement, start, end, 0);
        }
        return spannable;
    }

    public static CharSequence htmlToString(@Nullable String text) {
        String safe = text != null ? text : "";
        Spannable htmlParsed = new SpannableString(Html.fromHtml(safe, Html.FROM_HTML_MODE_LEGACY));
        return formatWithURLs(htmlParsed);
    }
}
