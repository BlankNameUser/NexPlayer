package neel.nex.player.modules.nxtheme;

import android.content.Context;
import android.graphics.Color;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Properties;
import java.util.zip.CRC32;

import neel.nex.player.modules.host.ModuleHost;

/** The user's own theme draft: palette roles, glass settings,
 *  icon choices and the images they loaded themselves. Nothing
 *  is preloaded — the draft starts as a neutral graphite palette
 *  with no wallpaper and no icons, and every image on disk was
 *  picked by the user. Persisted in files/nexplayer-theme/
 *  (draft.properties + one .bin per image slot), auto-saved on
 *  every change. A named preset snapshot (preset.properties +
 *  preset-*.bin copies) is written only when the user taps
 *  Save preset. The applied fingerprint records exactly what
 *  was last handed to the host, which drives the dirty state. */
final class ThemeDraft {
    static final String THEME_ID = "user-theme";
    static final String THEME_NAME = "Custom Theme";

    // Image slots; keys match ModuleHost SLOT_* values.
    static final String[] SLOTS = {
            ModuleHost.SLOT_WALLPAPER, ModuleHost.SLOT_HEADER,
            ModuleHost.SLOT_REFRESH, ModuleHost.SLOT_NAV_HOME,
            ModuleHost.SLOT_NAV_VIDEOS, ModuleHost.SLOT_NAV_NETWORK,
            ModuleHost.SLOT_NAV_MODULES, ModuleHost.SLOT_NAV_SETTINGS};
    static final long WALLPAPER_MAX_BYTES = 8L * 1024 * 1024;
    static final long ICON_MAX_BYTES = 2L * 1024 * 1024;

    // Palette roles (ARGB). navColor 0 = use surface.
    int background, surface, text, secondary, accent, focus;
    int border, accentSoft, onAccent, navColor;
    String mode = ModuleHost.ThemeSpec.MODE_BLUR;
    int blurIntensity = 50;
    String blurStyle = ModuleHost.ThemeSpec.BLUR_FROST;
    String launcherAlias = ModuleHost.ThemeSpec.LAUNCHER_DEFAULT;
    boolean refreshInvert = false;
    int cornerRadius = 20;
    /** Fingerprint of the draft as last applied ("" = never). */
    String appliedFingerprint = "";

    private ThemeDraft() { applyPreset(PRESETS[0]); }

    // ---- neutral colour-only presets (no artwork) ----
    static final class Preset {
        final String name;
        final int[] roles; // bg, surface, text, secondary, accent,
                           // focus, border, accentSoft, onAccent
        Preset(String name, int... roles) {
            this.name = name; this.roles = roles;
        }
    }

    static final Preset[] PRESETS = {
            new Preset("Graphite", 0xFF16181D, 0xFF23262D, 0xFFF2F3F5,
                    0xFFA8ADB8, 0xFF7C8DA6, 0xFF9DB2CC, 0xFF3A3F49,
                    0xFF2A3038, 0xFFFFFFFF),
            new Preset("Ocean", 0xFF0B1B26, 0xFF12303F, 0xFFEAF6FB,
                    0xFF9FC3D4, 0xFF2E86AB, 0xFF5FB8D9, 0xFF1E4A5E,
                    0xFF173C4D, 0xFFFFFFFF),
            new Preset("Forest", 0xFF101A12, 0xFF1B2B1E, 0xFFEEF5EA,
                    0xFFA9BFA4, 0xFF4C956C, 0xFF7FBF92, 0xFF2E4A34,
                    0xFF233A28, 0xFFFFFFFF),
            new Preset("Sunset", 0xFF211418, 0xFF35222B, 0xFFFFF1E6,
                    0xFFD8B4A6, 0xFFE07A5F, 0xFFF2A65A, 0xFF5A3542,
                    0xFF422A33, 0xFFFFFFFF),
            new Preset("Rose", 0xFF1E141A, 0xFF2E1F28, 0xFFFBEEF3,
                    0xFFD3AFC0, 0xFFC86B8A, 0xFFE79AB4, 0xFF4E3242,
                    0xFF3B2733, 0xFFFFFFFF),
            new Preset("Mono Light", 0xFFF2F2F4, 0xFFFFFFFF, 0xFF1A1B1E,
                    0xFF62666E, 0xFF3A3F47, 0xFF5A6270, 0xFFD8DADE,
                    0xFFE4E6EA, 0xFFFFFFFF),
    };

    void applyPreset(Preset p) {
        background = p.roles[0]; surface = p.roles[1]; text = p.roles[2];
        secondary = p.roles[3]; accent = p.roles[4]; focus = p.roles[5];
        border = p.roles[6]; accentSoft = p.roles[7]; onAccent = p.roles[8];
        navColor = 0;
    }

    void resetToDefaults() {
        applyPreset(PRESETS[0]);
        mode = ModuleHost.ThemeSpec.MODE_BLUR;
        blurIntensity = 50;
        blurStyle = ModuleHost.ThemeSpec.BLUR_FROST;
        launcherAlias = ModuleHost.ThemeSpec.LAUNCHER_DEFAULT;
        refreshInvert = false;
        cornerRadius = 20;
    }

