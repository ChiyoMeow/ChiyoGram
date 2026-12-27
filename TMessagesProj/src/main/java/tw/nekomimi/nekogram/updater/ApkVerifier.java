package tw.nekomimi.nekogram.updater;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;

import androidx.core.content.pm.PackageInfoCompat;

import org.telegram.messenger.BuildConfig;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import io.github.chiyomeow.chiyogram.updater.ReleaseParser;
import io.github.chiyomeow.chiyogram.updater.UpdateReleaseInfo;
import io.github.chiyomeow.chiyogram.updater.UpdateSecurityPolicy;

public final class ApkVerifier {

    public enum FailureReason {
        NONE,
        FILE_MISSING,
        SIZE_MISMATCH,
        SHA256_MISSING,
        SHA256_MISMATCH,
        INVALID_APK,
        PACKAGE_NAME_MISMATCH,
        DOWNGRADE_OR_SAME_VERSION,
        VERSION_CODE_MISMATCH,
        SIGNATURE_MISSING,
        SIGNATURE_MISMATCH
    }

    public static final class VerificationResult {
        public final boolean verified;
        public final FailureReason reason;
        public final String detail;
        public final long verifiedVersionCode;
        public final String actualSha256;

        private VerificationResult(
                boolean verified,
                FailureReason reason,
                String detail,
                long verifiedVersionCode,
                String actualSha256
        ) {
            this.verified = verified;
            this.reason = reason;
            this.detail = detail;
            this.verifiedVersionCode = verifiedVersionCode;
            this.actualSha256 = actualSha256;
        }

        public static VerificationResult ok(long verifiedVersionCode, String actualSha256) {
            return new VerificationResult(true, FailureReason.NONE, null, verifiedVersionCode, actualSha256);
        }

        public static VerificationResult fail(FailureReason reason, String detail) {
            return new VerificationResult(false, reason, detail, 0L, null);
        }
    }

    private ApkVerifier() {
    }

    public static VerificationResult verifyDownloadedApk(Context context, File apkFile, UpdateReleaseInfo release) {
        if (context == null || release == null) {
            return VerificationResult.fail(FailureReason.INVALID_APK, "Missing verification context or metadata");
        }
        if (apkFile == null || !apkFile.isFile() || !apkFile.canRead()) {
            return VerificationResult.fail(FailureReason.FILE_MISSING, "APK file is missing or unreadable");
        }

        long fileLength = apkFile.length();
        if (fileLength <= 0L || fileLength > UpdateSecurityPolicy.MAX_APK_BYTES) {
            return VerificationResult.fail(FailureReason.SIZE_MISMATCH, "Unexpected APK file size: " + fileLength);
        }
        if (release.assetSize > 0L && fileLength != release.assetSize) {
            return VerificationResult.fail(
                    FailureReason.SIZE_MISMATCH,
                    "APK size mismatch: expected " + release.assetSize + ", got " + fileLength
            );
        }

        String expectedSha256 = UpdateSecurityPolicy.normalizeSha256(release.expectedSha256);
        if (expectedSha256 == null) {
            return VerificationResult.fail(FailureReason.SHA256_MISSING, "Missing expected SHA-256 checksum");
        }

        String actualSha256;
        try {
            actualSha256 = computeFileSha256(apkFile);
        } catch (IOException | NoSuchAlgorithmException e) {
            return VerificationResult.fail(FailureReason.SHA256_MISMATCH, "Failed to compute SHA-256: " + e.getMessage());
        }

        if (!UpdateSecurityPolicy.constantTimeEqualsHex(expectedSha256, actualSha256)) {
            return VerificationResult.fail(FailureReason.SHA256_MISMATCH, "SHA-256 digest mismatch");
        }

        PackageManager pm = context.getPackageManager();
        PackageInfo installedInfo = getInstalledPackageInfo(pm, context.getPackageName());
        if (installedInfo == null) {
            return VerificationResult.fail(FailureReason.SIGNATURE_MISSING, "Failed to read installed package info");
        }

        PackageInfo archiveInfo = getArchivePackageInfo(pm, apkFile.getAbsolutePath());
        if (archiveInfo == null) {
            return VerificationResult.fail(FailureReason.INVALID_APK, "Unable to parse APK package archive");
        }

        String expectedPackage = BuildConfig.APPLICATION_ID;
        if (!expectedPackage.equals(archiveInfo.packageName) || !expectedPackage.equals(installedInfo.packageName)) {
            return VerificationResult.fail(
                    FailureReason.PACKAGE_NAME_MISMATCH,
                    "Package mismatch: " + archiveInfo.packageName
            );
        }

        long installedVersionCode = PackageInfoCompat.getLongVersionCode(installedInfo);
        long apkVersionCode = PackageInfoCompat.getLongVersionCode(archiveInfo);
        if (!ReleaseParser.isNewerVersion(apkVersionCode, installedVersionCode)) {
            return VerificationResult.fail(
                    FailureReason.DOWNGRADE_OR_SAME_VERSION,
                    "Refusing non-upgrade APK versionCode " + apkVersionCode + " <= installed " + installedVersionCode
            );
        }
        if (release.versionCode > 0L && apkVersionCode != release.versionCode) {
            return VerificationResult.fail(
                    FailureReason.VERSION_CODE_MISMATCH,
                    "APK versionCode " + apkVersionCode + " does not match release metadata " + release.versionCode
            );
        }

        Set<String> installedSigners = extractSignerSha256Set(installedInfo);
        Set<String> archiveSigners = extractSignerSha256Set(archiveInfo);
        if (installedSigners.isEmpty() || archiveSigners.isEmpty()) {
            return VerificationResult.fail(FailureReason.SIGNATURE_MISSING, "Missing signing certificate information");
        }
        if (!verifyCertSetsEqual(installedSigners, archiveSigners)) {
            return VerificationResult.fail(FailureReason.SIGNATURE_MISMATCH, "APK signing certificate does not match installed app");
        }

        return VerificationResult.ok(apkVersionCode, actualSha256);
    }

