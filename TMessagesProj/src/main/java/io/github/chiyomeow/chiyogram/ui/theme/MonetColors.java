package io.github.chiyomeow.chiyogram.ui.theme;

import android.os.Build;

import androidx.annotation.RequiresApi;

import com.google.android.material.color.utilities.Blend;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.R;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.IntUnaryOperator;

/**
 * Pure color token resolver and Material You (Monet) color transformation utilities.
 *
 * <p>Kept strictly inside {@code ui/theme} with zero dependency on {@code features/*}
 * so color parsing, harmonization, darkening, and blending remain cleanly layered and
 * testable offline on the JVM.
 */
public final class MonetColors {

    private static final float DARK_NAME_SOFTEN_RATIO = 0.22f;

    public static final class ParsedToken {
        public final String baseToken;
        public final Integer darkenPercent;

        public ParsedToken(String baseToken, Integer darkenPercent) {
            this.baseToken = baseToken;
            this.darkenPercent = darkenPercent;
        }
    }

    private static final Map<String, Integer> SYSTEM_COLOR_IDS;
    private static final Map<String, Integer> AVATAR_BASE_COLORS;

    static {
        Map<String, Integer> ids = new LinkedHashMap<>();
        ids.put("a1_0", android.R.color.system_accent1_0);
        ids.put("a1_10", android.R.color.system_accent1_10);
        ids.put("a1_50", android.R.color.system_accent1_50);
        ids.put("a1_100", android.R.color.system_accent1_100);
        ids.put("a1_200", android.R.color.system_accent1_200);
        ids.put("a1_300", android.R.color.system_accent1_300);
        ids.put("a1_400", android.R.color.system_accent1_400);
        ids.put("a1_500", android.R.color.system_accent1_500);
        ids.put("a1_600", android.R.color.system_accent1_600);
        ids.put("a1_700", android.R.color.system_accent1_700);
        ids.put("a1_800", android.R.color.system_accent1_800);
        ids.put("a1_900", android.R.color.system_accent1_900);
        ids.put("a1_1000", android.R.color.system_accent1_1000);
        ids.put("a2_0", android.R.color.system_accent2_0);
        ids.put("a2_10", android.R.color.system_accent2_10);
        ids.put("a2_50", android.R.color.system_accent2_50);
        ids.put("a2_100", android.R.color.system_accent2_100);
        ids.put("a2_200", android.R.color.system_accent2_200);
        ids.put("a2_300", android.R.color.system_accent2_300);
        ids.put("a2_400", android.R.color.system_accent2_400);
        ids.put("a2_500", android.R.color.system_accent2_500);
        ids.put("a2_600", android.R.color.system_accent2_600);
        ids.put("a2_700", android.R.color.system_accent2_700);
        ids.put("a2_800", android.R.color.system_accent2_800);
        ids.put("a2_900", android.R.color.system_accent2_900);
        ids.put("a2_1000", android.R.color.system_accent2_1000);
        ids.put("a3_0", android.R.color.system_accent3_0);
        ids.put("a3_10", android.R.color.system_accent3_10);
        ids.put("a3_50", android.R.color.system_accent3_50);
        ids.put("a3_100", android.R.color.system_accent3_100);
        ids.put("a3_200", android.R.color.system_accent3_200);
        ids.put("a3_300", android.R.color.system_accent3_300);
        ids.put("a3_400", android.R.color.system_accent3_400);
        ids.put("a3_500", android.R.color.system_accent3_500);
        ids.put("a3_600", android.R.color.system_accent3_600);
        ids.put("a3_700", android.R.color.system_accent3_700);
        ids.put("a3_800", android.R.color.system_accent3_800);
        ids.put("a3_900", android.R.color.system_accent3_900);
        ids.put("a3_1000", android.R.color.system_accent3_1000);
        ids.put("n1_0", android.R.color.system_neutral1_0);
        ids.put("n1_10", android.R.color.system_neutral1_10);
        ids.put("n1_50", android.R.color.system_neutral1_50);
        ids.put("n1_100", android.R.color.system_neutral1_100);
        ids.put("n1_200", android.R.color.system_neutral1_200);
        ids.put("n1_300", android.R.color.system_neutral1_300);
        ids.put("n1_400", android.R.color.system_neutral1_400);
        ids.put("n1_500", android.R.color.system_neutral1_500);
        ids.put("n1_600", android.R.color.system_neutral1_600);
        ids.put("n1_700", android.R.color.system_neutral1_700);
        ids.put("n1_800", android.R.color.system_neutral1_800);
        ids.put("n1_900", android.R.color.system_neutral1_900);
        ids.put("n1_1000", android.R.color.system_neutral1_1000);
        ids.put("n2_0", android.R.color.system_neutral2_0);
        ids.put("n2_10", android.R.color.system_neutral2_10);
        ids.put("n2_50", android.R.color.system_neutral2_50);
        ids.put("n2_100", android.R.color.system_neutral2_100);
        ids.put("n2_200", android.R.color.system_neutral2_200);
        ids.put("n2_300", android.R.color.system_neutral2_300);
        ids.put("n2_400", android.R.color.system_neutral2_400);
        ids.put("n2_500", android.R.color.system_neutral2_500);
        ids.put("n2_600", android.R.color.system_neutral2_600);
        ids.put("n2_700", android.R.color.system_neutral2_700);
        ids.put("n2_800", android.R.color.system_neutral2_800);
        ids.put("n2_900", android.R.color.system_neutral2_900);
        ids.put("n2_1000", android.R.color.system_neutral2_1000);
        ids.put("monetRedLight", R.color.monetRedLight);
        ids.put("monetRedDark", R.color.monetRedDark);
        ids.put("monetRedCall", R.color.monetRedCall);
        ids.put("monetGreenCall", R.color.monetGreenCall);
        SYSTEM_COLOR_IDS = Collections.unmodifiableMap(ids);

        Map<String, Integer> avatars = new LinkedHashMap<>();
        avatars.put("monetAvatarRed", 0xffFF845E);
        avatars.put("monetAvatarOrange", 0xffFEBB5B);
        avatars.put("monetAvatarViolet", 0xffB694F9);
        avatars.put("monetAvatarGreen", 0xff9AD164);
        avatars.put("monetAvatarCyan", 0xff5BCBE3);
        avatars.put("monetAvatarBlue", 0xff5CAFFA);
        avatars.put("monetAvatarPink", 0xffFF8AAC);
        avatars.put("monetAvatarNameRed", 0xffCC5049);
        avatars.put("monetAvatarNameOrange", 0xffD67722);
        avatars.put("monetAvatarNameViolet", 0xff955CDB);
        avatars.put("monetAvatarNameGreen", 0xff40A920);
        avatars.put("monetAvatarNameCyan", 0xff309EBA);
        avatars.put("monetAvatarNameBlue", 0xff368AD1);
        avatars.put("monetAvatarNamePink", 0xffC7508B);
        avatars.put("monetAvatarNameDarkRed", 0xffCC5049);
        avatars.put("monetAvatarNameDarkOrange", 0xffD67722);
        avatars.put("monetAvatarNameDarkViolet", 0xff955CDB);
        avatars.put("monetAvatarNameDarkGreen", 0xff40A920);
        avatars.put("monetAvatarNameDarkCyan", 0xff309EBA);
        avatars.put("monetAvatarNameDarkBlue", 0xff368AD1);
        avatars.put("monetAvatarNameDarkPink", 0xffC7508B);
        AVATAR_BASE_COLORS = Collections.unmodifiableMap(avatars);
    }

