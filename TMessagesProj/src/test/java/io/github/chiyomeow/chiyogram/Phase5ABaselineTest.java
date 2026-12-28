package io.github.chiyomeow.chiyogram;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;

import org.junit.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;

import io.github.chiyomeow.chiyogram.features.filters.model.FilterModel;
import io.github.chiyomeow.chiyogram.integrations.unifiedpush.WebPushDecryptor;
import io.github.chiyomeow.chiyogram.utils.time.PersianDate;
import io.github.chiyomeow.chiyogram.utils.time.PersianDigits;

/**
 * Offline JVM behavior baseline captured before Phase 5A migrations begin.
 *
 * <p>Verifies pure-Java legacy behaviors (P-256 key extraction, Jalali calendar conversions,
 * Persian digit mapping, legacy filter group migration) and records the pre-migration JDK 21 +
 * Gson {@link JsonIOException} defect on {@code AyuFilter.FilterModel.pattern}.
 */
public class Phase5ABaselineTest {

    @Test
    public void webPushDecryptorExtracts65ByteUncompressedP256Point() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair kp = kpg.generateKeyPair();

        byte[] raw = WebPushDecryptor.extractRawPublicKey((ECPublicKey) kp.getPublic());
        assertEquals(65, raw.length);
        assertEquals(0x04, raw[0]);
    }

    @Test
    public void persianCalendarAndDigitsPreserveBaselineConversions() {
        PersianDate date = new PersianDate(1_710_892_800_000L); // 2024-03-20 UTC (Nowruz 1403)
        assertArrayEquals(new int[]{1403, 1, 1}, date.toJalali(2024, 3, 20));
        assertArrayEquals(new int[]{2024, 3, 20}, date.toGregorian(1403, 1, 1));
        assertArrayEquals(new int[]{1402, 12, 29}, date.toJalali(2024, 3, 19));
        assertArrayEquals(new int[]{2024, 3, 19}, date.toGregorian(1402, 12, 29));

        assertEquals("۰١۲۳۴۵۶۷۸۹", PersianDigits.getPersianNumbers("0123456789"));
        date.initGrgDate(2024, 3, 20, 12, 0, 0);
        assertEquals("1 Farvardin 1403", date.getPersianNormalDate(true));
        assertEquals("1 Farvardin", date.getPersianMonthDay(true));
    }

    @Test
    public void legacyFilterModelMigrationComputesEnabledStateAndClearsLegacyLists() {
        // Default-enabled global rule disabled in chat 42.
        FilterModel globalRule = new FilterModel();
        globalRule.regex = "spam";
        globalRule.enabledGroups = new ArrayList<>(Collections.singletonList(0L));
        globalRule.disabledGroups = new ArrayList<>(Collections.singletonList(42L));

        assertTrue(globalRule.migrateFromLegacy(42L));
        assertFalse(globalRule.enabled);
        assertNull(globalRule.enabledGroups);
        assertNull(globalRule.disabledGroups);
        assertFalse("Second migration call must be a no-op", globalRule.migrateFromLegacy(42L));

        // Explicit-allowlist rule enabled only in chat 99.
        FilterModel allowListRule = new FilterModel();
        allowListRule.regex = "promo";
        allowListRule.enabledGroups = new ArrayList<>(Arrays.asList(99L, 100L));
        assertTrue(allowListRule.migrateFromLegacy(99L));
        assertTrue(allowListRule.enabled);
    }

    @Test
    public void migratedFilterModelWithCompiledPatternSerializesCleanlyOnJdk21() {
        FilterModel model = new FilterModel();
        model.regex = "hello.*world";
        model.caseInsensitive = true;
        model.buildPattern();
        assertNotNull(model.pattern);

        String json = new Gson().toJson(model);
        assertTrue(json.contains("hello.*world"));
        assertFalse(json.contains("pattern"));
    }
}