    ModuleHost.Palette palette() {
        return new ModuleHost.Palette(background, surface, text, secondary,
                accent, focus, border, accentSoft, onAccent);
    }

    boolean solid() {
        return ModuleHost.ThemeSpec.MODE_SOLID.equals(mode);
    }

    // ---- editable colour roles ----
    static final String[] ROLE_KEYS = {"background", "surface", "text",
            "secondary", "accent", "focus", "border", "nav"};
    static final String[] ROLE_LABELS = {"Background", "Cards", "Text",
            "Secondary", "Accent", "Focus", "Border", "Nav bar"};

    int roleColor(String key) {
        switch (key) {
            case "background": return background;
            case "surface": return surface;
            case "text": return text;
            case "secondary": return secondary;
            case "accent": return accent;
            case "focus": return focus;
            case "border": return border;
            case "nav": return navColor;
            default: return accent;
        }
    }

    void setRoleColor(String key, int argb) {
        int opaque = Color.rgb(Color.red(argb), Color.green(argb),
                Color.blue(argb));
        switch (key) {
            case "background": background = opaque; break;
            case "surface": surface = opaque; break;
            case "text": text = opaque; break;
            case "secondary": secondary = opaque; break;
            case "accent":
                accent = opaque;
                // Keep the derived roles harmonious: soft = accent
                // washed into the card colour, onAccent = whichever
                // of black/white reads better on the accent.
                accentSoft = blend(surface, accent, 0.28f);
                onAccent = luminance(accent) > 0.55f
                        ? 0xFF14161A : 0xFFFFFFFF;
                break;
            case "focus": focus = opaque; break;
            case "border": border = opaque; break;
            case "nav": navColor = argb == 0 ? 0 : opaque; break;
            default: break;
        }
    }

