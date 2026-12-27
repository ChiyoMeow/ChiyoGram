package org.telegram.ui;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.R;

import java.util.ArrayList;
import java.util.List;

public class LauncherIconController {
    public static void tryFixLauncherIconIfNeeded() {
        for (LauncherIcon icon : LauncherIcon.values()) {
            if (isEnabled(icon)) {
                return;
            }
        }

        setIcon(LauncherIcon.SAKURA);
    }

    public static boolean isEnabled(LauncherIcon icon) {
        Context ctx = ApplicationLoader.applicationContext;
        return isEnabled(ctx, ctx.getPackageManager(), icon);
    }

    private static boolean isEnabled(Context ctx, PackageManager pm, LauncherIcon icon) {
        int state = pm.getComponentEnabledSetting(icon.getComponentName(ctx));
        return state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                || (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && icon == LauncherIcon.SAKURA);
    }

    public static void setIcon(LauncherIcon icon) {
        Context ctx = ApplicationLoader.applicationContext;
        PackageManager pm = ctx.getPackageManager();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            List<PackageManager.ComponentEnabledSetting> updates = new ArrayList<>();
            if (!isEnabled(ctx, pm, icon)) {
                updates.add(new PackageManager.ComponentEnabledSetting(
                        icon.getComponentName(ctx),
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP
                ));
            }
            for (LauncherIcon i : LauncherIcon.values()) {
                if (i != icon && isEnabled(ctx, pm, i)) {
                    updates.add(new PackageManager.ComponentEnabledSetting(
                            i.getComponentName(ctx),
                            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            PackageManager.DONT_KILL_APP
                    ));
                }
            }
            if (!updates.isEmpty()) {
                pm.setComponentEnabledSettings(updates);
            }
            return;
        }

        if (!isEnabled(ctx, pm, icon)) {
            pm.setComponentEnabledSetting(
                    icon.getComponentName(ctx),
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
            );
        }
        for (LauncherIcon i : LauncherIcon.values()) {
            if (i != icon && isEnabled(ctx, pm, i)) {
                pm.setComponentEnabledSetting(
                        i.getComponentName(ctx),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                );
            }
        }
    }

    public enum LauncherIcon {
        SAKURA("BlueIcon", R.color.chiyogram_icon_sakura_bg, R.drawable.ic_launcher_chiyo_foreground_white, R.string.AppIconChiyoSakura),
        MILK_PINK("DefaultIcon", R.color.chiyogram_icon_milk_pink_bg, R.drawable.ic_launcher_chiyo_foreground_white, R.string.AppIconChiyoMilkPink),
        BERRY_ROSE("ColorfulIcon", R.color.chiyogram_icon_berry_rose_bg, R.drawable.ic_launcher_chiyo_foreground_white, R.string.AppIconChiyoBerryRose),
        PEACH("GoogleIcon", R.color.chiyogram_icon_peach_bg, R.drawable.ic_launcher_chiyo_foreground_white, R.string.AppIconChiyoPeach),
        LAVENDER("NeonIcon", R.color.chiyogram_icon_lavender_bg, R.drawable.ic_launcher_chiyo_foreground_white, R.string.AppIconChiyoLavender),
        PERIWINKLE("BlurBlueIcon", R.color.chiyogram_icon_periwinkle_bg, R.drawable.ic_launcher_chiyo_foreground_white, R.string.AppIconChiyoPeriwinkle),
        MINT("DarkGreenIcon", R.color.chiyogram_icon_mint_bg, R.drawable.ic_launcher_chiyo_foreground_white, R.string.AppIconChiyoMint),
        CREAM("DarkBlueIcon", R.color.chiyogram_icon_cream_bg, R.drawable.ic_launcher_chiyo_foreground_cream, R.string.AppIconChiyoCream),
        MIDNIGHT("NielloIcon", R.color.chiyogram_icon_midnight_bg, R.drawable.ic_launcher_chiyo_foreground_midnight, R.string.AppIconChiyoMidnight),
        TELEGRAM("TelegramIcon", R.drawable.icon_background_sa, R.mipmap.icon_foreground_sa, R.string.AppIconTelegramOriginal),
        VINTAGE("VintageIcon", R.drawable.icon_6_background_sa, R.mipmap.icon_6_foreground_sa, R.string.AppIconVintage),
        AQUA("AquaIcon", R.drawable.icon_4_background_sa, R.mipmap.icon_foreground_sa, R.string.AppIconAqua),
        PREMIUM("PremiumIcon", R.drawable.icon_3_background_sa, R.mipmap.icon_3_foreground_sa, R.string.AppIconPremium),
        TURBO("TurboIcon", R.drawable.icon_5_background_sa, R.mipmap.icon_5_foreground_sa, R.string.AppIconTurbo),
        NOX("NoxIcon", R.mipmap.icon_2_background_sa, R.mipmap.icon_foreground_sa, R.string.AppIconNox);

        public final String key;
        public final int background;
        public final int foreground;
        public final int title;
        public final boolean premium;

        private ComponentName componentName;

        public ComponentName getComponentName(Context ctx) {
            if (componentName == null) {
                componentName = new ComponentName(ctx.getPackageName(), "org.telegram.messenger." + key);
            }
            return componentName;
        }

        LauncherIcon(String key, int background, int foreground, int title) {
            this(key, background, foreground, title, false);
        }

        LauncherIcon(String key, int background, int foreground, int title, boolean premium) {
            this.key = key;
            this.background = background;
            this.foreground = foreground;
            this.title = title;
            this.premium = premium;
        }

        public boolean isNekoX() {
            return false;
        }
    }
}
