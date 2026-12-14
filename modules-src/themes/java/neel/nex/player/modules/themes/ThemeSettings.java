package neel.nex.player.modules.themes;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Properties;

/** The user's glass choice (mode + blur intensity) and the values
 *  last actually applied, kept in host private storage under
 *  files/themes/ like the other modules' settings. Reopening the
 *  module shows the last choice; comparing choice vs applied
 *  drives the Apply / Update button state. Removing the theme
 *  keeps the choice for next time. */
final class ThemeSettings {
    String mode = AkatsukiTheme.MODE_BLUR;
    int blur = AkatsukiTheme.DEFAULT_BLUR;
    String appliedMode = "";
    int appliedBlur = -1;

    private ThemeSettings() {}

    private static File file(Context c) {
        File d = new File(c.getFilesDir(), "themes");
        if (!d.exists()) d.mkdirs();
        return new File(d, "settings.properties");
    }

    static ThemeSettings load(Context c) {
        ThemeSettings s = new ThemeSettings();
        try {
            File f = file(c);
            if (!f.isFile()) return s;
            Properties p = new Properties();
            try (FileInputStream in = new FileInputStream(f)) { p.load(in); }
            s.mode = AkatsukiTheme.MODE_SOLID.equals(p.getProperty("mode"))
                    ? AkatsukiTheme.MODE_SOLID : AkatsukiTheme.MODE_BLUR;
            s.blur = AkatsukiTheme.clampBlur(
                    parse(p.getProperty("blur"), AkatsukiTheme.DEFAULT_BLUR));
            s.appliedMode = p.getProperty("appliedMode", "");
            s.appliedBlur = parse(p.getProperty("appliedBlur"), -1);
        } catch (Exception ignored) {}
        return s;
    }

    void save(Context c) {
        try {
            Properties p = new Properties();
            p.setProperty("mode", mode);
            p.setProperty("blur", String.valueOf(blur));
            p.setProperty("appliedMode", appliedMode);
            p.setProperty("appliedBlur", String.valueOf(appliedBlur));
            try (FileOutputStream out = new FileOutputStream(file(c))) {
                p.store(out, "NexPlayer Themes module");
                out.getFD().sync();
            }
        } catch (Exception ignored) {}
    }

    /** True when the current choice differs from what is applied
     *  (solid normalises blur to 0, matching AkatsukiTheme.spec). */
    boolean dirty() {
        String effMode = AkatsukiTheme.isSolid(mode, blur)
                ? AkatsukiTheme.MODE_SOLID : AkatsukiTheme.MODE_BLUR;
        int effBlur = AkatsukiTheme.isSolid(mode, blur) ? 0 : blur;
        return !effMode.equals(appliedMode) || effBlur != appliedBlur;
    }

    void markApplied() {
        boolean solid = AkatsukiTheme.isSolid(mode, blur);
        appliedMode = solid ? AkatsukiTheme.MODE_SOLID
                : AkatsukiTheme.MODE_BLUR;
        appliedBlur = solid ? 0 : blur;
    }

    private static int parse(String v, int def) {
        try { return Integer.parseInt(v.trim()); }
        catch (Exception e) { return def; }
    }
}