    static int blend(int a, int b, float t) {
        return Color.rgb(
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a)
                        + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a)
                        + (Color.blue(b) - Color.blue(a)) * t));
    }

    static float luminance(int argb) {
        return (0.299f * Color.red(argb) + 0.587f * Color.green(argb)
                + 0.114f * Color.blue(argb)) / 255f;
    }

    static int withAlpha(int argb, int alpha) {
        return (alpha << 24) | (argb & 0x00FFFFFF);
    }

    static String hex(int argb) {
        return String.format("#%06X", argb & 0xFFFFFF);
    }

    // ---- storage ----
    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "nexplayer-theme");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static File slotFile(Context c, String slot) {
        return new File(dir(c), slot + ".bin");
    }

    static boolean hasSlot(Context c, String slot) {
        File f = slotFile(c, slot);
        return f.isFile() && f.length() > 0;
    }

    static byte[] readSlot(Context c, String slot) {
        File f = slotFile(c, slot);
        if (!f.isFile() || f.length() == 0) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] data = new byte[(int) f.length()];
            int off = 0;
            while (off < data.length) {
                int n = in.read(data, off, data.length - off);
                if (n < 0) break;
                off += n;
            }
            return off == data.length ? data : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** Atomic slot write (tmp + rename) so a killed process can
     *  never leave a half-written image behind. */
    static boolean writeSlot(Context c, String slot, byte[] data) {
        File tmp = new File(dir(c), slot + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
            out.getFD().sync();
        } catch (IOException e) {
            tmp.delete();
            return false;
        }
        File dst = slotFile(c, slot);
        if (dst.exists()) dst.delete();
        return tmp.renameTo(dst);
    }

    static void clearSlot(Context c, String slot) {
        slotFile(c, slot).delete();
    }

    private Properties toProperties() {
        Properties p = new Properties();
        p.setProperty("background", hex(background));
        p.setProperty("surface", hex(surface));
        p.setProperty("text", hex(text));
        p.setProperty("secondary", hex(secondary));
        p.setProperty("accent", hex(accent));
        p.setProperty("focus", hex(focus));
        p.setProperty("border", hex(border));
        p.setProperty("accentSoft", hex(accentSoft));
        p.setProperty("onAccent", hex(onAccent));
        p.setProperty("navColor", navColor == 0 ? "auto" : hex(navColor));
        p.setProperty("mode", mode);
        p.setProperty("blurIntensity", String.valueOf(blurIntensity));
        p.setProperty("blurStyle", blurStyle);
        p.setProperty("launcherAlias", launcherAlias);
        p.setProperty("refreshInvert", String.valueOf(refreshInvert));
        p.setProperty("cornerRadius", String.valueOf(cornerRadius));
        p.setProperty("appliedFingerprint", appliedFingerprint);
        return p;
    }

    private void fromProperties(Properties p) {
        background = parseColor(p.getProperty("background"), background);
        surface = parseColor(p.getProperty("surface"), surface);
        text = parseColor(p.getProperty("text"), text);
        secondary = parseColor(p.getProperty("secondary"), secondary);
        accent = parseColor(p.getProperty("accent"), accent);
        focus = parseColor(p.getProperty("focus"), focus);
        border = parseColor(p.getProperty("border"), border);
        accentSoft = parseColor(p.getProperty("accentSoft"), accentSoft);
        onAccent = parseColor(p.getProperty("onAccent"), onAccent);
        String nav = p.getProperty("navColor", "auto");
        navColor = "auto".equals(nav) ? 0 : parseColor(nav, 0);
        mode = ModuleHost.ThemeSpec.normalizeMode(
                p.getProperty("mode", mode));
        blurIntensity = clamp(parseInt(p.getProperty("blurIntensity"), 50),
                0, 100);
        blurStyle = ModuleHost.ThemeSpec.normalizeBlurStyle(
                p.getProperty("blurStyle", blurStyle));
        launcherAlias = ModuleHost.ThemeSpec.normalizeLauncher(
                p.getProperty("launcherAlias", launcherAlias));
        refreshInvert = Boolean.parseBoolean(
                p.getProperty("refreshInvert", "false"));
        cornerRadius = clamp(parseInt(p.getProperty("cornerRadius"), 20),
                0, 40);
        appliedFingerprint = p.getProperty("appliedFingerprint", "");
    }

    static ThemeDraft load(Context c) {
        ThemeDraft d = new ThemeDraft();
        Properties p = readProperties(new File(dir(c), "draft.properties"));
        if (p != null) d.fromProperties(p);
        return d;
    }

    void save(Context c) {
        writeProperties(new File(dir(c), "draft.properties"), toProperties());
    }

    /** Explicit preset snapshot: settings + copies of slot images. */
    boolean savePreset(Context c) {
        boolean ok = writeProperties(
                new File(dir(c), "preset.properties"), toProperties());
        for (String slot : SLOTS) {
            File src = slotFile(c, slot);
            File dst = new File(dir(c), "preset-" + slot + ".bin");
            if (src.isFile()) ok &= copy(src, dst);
            else dst.delete();
        }
        return ok;
    }

    boolean hasPreset(Context c) {
        return new File(dir(c), "preset.properties").isFile();
    }

    boolean loadPreset(Context c) {
        Properties p = readProperties(new File(dir(c), "preset.properties"));
        if (p == null) return false;
        String keepApplied = appliedFingerprint;
        fromProperties(p);
        appliedFingerprint = keepApplied;
        for (String slot : SLOTS) {
            File src = new File(dir(c), "preset-" + slot + ".bin");
            File dst = slotFile(c, slot);
            if (src.isFile()) copy(src, dst);
            else dst.delete();
        }
        save(c);
        return true;
    }

    /** Everything about the current draft that would change the
     *  applied theme, including slot image contents (CRC). */
    String fingerprint(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append(background).append(',').append(surface).append(',')
                .append(text).append(',').append(secondary).append(',')
                .append(accent).append(',').append(focus).append(',')
                .append(border).append(',').append(accentSoft).append(',')
                .append(onAccent).append(',').append(navColor).append(',')
                .append(mode).append(',').append(blurIntensity).append(',')
                .append(blurStyle).append(',').append(launcherAlias)
                .append(',').append(refreshInvert).append(',')
                .append(cornerRadius);
        for (String slot : SLOTS) {
            byte[] data = readSlot(c, slot);
            if (data == null) {
                sb.append('|').append(slot).append(":none");
            } else {
                CRC32 crc = new CRC32();
                crc.update(data);
                sb.append('|').append(slot).append(':')
                        .append(data.length).append(':').append(crc.getValue());
            }
        }
        return sb.toString();
    }

    boolean dirty(Context c) {
        return !fingerprint(c).equals(appliedFingerprint);
    }

    void markApplied(Context c) {
        appliedFingerprint = fingerprint(c);
        save(c);
    }

    /** Delete the whole draft folder (module removal / reset of
     *  images). Returns false if anything could not be deleted. */
    static boolean wipe(Context c) {
        File d = new File(c.getFilesDir(), "nexplayer-theme");
        return deleteTree(d);
    }

    private static boolean deleteTree(File f) {
        boolean ok = true;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) ok &= deleteTree(k);
        }
        return f.delete() && ok || !f.exists();
    }

    // ---- small helpers ----
    private static Properties readProperties(File f) {
        if (!f.isFile()) return null;
        Properties p = new Properties();
        try (FileInputStream in = new FileInputStream(f)) {
            p.load(in);
            return p;
        } catch (IOException e) {
            return null;
        }
    }

    private static boolean writeProperties(File f, Properties p) {
        try (FileOutputStream out = new FileOutputStream(f)) {
            p.store(out, "NexPlayer Theme module");
            out.getFD().sync();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean copy(File src, File dst) {
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.getFD().sync();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    static int parseColor(String s, int def) {
        if (s == null) return def;
        try {
            return Color.parseColor(s.trim());
        } catch (IllegalArgumentException e) {
            return def;
        }
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
