package neel.nex.player.modules.updates;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.view.View;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModuleSettings;

/** Updates: the NexPlayer update check that used to be built into the
 *  app. A daily check on the first launch of the day (red dot on the
 *  Modules tab when an update waits), Check now, changelog, download
 *  into files/updates and install through the host, which only
 *  accepts NexPlayer itself signed with NexPlayer's key. */
public final class UpdatesModule implements NexModuleSettings, ModuleHost.AppEvents {

    static final String F_DAILY = "daily-check", F_INSTALL = "install";

    private ModuleHost host;
    private final AtomicBoolean checking = new AtomicBoolean();

    @Override public void onLoad(ModuleHost h) { host = h; }

    static String installedVersion(Context c) {
        try {
            String v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            return v == null ? "" : v;
        } catch (Exception e) {
            return "";
        }
    }

    // ---- app start: the daily check ----
    @Override public void onAppStart(final Context app) {
        if (host == null || app == null || !host.featureEnabled(app, F_DAILY)) return;
        if (!checking.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                UpdateState s = new UpdateState(UpdateState.prefs(app));
                String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
                Boolean attention = DailyCheck.run(s, today, installedVersion(app), UpdateCheck::fetch,
                        () -> UpdateDownloader.clearIfIdle(app));
                if (attention != null) host.setAttention(app, attention);
            } catch (Throwable ignored) {
                // A failed background check is retried on a later launch.
            } finally {
                checking.set(false);
            }
        }, "nex-update-daily").start();
    }

    // ---- screen / settings ----
    @Override public View createScreen(Activity activity) {
        return UpdatesScreen.create(activity, host);
    }

    @Override public View createSettings(Activity activity) {
        return UpdatesSettingsView.create(activity, host);
    }

    @Override public void onScreenResume() {}
    @Override public void onScreenPause() {}
    @Override public boolean onBackPressed() { return false; }
    @Override public void onActivityResult(int requestCode, int resultCode, Intent data) {}
    @Override public String itemMenuLabel() { return null; }
    @Override public void onItemMenu(Activity activity, File root, boolean isDirectory,
                                     String displayName, Runnable onDone) {}

    @Override public String removalPrompt(Activity activity) {
        return "Nothing is lost. Update checks stop until you install this module again.";
    }

    @Override public int[] onRemove(Activity activity, ModuleHost.Progress progress,
                                    String[] errorOut) {
        wipe(activity);
        return new int[]{1, 0};
    }

    static void wipe(Context c) {
        UpdateDownloader.clear(c);
        try { UpdateDownloader.dir(c).delete(); } catch (Exception ignored) {}
        new UpdateState(UpdateState.prefs(c)).clearRelease();
        UpdateState.prefs(c).remove("check_day");
    }

    @Override public void lock() {}
}
