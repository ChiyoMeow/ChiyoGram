package io.github.chiyomeow.chiyogram.integrations;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import io.github.chiyomeow.chiyogram.integrations.maps.GeodeticTransform;
import io.github.chiyomeow.chiyogram.integrations.maps.LocationTransformHelper;
import io.github.chiyomeow.chiyogram.integrations.unifiedpush.WebPushDecryptor;

/**
 * Pure-JVM tests for migrated Maps GCJ-02 coordinate transforms and UnifiedPush
 * RFC 8291/8188 {@code aesgcm} payload decryption.
 */
public class MapsAndWebPushTest {

    @Test
    public void geodeticTransformLeavesOutOfChinaUnchangedAndShiftsChinaCoordinates() {
        assertTrue(GeodeticTransform.outOfChina(35.6762, 139.6503)); // Tokyo
        assertTrue(GeodeticTransform.outOfChina(51.5074, -0.1278));  // London
        assertFalse(GeodeticTransform.outOfChina(39.9042, 116.4074)); // Beijing
        assertFalse(GeodeticTransform.outOfChina(31.2304, 121.4737)); // Shanghai

        GeodeticTransform.Coordinates tokyo = GeodeticTransform.transform(35.6762, 139.6503);
        assertEquals(35.6762, tokyo.latitude(), 1e-12);
        assertEquals(139.6503, tokyo.longitude(), 1e-12);

        GeodeticTransform.Coordinates beijing = GeodeticTransform.transform(39.9042, 116.4074);
        assertTrue("Beijing GCJ-02 latitude shifts northward", beijing.latitude() > 39.9042 && beijing.latitude() < 39.910);
        assertTrue("Beijing GCJ-02 longitude shifts eastward", beijing.longitude() > 116.4074 && beijing.longitude() < 116.420);

        GeodeticTransform.Coordinates shanghai = GeodeticTransform.transform(31.2304, 121.4737);
        assertTrue("Shanghai GCJ-02 latitude shifts", Math.abs(shanghai.latitude() - 31.2304) > 0.0005);
        assertTrue("Shanghai GCJ-02 longitude shifts", Math.abs(shanghai.longitude() - 121.4737) > 0.002);
    }

    @Test
    public void locationTransformCacheCompilesOnJdk21AndEvictsBeyondCapacity() {
        // Ensures LocationTransformHelper.Cache (explicit Map.Entry override) compiles cleanly
        // under standard JDK 21 and enforces its 128-entry LRU cap.
        LocationTransformHelper.Cache<Integer, Boolean> cache = new LocationTransformHelper.Cache<>();
        for (int i = 0; i < 150; i++) {
            cache.put(i, Boolean.TRUE);
        }
        assertEquals(128, cache.size());
        assertFalse(cache.containsKey(0));
        assertTrue(cache.containsKey(149));
    }

    @Test
    public void webPushDecryptorDecryptsValidAesGcmPayloadWithPadding() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair clientKp = kpg.generateKeyPair();
        KeyPair serverKp = kpg.generateKeyPair();

        byte[] clientPubRaw = WebPushDecryptor.extractRawPublicKey((ECPublicKey) clientKp.getPublic());
        byte[] serverPubRaw = WebPushDecryptor.extractRawPublicKey((ECPublicKey) serverKp.getPublic());
        byte[] authSecret = new byte[16];
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(authSecret);
        new SecureRandom().nextBytes(salt);

        byte[] plaintext = "{\"p\":\"push_payload_你好\"}".getBytes(StandardCharsets.UTF_8);
        byte[] body = encryptAesGcmMessage(serverKp, clientKp, clientPubRaw, serverPubRaw, authSecret, salt, 5, plaintext);

