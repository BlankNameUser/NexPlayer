package neel.nex.player.modules.mediainfo;

import android.app.Activity;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModuleMediaInfo;

/** Media Info: a file's quality and codecs at a glance, MX-style, in the
 *  app's own places (5.2 NexModuleMediaInfo): a part under the rows of
 *  the file Details screen (local and SMB, read by the host) and the
 *  player's ⋯ → Video information (what the player already has). Shows
 *  a hardware-decoding line and can copy everything. Nothing stored. */
public final class MediaInfoModule implements NexModuleMediaInfo,
        ModuleHost.PlayerEvents, ModuleHost.PlayerScreenEvents {

    static final String F_DETAILS = "details", F_VIDEO = "video-info";
    static final String NOTHING = "Nothing playing";
    static final String CANT_READ = "Can't read this file";

    /** The player sheet; tests put a fake in {@link #sheets}. */
    interface Sheets {
        Object open(Activity a, String name);
        void show(Object sheet, String name, String summary, String hwLine,
                  List<MediaFacts.Section> sections);
        void error(Object sheet, String text, Runnable retry);
        boolean isOpen(Object sheet);
        void dismissAll();
    }

    /** The Details part; tests put a fake in {@link #parts}. */
    interface Parts {
        Object create(Activity a, String name);
        View view(Object part);
        void show(Object part, String name, String summary, String hwLine,
                  List<MediaFacts.Section> sections);
        void error(Object part, String text, Runnable retry);
        /** False once Details is gone (late results are dropped). */
        boolean isAlive(Object part);
    }

    /** Test seams: when set, used instead of the real UI / decoders. */
    static Sheets sheets;
    static Parts parts;
    static List<HwCheck.Decoder> decoders;

    private ModuleHost host;
    private Sheets ownSheets;
    private Parts ownParts;
    private volatile List<HwCheck.Decoder> phone;
    private Thread warming;
    private String playingName = "";
    private WeakReference<FrameLayout> screen = new WeakReference<>(null);

    @Override public void onLoad(ModuleHost h) {
        host = h;
        h.registerPlayerEvents(this);
        h.registerFeatureEvents((id, on) -> refreshScreen());
    }

    private Sheets sheets() {
        if (sheets != null) return sheets;
        if (ownSheets == null) ownSheets = new InfoSheet(host);
        return ownSheets;
    }

    private Parts parts() {
        if (parts != null) return parts;
        if (ownParts == null) ownParts = new DetailsPart(host);
        return ownParts;
    }

    // ---- the phone's decoders: read once, off the main thread ----
    private synchronized void warmDecoders() {
        if (decoders != null || phone != null || warming != null) return;
        warming = new Thread(() -> phone = PhoneDecoders.list(), "mediainfo-decoders");
        warming.setDaemon(true);
        warming.start();
    }

    /** Runs {@code then} on the main thread once the decoder list is
     *  read, waiting up to 1 s for it (off the main thread). */
    private void withDecoders(final Runnable then) {
        if (decoders != null || phone != null) {
            then.run();
            return;
        }
        warmDecoders();
        final Thread t;
        synchronized (this) {
            t = warming;
        }
        final Handler main = new Handler(Looper.getMainLooper());
        Thread wait = new Thread(() -> {
            try {
                if (t != null) t.join(1000);
            } catch (InterruptedException ignored) {
                // show with what we have
            }
            main.post(then);
        }, "mediainfo-wait");
        wait.setDaemon(true);
        wait.start();
    }

    private List<HwCheck.Decoder> decoderList() {
        if (decoders != null) return decoders;
        List<HwCheck.Decoder> l = phone;
        return l == null ? Collections.<HwCheck.Decoder>emptyList() : l;
    }

    private String hwLine(ModuleHost.MediaDetails d) {
        ModuleHost.Track v = MediaFacts.firstVideo(d);
        return v == null ? null : HwCheck.line(
                HwCheck.verdict(decoderList(), v.codec, v.width, v.height, v.profile));
    }

    // ---- Details ----
    @Override public String detailsFeature() { return F_DETAILS; }

    @Override public View createDetailsView(Activity a, String uri, String displayName) {
        if (host == null || !MediaFacts.isMedia(displayName)) return null;
        warmDecoders();
        Object part = parts().create(a, displayName);
        read(a, uri, displayName, part);
        return parts().view(part);
    }

    private void read(final Activity a, final String uri, final String name, final Object part) {
        host.readMediaDetails(a, uri, (d, err) -> {
            if (!parts().isAlive(part)) return;
            if (d == null) {
                parts().error(part, err == null || err.isEmpty() ? CANT_READ : err,
                        () -> read(a, uri, name, part));
                return;
            }
            withDecoders(() -> {
                if (!parts().isAlive(part)) return;
                parts().show(part, name, MediaFacts.summary(d, name), hwLine(d),
                        MediaFacts.sections(d, name, false));
            });
        });
    }

    // ---- player ⋯ → Video information ----
    @Override public String videoInfoFeature() { return F_VIDEO; }

    @Override public boolean onVideoInfo(Activity p) {
        if (host == null) return false;
        final ModuleHost.MediaDetails d = host.playerMediaDetails(p);
        final String name = playingName;
        final Object sheet = sheets().open(p, name);
        if (d == null) {
            sheets().error(sheet, NOTHING, null);
            return true;
        }
        withDecoders(() -> {
            if (sheets().isOpen(sheet)) {
                sheets().show(sheet, name, MediaFacts.summary(d, name), hwLine(d),
                        MediaFacts.sections(d, name, true));
            }
        });
        return true;
    }

    // ---- player events: the playing file's name; close on stop ----
    @Override public void onStart(String uri, String title, long durationMs) {}

    @Override public void onPlayerScreenStart(Activity p, String uri, String title) {
        playingName = title == null ? "" : title;
    }

    @Override public void onPosition(long posMs) {}

    @Override public void onStop(long posMs, boolean completed) {
        sheets().dismissAll();
    }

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
