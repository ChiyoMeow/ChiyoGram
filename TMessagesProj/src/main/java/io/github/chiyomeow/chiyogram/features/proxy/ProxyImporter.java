package io.github.chiyomeow.chiyogram.features.proxy;

import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

import io.github.chiyomeow.chiyogram.ui.dialogs.AlertHelper;

/**
 * Clipboard proxy importer supporting plaintext and Base64-encoded Telegram proxy links
 * ({@code tg://proxy}, {@code tg://socks}, {@code https://t.me/proxy}, {@code https://t.me/socks}).
 * Extracted from legacy {@code ProxyUtil.kt}.
 */
public final class ProxyImporter {

    private ProxyImporter() {
    }

    public static boolean isSupportedProxyLink(@Nullable String token) {
        if (token == null || token.isEmpty()) {
            return false;
        }
        return token.startsWith("tg://proxy")
                || token.startsWith("tg://socks")
                || token.startsWith("https://t.me/proxy")
                || token.startsWith("https://t.me/socks");
    }

    /**
     * Extracts supported proxy link tokens from {@code rawText}, automatically falling back to
     * Base64 decoding when no plaintext proxy links are present.
     */
    public static List<String> extractProxyLinks(@Nullable String rawText) {
        if (rawText == null) {
            return Collections.emptyList();
        }
        String trimmed = rawText.trim();
        if (trimmed.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> direct = extractLinksFromPlainText(trimmed);
        if (!direct.isEmpty()) {
            return direct;
        }
        String decoded = tryDecodeBase64(trimmed);
        if (decoded == null || decoded.isEmpty()) {
            return Collections.emptyList();
        }
        return extractLinksFromPlainText(decoded);
    }

    public static void importFromClipboard(Activity ctx) {
        ClipboardManager clipboard = (ClipboardManager) ApplicationLoader.applicationContext
                .getSystemService(Context.CLIPBOARD_SERVICE);
        String text = null;
        if (clipboard != null) {
            ClipData clip = clipboard.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null) {
                text = clip.getItemAt(0).getText().toString();
            }
        }

        List<String> links = extractProxyLinks(text);
        List<SharedConfig.ProxyInfo> proxies = new ArrayList<>();
        boolean hadParseError = false;

        for (String line : links) {
            try {
                proxies.add(SharedConfig.ProxyInfo.fromUrl(line));
            } catch (Throwable t) {
                hadParseError = true;
                String msg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                AlertHelper.showToast(getString(R.string.BrokenLink) + ": " + msg);
            }
        }

        if (proxies.isEmpty()) {
            if (!hadParseError) {
                AlertHelper.showToast(getString(R.string.BrokenLink));
            }
            return;
        }

        if (!hadParseError) {
            StringBuilder addresses = new StringBuilder();
            for (int i = 0; i < proxies.size(); i++) {
                if (i > 0) {
                    addresses.append('\n');
                }
                addresses.append(proxies.get(i).settings.getAddress());
            }
            AlertHelper.showSimpleAlert(ctx, getString(R.string.ImportedProxies) + "\n\n" + addresses);
        }

        for (SharedConfig.ProxyInfo proxy : proxies) {
            SharedConfig.addProxy(proxy);
        }
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged));
    }

    private static List<String> extractLinksFromPlainText(String text) {
        List<String> result = new ArrayList<>();
        String[] lines = text.split("\\r?\\n");
        for (String line : lines) {
            String[] tokens = line.split(" ");
            for (String token : tokens) {
                String cleaned = token.trim();
                if (isSupportedProxyLink(cleaned)) {
                    result.add(cleaned);
                }
            }
        }
        return result;
    }

    @Nullable
    private static String tryDecodeBase64(String input) {
        String compact = input.replaceAll("\\s+", "");
        if (compact.isEmpty()) {
            return null;
        }
        try {
            return new String(Base64.getDecoder().decode(compact), StandardCharsets.UTF_8).trim();
        } catch (IllegalArgumentException ignored) {
            try {
                return new String(Base64.getUrlDecoder().decode(compact), StandardCharsets.UTF_8).trim();
            } catch (IllegalArgumentException ignoredAgain) {
                return null;
            }
        }
    }
}
