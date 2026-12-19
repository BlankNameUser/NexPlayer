package neel.nex.player.modules.skipintro;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModulePlayerControls;
import neel.nex.player.modules.host.NexModuleSettings;

/** Skip Intro: mark a show's intro and credits once per folder from the
 *  player's tool row; every file in that folder then skips them on its
 *  own while it plays. */
public final class SkipIntroModule implements NexModulePlayerControls, NexModuleSettings,
        ModuleHost.PlayerEvents, ModuleHost.PlayerScreenEvents {

    static final String F_INTRO = "intro", F_CREDITS = "credits";
    static final String BUTTON_ID = "mark", ICON = "skip.png";

    private ModuleHost host;
    private SkipStore store;
    private final SkipRule rule = new SkipRule();
    private WeakReference<Activity> player = new WeakReference<>(null);
    private String folder = "";
    private long duration;
    private SkipMarks marks;

    @Override public void onLoad(ModuleHost h) {
        host = h;
        h.registerPlayerEvents(this);
    }

    private SkipStore store(Activity a) {
        if (store == null) store = new SkipStore(a);
        return store;
    }

    // ---- player controls ----
    @Override public String playerDragFeature(int side) {
        return null;
    }

    @Override public void onPlayerDrag(Activity p, int side, int phase, float fraction) {}

    @Override public List<ToolButton> playerToolButtons() {
        return Collections.singletonList(new ToolButton(BUTTON_ID, "Skip intro", ICON, F_INTRO));
    }

    @Override public void onToolButton(Activity p, String buttonId) {
        if (host == null || !BUTTON_ID.equals(buttonId)) return;
        long pos = host.playerPosition(p);
        if (folder.isEmpty()) {
            host.playerShowChip(p, "This file has no folder to save to");
            return;
        }
        final SkipStore s = store(p);
        final String f = folder;
        MarkDialog.show(p, host, s, f, Math.max(0, pos), () -> {
            if (f.equals(folder)) marks = s.get(f);
        });
    }

    // ---- player events ----
    @Override public void onStart(String uri, String title, long durationMs) {
        folder = SkipMarks.folderOf(uri);
        duration = durationMs;
        rule.reset();
        marks = store == null ? null : store.get(folder);
    }

    @Override public void onPlayerScreenStart(Activity p, String uri, String title) {
        player = new WeakReference<>(p);
        folder = SkipMarks.folderOf(uri);
        marks = store(p).get(folder);
    }

    @Override public void onPosition(long posMs) {
        Activity p = player.get();
        if (p == null || host == null || marks == null) return;
        long target = rule.onPosition(posMs, marks, duration,
                host.featureEnabled(p, F_INTRO), host.featureEnabled(p, F_CREDITS));
        if (target < 0) return;
        host.playerSeek(p, target);
        if (rule.lastKind() == SkipRule.KIND_INTRO) host.playerShowChip(p, "Intro skipped");
        else host.playerShowChip(p, "Credits skipped");
    }

    @Override public void onStop(long posMs, boolean completed) {
        player = new WeakReference<>(null);
        marks = null;
        rule.reset();
    }

    // ---- screen / settings ----
    @Override public View createScreen(Activity activity) {
        TextView t = new TextView(activity); // Task 3: SkipScreen
        t.setText("Skip Intro");
        return t;
    }

    @Override public View createSettings(Activity activity) {
        TextView t = new TextView(activity); // Task 3: SkipSettingsView
        t.setText("Skip Intro");
        return t;
    }

    @Override public void onScreenResume() {}
    @Override public void onScreenPause() {}
    @Override public boolean onBackPressed() { return false; }
    @Override public void onActivityResult(int requestCode, int resultCode, Intent data) {}

    @Override public String itemMenuLabel() { return null; }
    @Override public void onItemMenu(Activity activity, java.io.File root, boolean isDirectory,
                                     String displayName, Runnable onDone) {}

    @Override public String removalPrompt(Activity activity) {
        int n = store(activity).count();
        return "Skip times for " + n + (n == 1 ? " folder" : " folders") + " will be deleted.";
    }

    @Override public int[] onRemove(Activity activity, ModuleHost.Progress progress,
                                    String[] errorOut) {
        store(activity).wipe();
        return new int[]{1, 0};
    }

    @Override public void lock() {}
}
