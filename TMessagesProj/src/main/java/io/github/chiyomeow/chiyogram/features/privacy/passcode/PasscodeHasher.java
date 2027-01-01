package io.github.chiyomeow.chiyogram.features.privacy.passcode;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;

/**
 * Pure-Java cryptographic helper compatible with legacy {@code PasscodeHelper} SHA-256 salted
 * hashes and Android {@code Base64.DEFAULT} (newline-terminated) salt strings.
 */
public final class PasscodeHasher {

    public static final int SALT_BYTES = 16;
    public static final int HASH_BYTES = 32;
    public static final int HASH_HEX_LENGTH = HASH_BYTES * 2;
    public static final int SETTINGS_KEY_BYTES = 8;

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final char[] HEX_UPPER = "0123456789ABCDEF".toCharArray();

    private PasscodeHasher() {
    }

    public static final class HashedCredential {
        @NonNull
        public final String hashHex;
        @NonNull
        public final String saltBase64;

        public HashedCredential(@NonNull String hashHex, @NonNull String saltBase64) {
            this.hashHex = hashHex;
            this.saltBase64 = saltBase64;
        }
    }

    /**
     * Validated salt and uppercase SHA-256 hex digest matching Telegram {@code SharedConfig} main
     * passcode storage format.
     */
    public static final class PreparedMainPasscode {
        @NonNull
        public final byte[] salt;
        @NonNull
        public final String hashHex;

        public PreparedMainPasscode(@NonNull byte[] salt, @NonNull String hashHex) {
            if (salt == null || salt.length != SALT_BYTES) {
                throw new IllegalArgumentException("Salt must be exactly " + SALT_BYTES + " bytes");
            }
            if (decodeHex32(hashHex) == null) {
                throw new IllegalArgumentException("Hash must be a valid " + HASH_HEX_LENGTH + "-char hex digest");
            }
            this.salt = salt.clone();
            this.hashHex = hashHex;
        }
    }

    @NonNull
    public static PreparedMainPasscode prepareMainPasscode(@NonNull String passcode) {
        if (passcode == null || passcode.isEmpty()) {
            throw new IllegalArgumentException("Passcode must not be empty");
        }
        byte[] salt = new byte[SALT_BYTES];
        SECURE_RANDOM.nextBytes(salt);
        String hashHex = computeHashHex(passcode, salt);
        return new PreparedMainPasscode(salt, hashHex);
    }

    @NonNull
    public static HashedCredential create(@NonNull String passcode) {
        if (passcode == null || passcode.isEmpty()) {
            throw new IllegalArgumentException("Passcode must not be empty");
        }
        byte[] salt = new byte[SALT_BYTES];
        SECURE_RANDOM.nextBytes(salt);
        String hashHex = computeHashHex(passcode, salt);
        String saltBase64 = Base64.getEncoder().encodeToString(salt);
        return new HashedCredential(hashHex, saltBase64);
    }

    @NonNull
    public static String computeHashHex(@NonNull String passcode, @NonNull byte[] salt) {
        return toUpperHex(computeHashBytes(passcode, salt));
    }

    @NonNull
    public static byte[] computeHashBytes(@NonNull String passcode, @NonNull byte[] salt) {
        if (passcode == null || passcode.isEmpty()) {
            throw new IllegalArgumentException("Passcode must not be empty");
        }
        if (salt == null || salt.length != SALT_BYTES) {
            throw new IllegalArgumentException("Salt must be exactly " + SALT_BYTES + " bytes");
        }
        byte[] passcodeBytes = passcode.getBytes(StandardCharsets.UTF_8);
        byte[] payload = new byte[SALT_BYTES * 2 + passcodeBytes.length];
        System.arraycopy(salt, 0, payload, 0, SALT_BYTES);
        System.arraycopy(passcodeBytes, 0, payload, SALT_BYTES, passcodeBytes.length);
        System.arraycopy(salt, 0, payload, SALT_BYTES + passcodeBytes.length, SALT_BYTES);
        try {
            return MessageDigest.getInstance("SHA-256").digest(payload);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Decodes a stored salt string, accepting both clean RFC 4648 Base64 and legacy Android
     * {@code Base64.DEFAULT} strings containing trailing newlines. Returns {@code null} for any
     * malformed, non-Base64, or non-16-byte value.
     */
    @Nullable
    public static byte[] decodeSalt(@Nullable String saltBase64) {
        if (saltBase64 == null || saltBase64.isEmpty()) {
            return null;
        }
        String stripped = stripLineBreaks(saltBase64);
        if (stripped.isEmpty()) {
            return null;
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(stripped);
            return decoded.length == SALT_BYTES ? decoded : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Validates that stored hash and salt strings form a well-formed 32-byte hex SHA-256 digest
     * and 16-byte Base64 salt.
     */
    public static boolean isValidStoredCredential(@Nullable String hashHex, @Nullable String saltBase64) {
        return decodeSalt(saltBase64) != null && decodeHex32(hashHex) != null;
    }

    /**
     * Verifies {@code candidatePasscode} against stored hex hash and Base64 salt in constant time.
     * Fails closed ({@code false}) on null, empty, malformed, or wrong-length inputs.
     */
    public static boolean verify(
            @Nullable String candidatePasscode,
            @Nullable String storedHashHex,
            @Nullable String storedSaltBase64
    ) {
        if (candidatePasscode == null || candidatePasscode.isEmpty()) {
            return false;
        }
        byte[] salt = decodeSalt(storedSaltBase64);
        byte[] expectedDigest = decodeHex32(storedHashHex);
        if (salt == null || expectedDigest == null) {
            return false;
        }
        byte[] actualDigest = computeHashBytes(candidatePasscode, salt);
        return MessageDigest.isEqual(expectedDigest, actualDigest);
    }

    @NonNull
    public static String generateSettingsKey() {
        byte[] bytes = new byte[SETTINGS_KEY_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    @Nullable
    static byte[] decodeHex32(@Nullable String hex) {
        if (hex == null || hex.length() != HASH_HEX_LENGTH) {
            return null;
        }
        byte[] out = new byte[HASH_BYTES];
        for (int i = 0; i < HASH_BYTES; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                return null;
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    @NonNull
    private static String toUpperHex(@NonNull byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX_UPPER[v >>> 4];
            out[i * 2 + 1] = HEX_UPPER[v & 0x0F];
        }
        return new String(out);
    }

    @NonNull
    private static String stripLineBreaks(@NonNull String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c != '\n' && c != '\r') {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }
}
