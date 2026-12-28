package io.github.chiyomeow.chiyogram.core.network;

import androidx.annotation.Nullable;

import java.util.regex.Pattern;

/**
 * Pure-Java IP address utility helpers extracted from legacy {@code ProxyUtil.kt}.
 */
public final class IpAddressUtils {

    private static final Pattern IPV6_PATTERN = Pattern.compile(
            "^([0-9A-Fa-f]{1,4})?(:[0-9A-Fa-f]{1,4})*::([0-9A-Fa-f]{1,4})?(:[0-9A-Fa-f]{1,4})*"
                    + "|([0-9A-Fa-f]{1,4})(:[0-9A-Fa-f]{1,4}){7}$"
    );

    private IpAddressUtils() {
    }

    /**
     * Checks whether {@code value} represents an IPv6 literal (with or without enclosing brackets).
     */
    public static boolean isIpv6Address(@Nullable String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        String addr = value;
        if (addr.charAt(0) == '[') {
            int closing = addr.lastIndexOf(']');
            if (closing <= 0) {
                return false;
            }
            addr = addr.substring(1, closing);
        }
        return !addr.isEmpty() && IPV6_PATTERN.matcher(addr).matches();
    }
}
