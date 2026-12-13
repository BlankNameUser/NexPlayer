package neel.nex.player;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/**
 * v2.3-phone: the audio screen is now a REMOTE CONTROL for
 * AudioPlaybackService — it owns no engine any more.
 *
 * The bug this fixes (v2.2): the activity owned the libVLC
 * MediaPlayer and paused it in onPause, so music stopped the moment
 * the screen turned off OR the app was minimised. Original VLC keeps
 * audio playing (PlaybackService: foreground service + wake lock +
 * notification + MediaSession). Same here: the SERVICE plays, this
 * screen only shows it and drives it.
 *
 * What changed from v2.2:
 *   - onPause NO LONGER pauses anything. Screen off, app minimised,
 *     Back pressed — the music keeps playing in the service.
 *     Back closes only this screen (like VLC); the notification is
 *     how playback is stopped when the app is not open.
 *   - On bind (and on rebind after the app was minimised) the screen
 *     re-syncs to the service's LIVE track, position and play state —
 *     it never restarts the track and never resumes from a stale
 *     paused position.
 *   - Launched with a queue (tap a file in the browser) it hands the
 *     queue to the service; launched from the notification it just
 *     binds and shows whatever is playing. singleTop + onNewIntent
 *     so a second tap never stacks a second screen or a second
 *     player.
 *   - The notification permission (Android 13+) is asked once, in
 *     plain words, when the audio player first starts — playback
 *     itself never waits on it (foreground-service notifications
 *     still show without it).
 *
 * Everything else is v2.2 as it was: big cover + title/artist/album
 * (from the service's parse), seek bar, prev/play/next, the folder
 * queue below, portrait-locked, no video surface anywhere.
 * PlayerActivity (video) is untouched — video still pauses on
 * background, exactly as before.
 */
/** Chunk of AudioPlayerActivity — split for size only; behavior identical to the
 *  original single file. See AudioPlayerActivity for the assembled class. */
abstract class AudioBackdropChunk extends AudioUiStateChunk {
    protected void setupEdgeToEdge() {
        Window window = getWindow();
        // The manifest theme (Theme.NexPlayer.Player) is fullscreen;
        // audio is not — clear it so the status bar area is ours to
        // lay out into instead of a black strip over the header.
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(lp);
        }
        WindowInsetsControllerCompat bars =
                WindowCompat.getInsetsController(window, window.getDecorView());
        bars.setAppearanceLightStatusBars(false);
        bars.setAppearanceLightNavigationBars(false);

        final View content = findViewById(R.id.audioContent);
        if (content == null) return;
        final int baseLeft = content.getPaddingLeft();
        final int baseTop = content.getPaddingTop();
        final int baseRight = content.getPaddingRight();
        final int baseBottom = content.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(content,
                new androidx.core.view.OnApplyWindowInsetsListener() {
                    @Override public WindowInsetsCompat onApplyWindowInsets(
                            View v, WindowInsetsCompat insets) {
                        Insets sys = insets.getInsets(
                                WindowInsetsCompat.Type.systemBars());
                        Insets cut = insets.getInsets(
                                WindowInsetsCompat.Type.displayCutout());
                        content.setPadding(baseLeft + cut.left,
                                baseTop + Math.max(sys.top, cut.top),
                                baseRight + cut.right,
                                baseBottom + sys.bottom);
                        return WindowInsetsCompat.CONSUMED;
                    }
                });
        ViewCompat.requestApplyInsets(content);
    }

    /** Rounded cover corners (the background shape alone does not
     *  clip the artwork bitmap). */
    protected void roundCoverCorners() {
        if (cover == null) return;
        final float radius = 20f * getResources().getDisplayMetrics().density;
        cover.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        cover.setClipToOutline(true);
    }

    /**
     * Frosted backdrop: artwork zoomed full-screen and blurred.
     * API 31+ uses a RenderEffect blur on the backdrop view (GPU,
     * re-rendered only when the artwork changes). Below that, a
     * tiny downscaled copy of the art is stretched back up with
     * filtering — the classic cheap blur — cached per artwork. The
     * scrim in the layout darkens either result for text contrast.
     */
    protected void applyBackdrop(Bitmap art) {
        if (backdrop == null || art == backdropArt) return;
        backdropArt = art;
        if (art == null) {
            backdrop.setImageDrawable(null);
            backdrop.setScaleX(1f);
            backdrop.setScaleY(1f);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                backdrop.setRenderEffect(null);
            }
            recycleBackdropBlur();
            return;
        }
        // Zoomed a little past the edges so the blur never shows a
        // hard artwork border.
        backdrop.setScaleX(1.18f);
        backdrop.setScaleY(1.18f);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            backdrop.setImageBitmap(art);
            float radius = 48f * getResources().getDisplayMetrics().density;
            backdrop.setRenderEffect(RenderEffect.createBlurEffect(
                    radius, radius, Shader.TileMode.CLAMP));
            recycleBackdropBlur();
        } else {
            Bitmap blurred = downscaleBlur(art);
            recycleBackdropBlur();
            backdropBlurred = blurred;
            BitmapDrawable drawable = new BitmapDrawable(getResources(), blurred);
            drawable.setFilterBitmap(true);
            backdrop.setImageDrawable(drawable);
        }
    }

    protected void recycleBackdropBlur() {
        if (backdropBlurred != null && backdropBlurred != backdropArt) {
            backdropBlurred.recycle();
        }
        backdropBlurred = null;
    }

    /** Two-pass downscale blur for pre-API-31 devices. */
    protected static Bitmap downscaleBlur(Bitmap art) {
        int w = Math.max(1, art.getWidth());
        int h = Math.max(1, art.getHeight());
        int smallW = 36;
        int smallH = Math.max(1, Math.round(smallW * (h / (float) w)));
        Bitmap small = Bitmap.createScaledBitmap(art, smallW, smallH, true);
        Bitmap softer = Bitmap.createScaledBitmap(small, smallW * 2, smallH * 2, true);
        if (softer != small) small.recycle();
        return softer;
    }

    @Override protected void onStart() {
        super.onStart();
        // Restart the 500 ms UI updater (removed in onStop);
        // remove first so the onCreate post never doubles it.
        handler.removeCallbacks(updater);
        handler.post(updater);
        Intent i = new Intent(this, AudioPlaybackService.class);
        bindService(i, connection, Context.BIND_AUTO_CREATE);
    }

    @Override protected void onStop() {
        super.onStop();
        // Screen not visible: stop ticking the UI every 500 ms.
        // Playback itself is the service's and keeps going.
        handler.removeCallbacks(updater);
        // Unbind only — the service is started, so unbinding does
        // NOT stop playback. Screen off / minimised keeps playing.
        if (bound) {
            if (service != null) service.clearListener();
            try { unbindService(connection); } catch (Exception ignored) {}
            bound = false;
            service = null;
        }
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (sleepDialog != null) { sleepDialog.dismiss(); sleepDialog = null; }
        handler.removeCallbacks(updater);
        handler.removeCallbacks(awaitTimeout);
        fadeToken++;
        if (controlsPanel != null) controlsPanel.animate().cancel();
        if (cover != null) cover.animate().cancel();
        // Deliberately NO player release here — the service owns the
        // engine now. Destroying this screen never stops the music.
    }

    // ------------------------------------------------------------ sync
    /** Full re-sync from the service's LIVE state on bind. Goes
     *  through the same atomic path as a track switch: if the
     *  current track's parse is still in flight and a card is
     *  already up, it is held; on a fresh screen the interim card
     *  renders at once (there is no old track to hold). */
}
