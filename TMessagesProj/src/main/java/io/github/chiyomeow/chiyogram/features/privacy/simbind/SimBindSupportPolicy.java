package io.github.chiyomeow.chiyogram.features.privacy.simbind;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java capability and routing policy for Telegram 13.5.0 SIM binding flows.
 *
 * <p>Telegram's production SIM binding SMS fallback (Flow A) hides manual code entry and requires
 * Google Play Services SMS Retriever ({@code SmsReceiver}) to auto-read an SMS tagged with an
 * 11-character hash derived from the app's package name and signing certificate. Because Telegram's
 * production servers only embed official Telegram app hashes, third-party forks such as ChiyoGram
 * must not trap users in an uncompletable auto-SMS wait screen.
 *
 * <p>Instead, this policy prioritizes Flow C (native SIM proof via {@code READ_PHONE_NUMBERS} +
 * {@code requestSimBindNative}/{@code confirmSimBindNative}) and honestly detects when automatic
 * SMS fallback cannot succeed so the UI can surface clear alternatives.
 */
public final class SimBindSupportPolicy {

    public static final String SMS_RETRIEVED_ACTION =
            "com.google.android.gms.auth.api.phone.SMS_RETRIEVED";

    private static final int NUM_HASHED_BYTES = 9;
    private static final int NUM_BASE64_CHAR = 11;

    public enum BindRoute {
        /** Server enables native proof, permission is granted, and a SIM matches the account. */
        TRY_NATIVE,
        /** Server enables native proof and device has a SIM, but READ_PHONE_NUMBERS is missing. */
        REQUEST_NUMBER_PERMISSION,
        /** Flow A SMS verification can actually complete on this backend/build/device. */
        USE_SMS_FLOW_A,
        /** Neither native proof nor automatic SMS verification can complete here. */
        SMS_FALLBACK_UNAVAILABLE
    }

    public enum UnavailableReason {
        NONE,
        NO_RECEIVER_OR_GMS,
        APP_SIGNATURE_MISMATCH
    }

    public enum AutoSmsWaitState {
        WAITING,
        FAILED_NOT_STARTED,
        FAILED_ERROR,
        TIMED_OUT
    }

    public enum NativeBindOutcome {
        /** Native SIM proof succeeded ({@code BIND_OK}). */
        SUCCESS,
        /** Another device holds a strong primary binding ({@code BIND_STRONG_PRIMARY}). */
        STRONG_PRIMARY,
        /** Server/device explicitly requested SMS fallback ({@code BIND_FALLBACK}). */
        FALLBACK_TO_SMS,
        /** Server rate-limited the request (e.g. {@code FLOOD_WAIT_30}). */
        RATE_LIMITED,
        /** Network, transport, or timeout error (retryable without SMS fallback). */
        NETWORK_ERROR,
        /** Account or device is not in SIM-binding scope. */
        NOT_AVAILABLE,
        /** Other server-side RPC error (retryable without SMS fallback). */
        SERVER_ERROR
    }

    public static final class BindCapabilities {
        public final boolean isTestBackend;
        public final boolean nativeBindConfigEnabled;
        public final boolean hasReadySim;
        public final boolean hasNumberPermission;
        public final boolean canTryNativeNow;
        public final boolean smsReceiverRegistered;
        public final boolean hasGoogleServices;
        @Nullable
        public final String installedAppSmsHash;
        @Nullable
        public final String serverExpectedSmsHash;

        public BindCapabilities(
                boolean isTestBackend,
                boolean nativeBindConfigEnabled,
                boolean hasReadySim,
                boolean hasNumberPermission,
                boolean canTryNativeNow,
                boolean smsReceiverRegistered,
                boolean hasGoogleServices,
                @Nullable String installedAppSmsHash,
                @Nullable String serverExpectedSmsHash
        ) {
            this.isTestBackend = isTestBackend;
            this.nativeBindConfigEnabled = nativeBindConfigEnabled;
            this.hasReadySim = hasReadySim;
            this.hasNumberPermission = hasNumberPermission;
            this.canTryNativeNow = canTryNativeNow;
            this.smsReceiverRegistered = smsReceiverRegistered;
            this.hasGoogleServices = hasGoogleServices;
            this.installedAppSmsHash = installedAppSmsHash;
            this.serverExpectedSmsHash = serverExpectedSmsHash;
        }
    }

    public static final class RouteDecision {
        @NonNull
        public final BindRoute route;
        @NonNull
        public final UnavailableReason unavailableReason;
        public final boolean canOfferNativePermissionRetry;

        public RouteDecision(
                @NonNull BindRoute route,
                @NonNull UnavailableReason unavailableReason,
                boolean canOfferNativePermissionRetry
        ) {
            this.route = route;
            this.unavailableReason = unavailableReason;
            this.canOfferNativePermissionRetry = canOfferNativePermissionRetry;
        }
    }

    private SimBindSupportPolicy() {
    }

