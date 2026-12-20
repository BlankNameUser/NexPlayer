package neel.nex.player.modules.mediainfo;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.widget.FrameLayout;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModuleItemActions;
import neel.nex.player.modules.host.NexModulePlayerControls;

/** Media Info: a file's quality and codecs at a glance, MX-style, from
 *  ⋮ Media info (local and SMB, read by the host) and from a player
 *  button (what the player already has). Shows a hardware-decoding
 *  line and can copy everything as text. Nothing is stored. */
public final class MediaInfoModule implements NexModuleItemActions, NexModulePlayerControls,
        ModuleHost.PlayerEvents, ModuleHost.PlayerScreenEvents {

    static final String F_MENU = "menu", F_PLAYER = "player";
    static final String ACTION = "info", BUTTON = "info";
    static final String NOT_MEDIA = "Not a video or audio file";
    static final String NOTHING = "Nothing playing";
    static final String CANT_READ = "Can't read this file";

    /** What the module needs from the sheet; tests put a fake in
     *  {@link #sheets}. */
    interface Sheets {
        Object open(Activity a, String name);
        void show(Object sheet, String name, String summary, String hwLine,
                  List<MediaFacts.Section> sections);
        void error(Object sheet, String text, Runnable retry);
        boolean isOpen(Object sheet);
    }

    /** Test seams: when set, used instead of the real sheet / decoders. */
    static Sheets sheets;
    static List<HwCheck.Decoder> decoders;

    private ModuleHost host;
    private Sheets own;
    private List<HwCheck.Decoder> phone;
    private String playingName = "";
    private WeakReference<FrameLayout> screen = new WeakReference<>(null);

    @Override public void onLoad(ModuleHost h) {
        host = h;
        h.registerPlayerEvents(this);
        h.registerFeatureEvents((id, on) -> refreshScreen());
    }

    private Sheets ui() {
        if (sheets != null) return sheets;
        if (own == null) own = new InfoSheet(host);
        return own;
    }

    /** Read once per load: the phone's decoders do not change. */
    private List<HwCheck.Decoder> decoderList() {
        if (decoders != null) return decoders;
        if (phone == null) phone = PhoneDecoders.list();
        return phone;
    }

    private void present(Object sheet, String name, ModuleHost.MediaDetails d) {
        ModuleHost.Track v = MediaFacts.firstVideo(d);
        String hw = v == null ? null : HwCheck.line(
                HwCheck.verdict(decoderList(), v.codec, v.width, v.height, v.profile));
        ui().show(sheet, name, MediaFacts.summary(d, name), hw, MediaFacts.sections(d, name, true));
    }

    private void read(final Activity a, final String uri, final String name, final Object sheet) {
        host.readMediaDetails(a, uri, (d, err) -> {
            if (!ui().isOpen(sheet)) return;
            if (d == null) {
                ui().error(sheet, err == null || err.isEmpty() ? CANT_READ : err,
                        () -> read(a, uri, name, sheet));
            } else {
                present(sheet, name, d);
            }
        });
    }

    // ---- ⋮ Media info ----
    @Override public List<ItemAction> itemActions() {
        return Collections.singletonList(
                new ItemAction(ACTION, "Media info", "info.png", F_MENU, true, false));
    }

    @Override public void onItemAction(Activity a, String actionId, String uri,
                                       boolean isDirectory, String displayName, Runnable onDone) {
        if (host == null || !ACTION.equals(actionId) || isDirectory) return;
        String name = displayName == null ? "" : displayName;
        Object sheet = ui().open(a, name);
        if (!MediaFacts.isMedia(name)) {
            ui().error(sheet, NOT_MEDIA, null);
            return;
        }
        read(a, uri, name, sheet);
    }

    // ---- player button ----
    @Override public String playerDragFeature(int side) { return null; }

    @Override public void onPlayerDrag(Activity p, int side, int phase, float fraction) {}

    @Override public List<ToolButton> playerToolButtons() {
        return Collections.singletonList(new ToolButton(BUTTON, "Media info", "info.png", F_PLAYER));
    }

    @Override public void onToolButton(Activity p, String buttonId) {
        if (host == null || !BUTTON.equals(buttonId)) return;
        ModuleHost.MediaDetails d = host.playerMediaDetails(p);
        Object sheet = ui().open(p, playingName);
        if (d == null) ui().error(sheet, NOTHING, null);
        else present(sheet, playingName, d);
    }

    // ---- player events: only the playing file's name ----
    @Override public void onStart(String uri, String title, long durationMs) {}

    @Override public void onPlayerScreenStart(Activity p, String uri, String title) {
        playingName = title == null ? "" : title;
    }

    @Override public void onPosition(long posMs) {}

    @Override public void onStop(long posMs, boolean completed) {}

    // ---- module screen ----
    @Override public View createScreen(Activity a) {
        FrameLayout v = MiScreen.create(a, host);
        screen = new WeakReference<>(v);
        return v;
    }

    /** Rebuild the screen so its On/Off badges match the switches. */
    private void refreshScreen() {
        FrameLayout v = screen.get();
        if (v == null || !(v.getContext() instanceof Activity)) return;
        v.post(() -> MiScreen.fill((Activity) v.getContext(), host, v));
    }

    @Override public void onScreenResume() { refreshScreen(); }
    @Override public void onScreenPause() {}
    @Override public boolean onBackPressed() { return false; }
    @Override public void onActivityResult(int requestCode, int resultCode, Intent data) {}
    @Override public String itemMenuLabel() { return null; }
    @Override public void onItemMenu(Activity a, File root, boolean isDirectory,
                                     String displayName, Runnable onDone) {}
    @Override public String removalPrompt(Activity a) { return null; }
    @Override public int[] onRemove(Activity a, ModuleHost.Progress p, String[] errorOut) {
        return new int[]{0, 0};
    }
    @Override public void lock() {}
}
