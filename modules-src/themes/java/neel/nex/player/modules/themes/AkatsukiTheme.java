package neel.nex.player.modules.themes;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

import neel.nex.player.modules.host.ModuleHost;

/** Akatsuki theme spec: palette picked from the red-moon Itachi
 *  wallpaper — navy-black night, blood-red moon accent, cream
 *  text, deep maroon borders. Artwork is personal-use fan art
 *  supplied by the user; it ships inside this .nx only.
 *
 *  1.0.1 adds glass controls: mode "blur" (frosted glass over the
 *  wallpaper) or "solid" (opaque surfaces, no blur), plus a blur
 *  intensity 0..100 where 0 is solid/no blur and 100 is maximum
 *  frost. These ride the additive ThemeSpec fields (mode /
 *  blurIntensity, icon slots, launcher alias) via
 *  ThemeSpec.Builder on hosts that carry them (5.0.16-test+).
 *  The builder is reached reflectively so this same .nx also
 *  installs on an older host: there it falls back to the legacy
 *  spec, with solid mode encoded as "no wallpaper", which is a
 *  true solid look on the old engine. */
final class AkatsukiTheme {
    static final String THEME_ID = "akatsuki";
    static final String NAME = "Akatsuki";

    static final String MODE_BLUR = "blur";
    static final String MODE_SOLID = "solid";
    static final int DEFAULT_BLUR = 65;
    static final int MAX_BLUR = 100;

    static final int BACKGROUND = 0xFF0D1017; // navy-black night
    static final int SURFACE = 0xFF1C1016;    // dark maroon-black glass
    static final int TEXT = 0xFFF5E9DC;       // warm cream
    static final int SECONDARY = 0xFFD8B4AC;  // pale rose-grey
    static final int ACCENT = 0xFFC1272D;     // Akatsuki cloud red
    static final int FOCUS = 0xFFFF5A5F;      // bright moon red
    static final int BORDER = 0xFF6E2430;     // deep maroon
    static final int ACCENT_SOFT = 0xFF3A1218;
    static final int ON_ACCENT = 0xFFFFF3E6;

    private AkatsukiTheme() {}

    static ModuleHost.Palette palette() {
        return new ModuleHost.Palette(BACKGROUND, SURFACE, TEXT, SECONDARY,
                ACCENT, FOCUS, BORDER, ACCENT_SOFT, ON_ACCENT);
    }

    static int clampBlur(int blur) {
        return Math.max(0, Math.min(MAX_BLUR, blur));
    }

    /** Solid wins over the slider: solid mode, or blur 0, means
     *  opaque surfaces and no frost anywhere. */
    static boolean isSolid(String mode, int blur) {
        return MODE_SOLID.equals(mode) || clampBlur(blur) == 0;
    }

    /** Icon slots (signed asset names; "" would keep the host
     *  icon): cloud for Modules only, shuriken for
     *  refresh/Settings, shuriken launcher alias. Home/Videos/
     *  Network keep normal themed host icons (1.0.2). */
    static final String ICON_CLOUD = "cloud.png";
    static final String ICON_SHURIKEN = "shuriken.png";
    static final String LAUNCHER_ALIAS = "shuriken";

    /** Default spec (blur mode, default intensity). */
    static ModuleHost.ThemeSpec spec() {
        return spec(MODE_BLUR, DEFAULT_BLUR);
    }

    static ModuleHost.ThemeSpec spec(String mode, int blurIntensity) {
        int blur = clampBlur(blurIntensity);
        boolean solid = isSolid(mode, blur);
        String effMode = solid ? MODE_SOLID : MODE_BLUR;
        int effBlur = solid ? 0 : blur;
        ModuleHost.ThemeSpec spec = buildViaBuilder(effMode, effBlur);
        if (spec != null) return spec;
        // Older host without the builder: legacy spec. Solid
        // drops the wallpaper so the old engine renders opaque
        // surfaces over the solid background.
        return new ModuleHost.ThemeSpec(THEME_ID, NAME, palette(),
                solid ? "" : "wallpaper.jpg", ICON_CLOUD, 22);
    }

    /** ThemeSpec.Builder path (mode / blurIntensity / icon slots /
     *  launcher alias), or null when the host contract predates
     *  it. Wallpaper always ships; the host decides how solid
     *  surfaces treat it. */
    private static ModuleHost.ThemeSpec buildViaBuilder(
            String mode, int blur) {
        try {
            Class<?> builderClass = Class.forName(
                    "neel.nex.player.modules.host.ModuleHost$ThemeSpec$Builder");
            Constructor<?> ctor = builderClass.getConstructor(
                    String.class, String.class, ModuleHost.Palette.class);
            Object b = ctor.newInstance(THEME_ID, NAME, palette());
            call(b, "wallpaper", "wallpaper.jpg");
            call(b, "accent", ICON_CLOUD);
            call(b, "cornerRadiusDp", 22);
            call(b, "mode", mode);
            call(b, "blurIntensity", blur);
            call(b, "refreshIcon", ICON_SHURIKEN);
            // 1.0.2: only Modules gets the cloud; Home/Videos/
            // Network keep normal themed host icons.
            call(b, "navModulesIcon", ICON_CLOUD);
            call(b, "navSettingsIcon", ICON_SHURIKEN);
            call(b, "launcherAlias", LAUNCHER_ALIAS);
            Method build = builderClass.getMethod("build");
            return (ModuleHost.ThemeSpec) build.invoke(b);
        } catch (Exception e) {
            return null;
        }
    }

    private static void call(Object builder, String name, Object arg)
            throws Exception {
        Class<?> type = arg instanceof Integer ? int.class : String.class;
        builder.getClass().getMethod(name, type).invoke(builder, arg);
    }
}