    /**
     * Computes Google's 11-character SMS Retriever app signature hash per
     * {@code https://developers.google.com/identity/sms-retriever/verify}:
     * {@code Base64(SHA-256(packageName + " " + certDerHexLower)[0..9]).substring(0, 11)}.
     */
    @Nullable
    public static String computeSmsRetrieverAppHash(
            @Nullable String packageName,
            @Nullable String certDerHex
    ) {
        if (packageName == null || packageName.isEmpty()
                || certDerHex == null || certDerHex.isEmpty()) {
            return null;
        }
        String appInfo = packageName + " " + certDerHex.toLowerCase(Locale.US);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] fullHash = digest.digest(appInfo.getBytes(StandardCharsets.UTF_8));
            byte[] truncated = Arrays.copyOfRange(fullHash, 0, NUM_HASHED_BYTES);
            String base64 = Base64.getEncoder().withoutPadding().encodeToString(truncated);
            return base64.length() >= NUM_BASE64_CHAR
                    ? base64.substring(0, NUM_BASE64_CHAR)
                    : base64;
        } catch (NoSuchAlgorithmException e) {
            return null;
        }
    }

    /**
     * Returns whether automatic SMS Retriever delivery can work for this build/device on a
     * production Telegram server.
     */
    public static boolean isSmsRetrieverUsableForProduction(
            boolean smsReceiverRegistered,
            boolean hasGoogleServices,
            @Nullable String installedAppSmsHash,
            @Nullable String serverExpectedSmsHash
    ) {
        if (!smsReceiverRegistered || !hasGoogleServices) {
            return false;
        }
        if (installedAppSmsHash == null || installedAppSmsHash.isEmpty()
                || serverExpectedSmsHash == null || serverExpectedSmsHash.isEmpty()) {
            return false;
        }
        return installedAppSmsHash.equals(serverExpectedSmsHash);
    }

    /**
     * Determines the initial route when the user initiates SIM binding on this device.
     */
    @NonNull
    public static RouteDecision evaluateBindStart(@NonNull BindCapabilities cap) {
        if (cap.canTryNativeNow) {
            return new RouteDecision(BindRoute.TRY_NATIVE, UnavailableReason.NONE, false);
        }
        if (cap.nativeBindConfigEnabled && cap.hasReadySim && !cap.hasNumberPermission) {
            return new RouteDecision(BindRoute.REQUEST_NUMBER_PERMISSION, UnavailableReason.NONE, true);
        }
        return evaluateAfterNativeFallback(cap);
    }

    /**
     * Determines the fallback route when native SIM proof cannot run or the server returns
     * {@code BIND_FALLBACK}.
     */
    @NonNull
    public static RouteDecision evaluateAfterNativeFallback(@NonNull BindCapabilities cap) {
        // Test backend allows manual SMS code entry (isSimBindAutoOnly() == false).
        if (cap.isTestBackend) {
            return new RouteDecision(BindRoute.USE_SMS_FLOW_A, UnavailableReason.NONE, false);
        }
        if (isSmsRetrieverUsableForProduction(
                cap.smsReceiverRegistered,
                cap.hasGoogleServices,
                cap.installedAppSmsHash,
                cap.serverExpectedSmsHash
        )) {
            return new RouteDecision(BindRoute.USE_SMS_FLOW_A, UnavailableReason.NONE, false);
        }
        UnavailableReason reason = (!cap.smsReceiverRegistered || !cap.hasGoogleServices)
                ? UnavailableReason.NO_RECEIVER_OR_GMS
                : UnavailableReason.APP_SIGNATURE_MISMATCH;
        boolean canOfferNativeRetry = cap.nativeBindConfigEnabled && cap.hasReadySim;
        return new RouteDecision(BindRoute.SMS_FALLBACK_UNAVAILABLE, reason, canOfferNativeRetry);
    }

    /**
     * Classifies the raw result returned by {@code SimBindController.bindNative(...)} so that
     * only an explicit {@code "fallback"} routes to SMS fallback, while rate-limit, network,
     * out-of-scope, and other server errors surface accurate user guidance.
     */
    @NonNull
    public static NativeBindOutcome classifyNativeBindResult(@Nullable String result) {
        if ("ok".equals(result)) {
            return NativeBindOutcome.SUCCESS;
        }
        if ("strong_primary".equals(result)) {
            return NativeBindOutcome.STRONG_PRIMARY;
        }
        if ("fallback".equals(result)) {
            return NativeBindOutcome.FALLBACK_TO_SMS;
        }
        if (result == null) {
            return NativeBindOutcome.NETWORK_ERROR;
        }
        String trimmed = result.trim();
        if (trimmed.isEmpty() || "error".equalsIgnoreCase(trimmed)) {
            return NativeBindOutcome.NETWORK_ERROR;
        }
        String upper = trimmed.toUpperCase(Locale.US);
        if ("SIM_BIND_NOT_IN_SCOPE".equals(upper) || "SIM_BIND_MOBILE_REQUIRED".equals(upper)) {
            return NativeBindOutcome.NOT_AVAILABLE;
        }
        if (upper.startsWith("FLOOD_WAIT")
                || upper.startsWith("FLOOD_PREMIUM_WAIT")
                || upper.startsWith("SLOWMODE_WAIT")
                || "TOO_MANY_REQUESTS".equals(upper)) {
            return NativeBindOutcome.RATE_LIMITED;
        }
        if (upper.startsWith("CONNECTION_")
                || upper.startsWith("NETWORK_")
                || "NO_CONNECTION".equals(upper)
                || "IO_ERROR".equals(upper)
                || upper.contains("TIMEOUT")
                || upper.contains("TIMED_OUT")
                || upper.contains("CONNECTION_LOST")) {
            return NativeBindOutcome.NETWORK_ERROR;
        }
        return NativeBindOutcome.SERVER_ERROR;
    }

    /**
     * Extracts positive wait seconds from a Telegram flood-wait error string (such as
     * {@code FLOOD_WAIT_30} or {@code FLOOD_PREMIUM_WAIT_120}), returning {@code 0} if absent or
     * unparseable.
     */
    public static int parseFloodWaitSeconds(@Nullable String result) {
        if (result == null) {
            return 0;
        }
        String upper = result.trim().toUpperCase(Locale.US);
        String suffix = null;
        if (upper.startsWith("FLOOD_WAIT_")) {
            suffix = upper.substring("FLOOD_WAIT_".length());
        } else if (upper.startsWith("FLOOD_PREMIUM_WAIT_")) {
            suffix = upper.substring("FLOOD_PREMIUM_WAIT_".length());
        } else if (upper.startsWith("SLOWMODE_WAIT_")) {
            suffix = upper.substring("SLOWMODE_WAIT_".length());
        }
        if (suffix == null || suffix.isEmpty()) {
            return 0;
        }
        int end = 0;
        while (end < suffix.length() && Character.isDigit(suffix.charAt(end))) {
            end++;
        }
        if (end == 0) {
            return 0;
        }
        try {
            int parsed = Integer.parseInt(suffix.substring(0, end));
            return Math.max(0, parsed);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * Evaluates the wait-screen state when an auto-only SIM bind SMS countdown elapses or the
     * retriever reports an error, preventing indefinite hangs.
     */
    @NonNull
    public static AutoSmsWaitState classifyAutoSmsWaitState(
            boolean retrieverStarted,
            @Nullable String retrieverResult,
            boolean countdownElapsed
    ) {
        if ("error".equals(retrieverResult)) {
            return AutoSmsWaitState.FAILED_ERROR;
        }
        if ("timeout".equals(retrieverResult)) {
            return AutoSmsWaitState.TIMED_OUT;
        }
        if (countdownElapsed) {
            return retrieverStarted
                    ? AutoSmsWaitState.TIMED_OUT
                    : AutoSmsWaitState.FAILED_NOT_STARTED;
        }
        return AutoSmsWaitState.WAITING;
    }

    /**
     * Checks whether this APK actually declares an enabled broadcast receiver for
     * {@link #SMS_RETRIEVED_ACTION}.
     */
    public static boolean isSmsReceiverRegistered(@Nullable Context context) {
        if (context == null) {
            return false;
        }
        try {
            PackageManager pm = context.getPackageManager();
            if (pm == null) {
                return false;
            }
            Intent intent = new Intent(SMS_RETRIEVED_ACTION);
            intent.setPackage(context.getPackageName());
            List<ResolveInfo> receivers = pm.queryBroadcastReceivers(intent, 0);
            return receivers != null && !receivers.isEmpty();
        } catch (Throwable ignore) {
            return false;
        }
    }

    /**
     * Computes the installed APK's SMS Retriever 11-character hash from its signing certificate.
     */
    @Nullable
    public static String computeInstalledAppSmsHash(@Nullable Context context) {
        if (context == null) {
            return null;
        }
        try {
            PackageManager pm = context.getPackageManager();
            String pkg = context.getPackageName();
            if (pm == null || pkg == null) {
                return null;
            }
            Signature[] signatures = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageInfo info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
                SigningInfo signingInfo = info != null ? info.signingInfo : null;
                if (signingInfo != null) {
                    signatures = signingInfo.hasMultipleSigners()
                            ? signingInfo.getApkContentsSigners()
                            : signingInfo.getSigningCertificateHistory();
                }
            } else {
                @SuppressWarnings("deprecation")
                PackageInfo info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
                if (info != null) {
                    signatures = info.signatures;
                }
            }
            if (signatures == null || signatures.length == 0 || signatures[0] == null) {
                return null;
            }
            return computeSmsRetrieverAppHash(pkg, signatures[0].toCharsString());
        } catch (Throwable ignore) {
            return null;
        }
    }

    /**
     * Convenience check for Android call sites deciding whether Flow A automatic SMS verification
     * is genuinely viable for the installed package on the current backend.
     */
    public static boolean isSmsFlowAViableOnDevice(
            @Nullable Context context,
            boolean isTestBackend,
            boolean hasGoogleServices,
            @Nullable String serverExpectedSmsHash
    ) {
        if (isTestBackend) {
            return true;
        }
        return isSmsRetrieverUsableForProduction(
                isSmsReceiverRegistered(context),
                hasGoogleServices,
                computeInstalledAppSmsHash(context),
                serverExpectedSmsHash
        );
    }
}
