package io.github.chiyomeow.chiyogram.integrations.telegram;

import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.tgnet.TLMethod;
import org.telegram.tgnet.TLObject;

/**
 * Formats and displays Telegram RPC error debug toasts when enabled by the user.
 */
public final class RpcErrorToastHelper {

    private RpcErrorToastHelper() {
    }

    public static String getMethodName(TLObject method) {
        if (method == null) {
            return "unknown";
        }
        if (method instanceof TLMethod<?>) {
            String tlName = method.getName();
            if (tlName != null && !tlName.isEmpty()
                    && !tlName.startsWith("TL_")
                    && !tlName.startsWith("TLMethod_")
                    && !tlName.equals(method.getClass().getSimpleName())) {
                return tlName;
            }
        }
        return formatMethodClassName(method.getClass().getName());
    }

    public static String formatMethodClassName(String rawClassName) {
        if (rawClassName == null || rawClassName.isEmpty()) {
            return "unknown";
        }
        String name = rawClassName;
        int atIndex = name.indexOf('@');
        if (atIndex >= 0) {
            name = name.substring(0, atIndex);
        }
        int lastDot = name.lastIndexOf('.');
        String simple = lastDot >= 0 ? name.substring(lastDot + 1) : name;
        if (simple.isEmpty()) {
            return "unknown";
        }

        int dollar = simple.indexOf('$');
        if (dollar >= 0) {
            String outer = simple.substring(0, dollar);
            String inner = simple.substring(dollar + 1);
            String strippedInner = inner.startsWith("TL_") ? inner.substring(3) : inner;

            if (outer.startsWith("TL_")) {
                String namespace = outer.substring(3);
                if (!namespace.isEmpty() && !strippedInner.isEmpty()) {
                    if (strippedInner.startsWith(namespace + "_")) {
                        return strippedInner.replace('_', '.');
                    }
                    return namespace.replace('_', '.') + "." + strippedInner.replace('_', '.');
                }
            }
            return strippedInner.isEmpty() ? outer : strippedInner.replace('_', '.');
        }

        String stripped = simple.startsWith("TLMethod_")
                ? simple.substring("TLMethod_".length())
                : (simple.startsWith("TL_") ? simple.substring(3) : simple);
        return stripped.isEmpty() ? simple : stripped.replace('_', '.');
    }

    public static boolean shouldSuppressToast(String text) {
        return "FILE_REFERENCE_EXPIRED".equals(text);
    }

    public static void showErrorToast(TLObject method, String text) {
        if (shouldSuppressToast(text)) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> Toast.makeText(
                ApplicationLoader.applicationContext,
                getMethodName(method) + ": " + text,
                Toast.LENGTH_SHORT
        ).show());
    }
}
