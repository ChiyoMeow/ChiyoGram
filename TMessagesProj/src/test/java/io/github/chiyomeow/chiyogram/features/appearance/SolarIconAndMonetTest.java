package io.github.chiyomeow.chiyogram.features.appearance;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.telegram.messenger.R;

import java.util.Map;

import io.github.chiyomeow.chiyogram.features.appearance.icons.SolarIconMap;
import io.github.chiyomeow.chiyogram.ui.theme.MonetColors;

/**
 * Verifies deduplicated pure-Java {@link SolarIconMap} parity and {@link MonetColors}
 * token parsing, darkening, harmonization, and dark-name softening offline on the JVM.
 */
public class SolarIconAndMonetTest {

    @Test
    public void solarIconMapContainsAllFourHundredTenDeduplicatedEntries() {
        Map<Integer, Integer> mappings = SolarIconMap.getAllMappings();
        assertEquals(SolarIconMap.ENTRY_COUNT, mappings.size());
        assertEquals(410, mappings.size());

        for (Map.Entry<Integer, Integer> entry : mappings.entrySet()) {
            int source = entry.getKey();
            int target = entry.getValue();
            assertNotEquals("Drawable ID must be non-zero", 0, source);
            assertNotEquals("Target Solar drawable ID must be non-zero", 0, target);
            assertEquals(target, SolarIconMap.getConversion(source));
        }

        // Verify the 3 formerly duplicated keys resolve consistently with first-match-wins.
        assertEquals(R.drawable.msg_ask_question_solar, SolarIconMap.getConversion(R.drawable.msg2_ask_question));
        assertEquals(R.drawable.msg_autodelete_solar, SolarIconMap.getConversion(R.drawable.msg_autodelete));
        assertEquals(R.drawable.msg_videocall_solar, SolarIconMap.getConversion(R.drawable.msg2_videocall));

        // Unknown IDs pass through unchanged.
        assertEquals(0x12345678, SolarIconMap.getConversion(0x12345678));
    }

    @Test
    public void monetColorsParsesBaseTokensAndDarkenSuffixesAccurately() {
        // Standard system tokens with numeric shade suffix must NOT split the shade as a darken percent.
        MonetColors.ParsedToken baseOnly = MonetColors.parseToken("  a1_50  ");
        assertEquals("a1_50", baseOnly.baseToken);
        assertNull(baseOnly.darkenPercent);

        // Explicitly darkened system token splits cleanly into base token + percent.
        MonetColors.ParsedToken darkened = MonetColors.parseToken("a1_50_70");
        assertEquals("a1_50", darkened.baseToken);
        assertEquals(Integer.valueOf(70), darkened.darkenPercent);

        // Avatar base token with darken suffix.
        MonetColors.ParsedToken avatarDarkened = MonetColors.parseToken("monetAvatarBlue_60");
        assertEquals("monetAvatarBlue", avatarDarkened.baseToken);
        assertEquals(Integer.valueOf(60), avatarDarkened.darkenPercent);

        // Unknown suffix does not strip base.
        MonetColors.ParsedToken invalidSuffix = MonetColors.parseToken("a1_50_abc");
        assertEquals("a1_50_abc", invalidSuffix.baseToken);
        assertNull(invalidSuffix.darkenPercent);
    }

    @Test
    public void monetColorsDarkensClampsHarmonizesAndSoftensDarkNames() {
        int white = 0x80FFFFFF;
        assertEquals(white, MonetColors.darkenByPercent(white, 100));
        assertEquals(white, MonetColors.darkenByPercent(white, 150));

        int halfDark = MonetColors.darkenByPercent(white, 50);
        // Alpha preserved (0x80), RGB roughly mid-gray (128).
        assertEquals(0x80, (halfDark >>> 24) & 0xFF);
        int red = (halfDark >>> 16) & 0xFF;
        assertTrue("Expected ~128 luminance channel, got " + red, red >= 126 && red <= 130);

        int clampedLow = MonetColors.darkenByPercent(0xFFFFFFFF, 0);
        int clampedOne = MonetColors.darkenByPercent(0xFFFFFFFF, 1);
        assertEquals(clampedOne, clampedLow);

        // End-to-end token resolution using deterministic mock resource colors.
        int resolvedAccent = MonetColors.resolveTokenColor("a1_600", id -> {
            if (id == android.R.color.system_accent1_600) {
                return 0xFF3366CC;
            }
            if (id == android.R.color.system_neutral1_50) {
                return 0xFFF5F5F5;
            }
            return 0xFF888888;
        });
        assertEquals(0xFF3366CC, resolvedAccent);

        int avatarLight = MonetColors.resolveTokenColor("monetAvatarNameBlue", id ->
                id == android.R.color.system_accent1_600 ? 0xFF3366CC : 0xFFF5F5F5);
        int avatarDark = MonetColors.resolveTokenColor("monetAvatarNameDarkBlue", id ->
                id == android.R.color.system_accent1_600 ? 0xFF3366CC : 0xFFF5F5F5);
        assertNotEquals("Dark avatar name color must be softened toward n1_50", avatarLight, avatarDark);

        assertThrows(IllegalArgumentException.class,
                () -> MonetColors.resolveTokenColor("unknown_token", id -> 0));
    }
}