    private MonetColors() {
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    public static int getColor(String color) {
        try {
            return resolveTokenColor(color, id -> ApplicationLoader.applicationContext.getColor(id));
        } catch (Exception e) {
            FileLog.e("Error loading color " + color, e);
            return 0;
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    public static int harmonizeColor(int baseColor) {
        int accentColor = resolveBaseColor("a1_600", id -> ApplicationLoader.applicationContext.getColor(id));
        return harmonizeColor(baseColor, accentColor);
    }

    public static int harmonizeColor(int baseColor, int accentColor) {
        return Blend.harmonize(baseColor, accentColor);
    }

    public static boolean canResolveBaseToken(String token) {
        return token != null && (SYSTEM_COLOR_IDS.containsKey(token) || AVATAR_BASE_COLORS.containsKey(token));
    }

    public static ParsedToken parseToken(String color) {
        String rawColor = color == null ? "" : color.trim();
        String baseColor = rawColor;
        Integer darkenPercent = null;

        int lastUnderscore = rawColor.lastIndexOf('_');
        if (lastUnderscore > 0 && lastUnderscore < rawColor.length() - 1) {
            String suffix = rawColor.substring(lastUnderscore + 1);
            String candidateBase = rawColor.substring(0, lastUnderscore);
            if (isDigitsOnly(suffix) && canResolveBaseToken(candidateBase)) {
                baseColor = candidateBase;
                darkenPercent = Integer.parseInt(suffix);
            }
        }
        return new ParsedToken(baseColor, darkenPercent);
    }

    public static int resolveTokenColor(String color, IntUnaryOperator resourceColorResolver) {
        ParsedToken parsed = parseToken(color);
        int resolvedColor = resolveBaseColor(parsed.baseToken, resourceColorResolver);
        if (parsed.darkenPercent != null) {
            resolvedColor = darkenByPercent(resolvedColor, parsed.darkenPercent);
        }
        return resolvedColor;
    }

    private static int resolveBaseColor(String color, IntUnaryOperator resourceColorResolver) {
        Integer id = SYSTEM_COLOR_IDS.get(color);
        if (id != null) {
            return resourceColorResolver.applyAsInt(id);
        }

        Integer avatarBaseColor = AVATAR_BASE_COLORS.get(color);
        if (avatarBaseColor != null) {
            int accentColor = resolveBaseColor("a1_600", resourceColorResolver);
            int harmonizedColor = harmonizeColor(avatarBaseColor, accentColor);
            if (color.startsWith("monetAvatarNameDark")) {
                int neutralTextColor = resolveBaseColor("n1_50", resourceColorResolver);
                return blendArgb(harmonizedColor, neutralTextColor, DARK_NAME_SOFTEN_RATIO);
            }
            return harmonizedColor;
        }

        throw new IllegalArgumentException("Unknown Monet color token: " + color);
    }

    public static int darkenByPercent(int argb, int percent) {
        int normalizedPercent = Math.max(1, Math.min(100, percent));
        if (normalizedPercent == 100) {
            return argb;
        }

        float[] hsl = new float[3];
        rgbToHsl((argb >>> 16) & 0xFF, (argb >>> 8) & 0xFF, argb & 0xFF, hsl);
        hsl[2] = clampFloat(hsl[2] * normalizedPercent / 100f, 0f, 1f);

        int darkenedRgb = hslToRgb(hsl);
        int alpha = (argb >>> 24) & 0xFF;
        return (alpha << 24) | (darkenedRgb & 0x00FFFFFF);
    }

    static int blendArgb(int color1, int color2, float ratio) {
        float inverseRatio = 1f - ratio;
        float a = ((color1 >>> 24) & 0xFF) * inverseRatio + ((color2 >>> 24) & 0xFF) * ratio;
        float r = ((color1 >>> 16) & 0xFF) * inverseRatio + ((color2 >>> 16) & 0xFF) * ratio;
        float g = ((color1 >>> 8) & 0xFF) * inverseRatio + ((color2 >>> 8) & 0xFF) * ratio;
        float b = (color1 & 0xFF) * inverseRatio + (color2 & 0xFF) * ratio;
        return (clampByte(Math.round(a)) << 24)
                | (clampByte(Math.round(r)) << 16)
                | (clampByte(Math.round(g)) << 8)
                | clampByte(Math.round(b));
    }

    private static void rgbToHsl(int r, int g, int b, float[] outHsl) {
        float rf = r / 255f;
        float gf = g / 255f;
        float bf = b / 255f;

        float max = Math.max(rf, Math.max(gf, bf));
        float min = Math.min(rf, Math.min(gf, bf));
        float delta = max - min;

        float h;
        float s;
        float l = (max + min) / 2f;

        if (max == min) {
            h = 0f;
            s = 0f;
        } else {
            if (max == rf) {
                h = ((gf - bf) / delta) % 6f;
            } else if (max == gf) {
                h = ((bf - rf) / delta) + 2f;
            } else {
                h = ((rf - gf) / delta) + 4f;
            }
            s = delta / (1f - Math.abs(2f * l - 1f));
        }

        h = (h * 60f) % 360f;
        if (h < 0f) {
            h += 360f;
        }

        outHsl[0] = clampFloat(h, 0f, 360f);
        outHsl[1] = clampFloat(s, 0f, 1f);
        outHsl[2] = clampFloat(l, 0f, 1f);
    }

    private static int hslToRgb(float[] hsl) {
        float h = hsl[0];
        float s = hsl[1];
        float l = hsl[2];

        float c = (1f - Math.abs(2f * l - 1f)) * s;
        float m = l - 0.5f * c;
        float x = c * (1f - Math.abs((h / 60f) % 2f - 1f));

        int hueSegment = (int) h / 60;
        int r = 0;
        int g = 0;
        int b = 0;

        switch (hueSegment) {
            case 0:
                r = Math.round(255f * (c + m));
                g = Math.round(255f * (x + m));
                b = Math.round(255f * m);
                break;
            case 1:
                r = Math.round(255f * (x + m));
                g = Math.round(255f * (c + m));
                b = Math.round(255f * m);
                break;
            case 2:
                r = Math.round(255f * m);
                g = Math.round(255f * (c + m));
                b = Math.round(255f * (x + m));
                break;
            case 3:
                r = Math.round(255f * m);
                g = Math.round(255f * (x + m));
                b = Math.round(255f * (c + m));
                break;
            case 4:
                r = Math.round(255f * (x + m));
                g = Math.round(255f * m);
                b = Math.round(255f * (c + m));
                break;
            case 5:
            case 6:
                r = Math.round(255f * (c + m));
                g = Math.round(255f * m);
                b = Math.round(255f * (x + m));
                break;
            default:
                break;
        }

        return (0xFF << 24)
                | (clampByte(r) << 16)
                | (clampByte(g) << 8)
                | clampByte(b);
    }

    private static float clampFloat(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static int clampByte(int value) {
        return Math.max(0, Math.min(255, value));
    }

    private static boolean isDigitsOnly(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) {
                return false;
            }
        }
        return !value.isEmpty();
    }
}