    public static long getInstalledVersionCode(Context context) {
        if (context == null) {
            return BuildConfig.VERSION_CODE;
        }
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (info != null) {
                return PackageInfoCompat.getLongVersionCode(info);
            }
        } catch (Exception ignored) {
        }
        return BuildConfig.VERSION_CODE;
    }

    public static boolean verifyCertSetsEqual(Set<String> expected, Set<String> actual) {
        if (expected == null || actual == null || expected.isEmpty() || expected.size() != actual.size()) {
            return false;
        }
        for (String expectedCert : expected) {
            boolean found = false;
            for (String actualCert : actual) {
                if (UpdateSecurityPolicy.constantTimeEqualsHex(expectedCert, actualCert)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }

    public static String computeFileSha256(File file) throws IOException, NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[32 * 1024];
        try (InputStream in = new FileInputStream(file)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return toLowerHex(digest.digest());
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return toLowerHex(digest.digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    @SuppressWarnings("deprecation")
    private static PackageInfo getInstalledPackageInfo(PackageManager pm, String packageName) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                return pm.getPackageInfo(
                        packageName,
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES)
                );
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES);
            } else {
                return pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES);
            }
        } catch (Exception e) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static PackageInfo getArchivePackageInfo(PackageManager pm, String apkPath) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                return pm.getPackageArchiveInfo(
                        apkPath,
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES)
                );
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES);
            } else {
                return pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES);
            }
        } catch (Exception e) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static Set<String> extractSignerSha256Set(PackageInfo packageInfo) {
        if (packageInfo == null) {
            return Collections.emptySet();
        }
        Signature[] signers = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            SigningInfo signingInfo = packageInfo.signingInfo;
            if (signingInfo != null) {
                signers = signingInfo.getApkContentsSigners();
            }
        } else {
            signers = packageInfo.signatures;
        }
        if (signers == null || signers.length == 0) {
            return Collections.emptySet();
        }
        Set<String> hashes = new HashSet<>(signers.length);
        for (Signature signature : signers) {
            if (signature == null) {
                return Collections.emptySet();
            }
            hashes.add(sha256Hex(signature.toByteArray()));
        }
        return hashes;
    }

    private static String toLowerHex(byte[] bytes) {
        char[] hexChars = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hexChars[v >>> 4];
            out[i * 2 + 1] = hexChars[v & 0x0F];
        }
        return new String(out);
    }
}
