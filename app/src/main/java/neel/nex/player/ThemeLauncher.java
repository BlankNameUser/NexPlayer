package neel.nex.player;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;

import neel.nex.player.modules.host.ModuleHost;

/** Launcher-icon alias slots (5.0.16-test).
 *
 *  Android launcher icons must be resources inside the APK — a
 *  downloaded .nx can never supply its own launcher bitmap. So
 *  the host predeclares generic activity-alias slots in the
 *  manifest, each with host-drawn icon resources (adaptive-icon
 *  vectors on API 26+, PNGs below):
 *    default  -> .LauncherDefault  (the normal NexPlayer icon)
 *    shuriken -> .LauncherShuriken (host-drawn shuriken)
 *    cloud    -> .LauncherCloud    (host-drawn red cloud)
 *  A theme only CHOICES among these slots via
 *  ThemeSpec.launcherAlias; a new shape needs a host update.
 *  Exactly one alias is enabled at a time: the chosen one is
 *  enabled first, then the others are disabled, always with
 *  DONT_KILL_APP so switching never kills the running player.
 *  MainActivity itself is never disabled (notification intents
 *  target it directly) — only the launcher aliases toggle.
 *  Component enabled-state survives app updates; reconcile() on
 *  app start additionally heals any drift (e.g. theme applied,
 *  then the app updated before the launcher refreshed) and
 *  guarantees remove/delete-theme ends on the default icon. */
final class ThemeLauncher {
    private static final String[] SLOTS = {
            ModuleHost.ThemeSpec.LAUNCHER_DEFAULT,
            ModuleHost.ThemeSpec.LAUNCHER_SHURIKEN,
            ModuleHost.ThemeSpec.LAUNCHER_CLOUD};
    private static final String[] COMPONENTS = {
            ".LauncherDefault", ".LauncherShuriken", ".LauncherCloud"};

    private ThemeLauncher() {}

    static String componentFor(String slot) {
        String s = ModuleHost.ThemeSpec.normalizeLauncher(slot);
        for (int i = 0; i < SLOTS.length; i++) {
            if (SLOTS[i].equals(s)) return COMPONENTS[i];
        }
        return COMPONENTS[0];
    }

    /** Enable the chosen alias, disable the rest. Best-effort:
     *  a launcher that refuses is left as-is rather than crashing
     *  theme apply/remove. */
    static void set(Context c, String slot) {
        try {
            PackageManager pm = c.getPackageManager();
            String chosen = componentFor(slot);
            // Enable first so there is never a moment with no
            // launcher entry at all.
            setState(pm, c, chosen, PackageManager.COMPONENT_ENABLED_STATE_ENABLED);
            for (String comp : COMPONENTS) {
                if (!comp.equals(chosen)) {
                    setState(pm, c, comp,
                            PackageManager.COMPONENT_ENABLED_STATE_DISABLED);
                }
            }
            // Verify exactly the chosen alias ended enabled; one
            // retry covers OEM PackageManagers that drop a write
            // racing the theme-apply recreate.
            int state = pm.getComponentEnabledSetting(
                    new ComponentName(c, c.getPackageName() + chosen));
            if (state != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                setState(pm, c, chosen,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED);
            }
        } catch (Exception ignored) {}
    }

    /** Make the enabled alias match the active theme (or default
     *  when none). No PM writes when already correct, so this is
     *  cheap on every app start and after every app update. */
    static void reconcile(Context c) {
        try {
            ThemeEngine.Active act = ThemeEngine.active(c);
            String desired = componentFor(act == null
                    ? ModuleHost.ThemeSpec.LAUNCHER_DEFAULT : act.launcherAlias);
            PackageManager pm = c.getPackageManager();
            boolean ok = true;
            for (String comp : COMPONENTS) {
                int state = pm.getComponentEnabledSetting(
                        new ComponentName(c, c.getPackageName() + comp));
                boolean enabled = state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        || (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                            && COMPONENTS[0].equals(comp));
                if (enabled != comp.equals(desired)) { ok = false; break; }
            }
            if (!ok) set(c, act == null
                    ? ModuleHost.ThemeSpec.LAUNCHER_DEFAULT : act.launcherAlias);
        } catch (Exception ignored) {}
    }

    private static void setState(PackageManager pm, Context c, String comp,
                                 int state) {
        pm.setComponentEnabledSetting(
                new ComponentName(c, c.getPackageName() + comp), state,
                PackageManager.DONT_KILL_APP);
    }
}