        byte[] decrypted = WebPushDecryptor.decrypt(
                body,
                clientKp.getPrivate().getEncoded(),
                clientPubRaw,
                authSecret
        );
        assertArrayEquals(plaintext, decrypted);
    }

    @Test
    public void webPushDecryptorRejectsTamperedCiphertextAndMalformedHeaders() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair clientKp = kpg.generateKeyPair();
        KeyPair serverKp = kpg.generateKeyPair();

        byte[] clientPubRaw = WebPushDecryptor.extractRawPublicKey((ECPublicKey) clientKp.getPublic());
        byte[] serverPubRaw = WebPushDecryptor.extractRawPublicKey((ECPublicKey) serverKp.getPublic());
        byte[] authSecret = new byte[16];
        byte[] salt = new byte[16];
        Arrays.fill(authSecret, (byte) 0x42);
        Arrays.fill(salt, (byte) 0x24);

        byte[] valid = encryptAesGcmMessage(
                serverKp, clientKp, clientPubRaw, serverPubRaw, authSecret, salt, 0,
                "secret".getBytes(StandardCharsets.UTF_8));
        byte[] tampered = valid.clone();
        tampered[tampered.length - 1] ^= 0x01;
        assertThrows(AEADBadTagException.class, () -> WebPushDecryptor.decrypt(
                tampered, clientKp.getPrivate().getEncoded(), clientPubRaw, authSecret));

        assertThrows(IllegalArgumentException.class, () -> WebPushDecryptor.decrypt(
                "missing-newlines".getBytes(StandardCharsets.UTF_8),
                clientKp.getPrivate().getEncoded(), clientPubRaw, authSecret));

        assertThrows(IllegalArgumentException.class, () -> WebPushDecryptor.decrypt(
                "Crypto-Key: dh=AAAA\nOther: x\n\ncipher".getBytes(StandardCharsets.UTF_8),
                clientKp.getPrivate().getEncoded(), clientPubRaw, authSecret));

        assertThrows(IllegalArgumentException.class, () -> WebPushDecryptor.decrypt(
                "Encryption: salt=AAAA\nOther: x\n\ncipher".getBytes(StandardCharsets.UTF_8),
                clientKp.getPrivate().getEncoded(), clientPubRaw, authSecret));
    }

    @Test
    public void webPushDecryptorRejectsExcessivePaddingLength() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair clientKp = kpg.generateKeyPair();
        KeyPair serverKp = kpg.generateKeyPair();

        byte[] clientPubRaw = WebPushDecryptor.extractRawPublicKey((ECPublicKey) clientKp.getPublic());
        byte[] serverPubRaw = WebPushDecryptor.extractRawPublicKey((ECPublicKey) serverKp.getPublic());
        byte[] authSecret = new byte[16];
        byte[] salt = new byte[16];
        Arrays.fill(authSecret, (byte) 0x11);
        Arrays.fill(salt, (byte) 0x22);

        // Encode header claiming 500 bytes of padding when payload only has 4 bytes total.
        byte[] invalidRecord = new byte[]{0x01, (byte) 0xF4, 0x00, 0x00};
        byte[] body = encryptRawRecord(serverKp, clientKp, clientPubRaw, serverPubRaw, authSecret, salt, invalidRecord);

        assertThrows(IllegalArgumentException.class, () -> WebPushDecryptor.decrypt(
                body, clientKp.getPrivate().getEncoded(), clientPubRaw, authSecret));
    }

    private static byte[] encryptAesGcmMessage(
            KeyPair serverKp,
            KeyPair clientKp,
            byte[] clientPubRaw,
            byte[] serverPubRaw,
            byte[] authSecret,
            byte[] salt,
            int paddingLen,
            byte[] plaintext
    ) throws Exception {
        ByteArrayOutputStream record = new ByteArrayOutputStream();
        record.write((paddingLen >> 8) & 0xFF);
        record.write(paddingLen & 0xFF);
        for (int i = 0; i < paddingLen; i++) {
            record.write(0);
        }
        record.write(plaintext);
        return encryptRawRecord(serverKp, clientKp, clientPubRaw, serverPubRaw, authSecret, salt, record.toByteArray());
    }

    private static byte[] encryptRawRecord(
            KeyPair serverKp,
            KeyPair clientKp,
            byte[] clientPubRaw,
            byte[] serverPubRaw,
            byte[] authSecret,
            byte[] salt,
            byte[] recordBytes
    ) throws Exception {
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(serverKp.getPrivate());
        ka.doPhase(clientKp.getPublic(), true);
        byte[] sharedSecret = ka.generateSecret();

        byte[] prk = hmacSha256(authSecret, sharedSecret);
        byte[] ikm = hkdfExpand(prk, "Content-Encoding: auth\0".getBytes(StandardCharsets.UTF_8), 32);
        byte[] prk2 = hmacSha256(salt, ikm);

        ByteArrayOutputStream ctx = new ByteArrayOutputStream();
        ctx.write("P-256\0".getBytes(StandardCharsets.UTF_8));
        ctx.write((clientPubRaw.length >> 8) & 0xFF);
        ctx.write(clientPubRaw.length & 0xFF);
        ctx.write(clientPubRaw);
        ctx.write((serverPubRaw.length >> 8) & 0xFF);
        ctx.write(serverPubRaw.length & 0xFF);
        ctx.write(serverPubRaw);
        byte[] context = ctx.toByteArray();

        byte[] cek = hkdfExpand(prk2, concat("Content-Encoding: aesgcm\0".getBytes(StandardCharsets.UTF_8), context), 16);
        byte[] nonce = hkdfExpand(prk2, concat("Content-Encoding: nonce\0".getBytes(StandardCharsets.UTF_8), context), 12);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(cek, "AES"), new GCMParameterSpec(128, nonce));
        byte[] ciphertext = cipher.doFinal(recordBytes);

        String saltB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(salt);
        String dhB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(serverPubRaw);
        String headerBlock = "Encryption: salt=" + saltB64 + "\n"
                + "Crypto-Key: dh=" + dhB64 + "\n\n";

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(headerBlock.getBytes(StandardCharsets.UTF_8));
        out.write(ciphertext);
        return out.toByteArray();
    }

    private static byte[] hkdfExpand(byte[] prk, byte[] info, int len) throws Exception {
        byte[] input = Arrays.copyOf(info, info.length + 1);
        input[info.length] = 0x01;
        return Arrays.copyOfRange(hmacSha256(prk, input), 0, len);
    }

    private static byte[] hmacSha256(byte[] key, byte[] data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
