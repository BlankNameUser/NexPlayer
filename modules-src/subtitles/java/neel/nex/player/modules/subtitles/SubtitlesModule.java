package neel.nex.player.modules.subtitles;

import android.app.Activity;
import android.content.Intent;
import android.view.View;

import java.io.File;
import java.util.Collections;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModuleSettings;
import neel.nex.player.modules.host.NexModuleTrackActions;

/** Subtitles: "Download subtitles" in the player's Audio & Subtitles
 *  panel (OpenSubtitles, the user's own free API key), and the chosen
 *  subtitle re-attached when the same video plays again. */
public final class SubtitlesModule implements NexModuleTrackActions, NexModuleSettings,
        ModuleHost.PlayerEvents, ModuleHost.PlayerScreenEvents {

    static final String F_DOWNLOAD = "download", F_AUTO_ATTACH = "auto-attach";

    private ModuleHost host;
    private SubtitleSettings settings;
    private SubtitleIndex index;
    /** The file playing now (sanitized URI from the host) and its title. */
    private String currentUri = "", currentTitle = "";

    @Override public void onLoad(ModuleHost h) {
        host = h;
        h.registerPlayerEvents(this);
    }

    private void ready(Activity a) {
        if (settings == null) settings = new SubtitleSettings(a);
        if (index == null) index = new SubtitleIndex(settings.indexFile());
    }

    // ---- NexModuleTrackActions ----
    @Override public List<TrackAction> subtitleActions() {
        return Collections.singletonList(
                new TrackAction("download", "Download subtitles", F_DOWNLOAD));
    }

    @Override public void onTrackAction(Activity player, String actionId) {
        if (host == null || !"download".equals(actionId)) return;
        ready(player);
        SubtitleDialog.show(player, host, settings, index, currentUri, currentTitle,
                this::currentUri);
    }

    // ---- player events ----
    @Override public void onStart(String uri, String title, long durationMs) {
        currentUri = uri == null ? "" : uri;
        currentTitle = title == null ? "" : title;
    }

    @Override public void onPosition(long posMs) {}

    /** Playback ended: no current video until the next onStart. */
    @Override public void onStop(long posMs, boolean completed) {
        currentUri = "";
        currentTitle = "";
    }

    String currentUri() { return currentUri; }

    /** Same video again: attach the subtitle chosen for it last time.
     *  Local only (no network); a missing file is simply skipped. */
    @Override public void onPlayerScreenStart(Activity player, String uri, String title) {
        if (host == null || !host.featureEnabled(player, F_AUTO_ATTACH)) return;
        ready(player);
        SubtitleIndex.Entry e = index.chosen(SubtitleText.videoKey(uri));
        if (e != null) host.playerAddSubtitle(player, new File(e.path), true);
    }

    // ---- settings / screen ----
    @Override public View createSettings(Activity activity) {
        ready(activity);
        return SubtitleSettingsView.create(activity, host, settings, index);
    }

    @Override public View createScreen(Activity activity) { return createSettings(activity); }
    @Override public void onScreenResume() {}
    @Override public void onScreenPause() {}
    @Override public boolean onBackPressed() { return false; }
    @Override public void onActivityResult(int requestCode, int resultCode, Intent data) {}
    @Override public String itemMenuLabel() { return null; }
    @Override public void onItemMenu(Activity activity, File root, boolean isDirectory,
                                     String displayName, Runnable onDone) {}

    @Override public String removalPrompt(Activity activity) {
        return "Your OpenSubtitles API key, login and every downloaded subtitle will be deleted.";
    }

    @Override public int[] onRemove(Activity activity, ModuleHost.Progress progress,
                                    String[] errorOut) {
        ready(activity);
        settings.wipe();
        return new int[]{1, 0};
    }

    @Override public void lock() {}
}
