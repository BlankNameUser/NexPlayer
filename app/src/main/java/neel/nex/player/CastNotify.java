package neel.nex.player;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Build;

import androidx.core.content.ContextCompat;

/** What is casting, for the media notification (5.4.17).
 *  Title / uri / history key / artwork are set by the cast
 *  screen when a load starts; CastPlaybackService reads
 *  them (plus the live engine state) to build the VLC-style
 *  MediaSession notification, and saves the resume position
 *  from the engine tick even after the player screen is
 *  closed. All host-side, dormant without the enabler:
 *  start() is a no-op unless Cast is enabled. */
final class CastNotify {
    private CastNotify() {}

    static volatile String title = "";
    static volatile String uri = "";
    static volatile String historyKey = "";
    static volatile Bitmap artwork;

    static void set(String title, String uri,
                    String historyKey) {
        CastNotify.title = title == null ? "" : title;
        CastNotify.uri = uri == null ? "" : uri;
        CastNotify.historyKey =
                historyKey == null ? "" : historyKey;
        artwork = null;
    }

    static void setArtwork(Context context, Bitmap bmp) {
        if (bmp == null) return;
        artwork = bmp;
        // Refresh the running notification's large icon.
        start(context);
    }

    /** Start (or refresh) the foreground media service.
     *  Called from foreground UI paths (cast screen load,
     *  artwork arrival) so the mediaPlayback foreground
     *  start is always legal. */
    static void start(Context context) {
        if (context == null
                || !CastHostState.isEnabled(context)) return;
        Intent i = new Intent(context,
                CastPlaybackService.class);
        i.setAction(CastPlaybackService.ACTION_REFRESH);
        i.putExtra("title", title);
        i.putExtra("uri", uri);
        i.putExtra("historyKey", historyKey);
        try {
            ContextCompat.startForegroundService(context, i);
        } catch (Exception ignored) {
            // Background-start refusal (rare): casting itself
            // is unaffected; the notification just won't show.
        }
    }

    static void stop(Context context) {
        if (context == null) return;
        try {
            context.stopService(new Intent(context,
                    CastPlaybackService.class));
        } catch (Exception ignored) {}
    }

    static void clear() {
        title = "";
        uri = "";
        historyKey = "";
        artwork = null;
    }
}
