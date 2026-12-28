package io.github.chiyomeow.chiyogram.integrations.telegram;

import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.tgnet.TLObject;

/**
 * Formats and displays Telegram RPC error debug toasts when enabled by the user.
 */
public final class RpcErrorToastHelper {

    private RpcErrorToastHelper() {
    }

    public static String getMethodName(TLObject method) {
        String name = method.toString();
        int start = name.indexOf("$") + 4;
        int end = name.indexOf("@");
        return name.substring(start, end).replace("_", ".");
    }

    public static void showErrorToast(TLObject method, String text) {
        if ("FILE_REFERENCE_EXPIRED".equals(text)) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> Toast.makeText(
                ApplicationLoader.applicationContext,
                getMethodName(method) + ": " + text,
                Toast.LENGTH_SHORT
        ).show());
    }
}
