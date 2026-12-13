package neel.nex.player;

import android.Manifest;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.os.Build;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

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
abstract class AudioSleepChunk extends AudioRenderChunk {
    protected void setPlayIcon(boolean playing) {
        if (btnPlayPause != null) {
            btnPlayPause.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
            btnPlayPause.setContentDescription(getString(
                    playing ? R.string.audio_pause : R.string.audio_play));
        }
    }

    // ------------------------------------------------------------ sleep timer (4.5.0)

    /** Pill state from the service's live remainder: "Sleep" in
     *  neutral glass when off; remaining time in the theme accent
     *  (deep coral in Dimm, blue in White/Dark) when on. Called by
     *  the existing 500 ms updater and on timer changes — no extra
     *  loop — and a no-op while the shown text is unchanged. */
    protected void updateSleepPill() {
        if (btnSleep == null) return;
        long remaining = service == null ? 0L : service.getSleepRemainingMs();
        boolean active = remaining > 0L;
        String text = active ? fmtSleepRemaining(remaining)
                : getString(R.string.audio_sleep);
        if (text.equals(sleepShownText)) return;
        sleepShownText = text;
        btnSleep.setText(text);
        int color = active ? accentColor : 0xFFE8EAED;
        btnSleep.setTextColor(color);
        btnSleep.setCompoundDrawableTintList(ColorStateList.valueOf(
                active ? accentColor : 0xFFFFFFFF));
        btnSleep.setContentDescription(active
                ? getString(R.string.audio_sleep_desc_on,
                        (int) Math.max(1L, (remaining + 59_999L) / 60_000L))
                : getString(R.string.audio_sleep_desc_off));
    }

    /** Remaining as m:ss under an hour, h:mm at/above it (120 min
     *  reads 2:00), rounded up so a fresh 5-minute timer shows
     *  5:00, not 4:59. Compact enough to never crowd the seek
     *  times either side of the pill. */
    protected static String fmtSleepRemaining(long remainingMs) {
        long totalSec = (remainingMs + 999L) / 1000L;
        if (totalSec >= 3600L) {
            return String.format(java.util.Locale.US, "%d:%02d",
                    totalSec / 3600L, (totalSec % 3600L) / 60L);
        }
        return String.format(java.util.Locale.US, "%d:%02d",
                totalSec / 60L, totalSec % 60L);
    }

    /** One plain dialog: type whole minutes, OK. Prefilled with
     *  the minutes left (selected, so typing replaces them) when a
     *  timer is already running; Turn off appears only then.
     *  Invalid input stays in the dialog with an inline error —
     *  the running timer, if any, is left exactly as it was. */
    protected void showSleepTimerDialog() {
        if (isFinishing() || sleepDialog != null) return;
        final long remaining = service == null ? 0L
                : service.getSleepRemainingMs();
        final boolean active = remaining > 0L;
        float density = getResources().getDisplayMetrics().density;

        final EditText input = new EditText(this);
        DialogInputs.style(input);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setHint(R.string.audio_sleep_hint);
        input.setSelectAllOnFocus(true);
        if (active) {
            input.setText(String.valueOf(
                    Math.max(1L, (remaining + 59_999L) / 60_000L)));
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * density);
        box.setPadding(pad, Math.round(8 * density), pad, 0);
        box.addView(input);

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(R.string.audio_sleep_timer)
                .setMessage(active
                        ? getString(R.string.audio_sleep_message_active,
                                (int) Math.max(1L,
                                        (remaining + 59_999L) / 60_000L))
                        : getString(R.string.audio_sleep_message))
                .setView(box)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null);
        if (active) {
            builder.setNeutralButton(R.string.audio_sleep_turn_off,
                    new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            if (service != null) service.cancelSleepTimer();
                            updateSleepPill();
                        }
                    });
        }
        final AlertDialog dialog = builder.create();
        sleepDialog = dialog;
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                if (sleepDialog == dialog) sleepDialog = null;
            }
        });
        dialog.show();
        // OK validates first and only dismisses on a good value —
        // the default button behaviour would close on any input.
        dialog.getButton(DialogInterface.BUTTON_POSITIVE)
                .setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        applySleepInput(dialog, input);
                    }
                });
        input.setOnEditorActionListener(
                new TextView.OnEditorActionListener() {
                    @Override public boolean onEditorAction(
                            TextView v, int actionId,
                            android.view.KeyEvent event) {
                        if (actionId == EditorInfo.IME_ACTION_DONE) {
                            applySleepInput(dialog, input);
                            return true;
                        }
                        return false;
                    }
                });
        input.requestFocus();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
    }

    protected void applySleepInput(AlertDialog dialog, EditText input) {
        String raw = input.getText() == null ? ""
                : input.getText().toString().trim();
        long minutes = -1L;
        try {
            // Length-capped parse: a pasted wall of digits is
            // invalid input, never an overflow crash.
            if (!raw.isEmpty() && raw.length() <= 9) {
                minutes = Long.parseLong(raw);
            }
        } catch (NumberFormatException ignored) {
            minutes = -1L;
        }
        if (minutes < 1L || minutes > AudioPlaybackService.SLEEP_MAX_MINUTES) {
            input.setError(getString(R.string.audio_sleep_invalid));
            input.requestFocus();
            input.selectAll();
            return;
        }
        if (service == null
                || !service.setSleepTimerMinutes((int) minutes)) {
            input.setError(getString(R.string.audio_sleep_not_active));
            return;
        }
        dialog.dismiss();
        updateSleepPill();
    }

    protected void showErrorDialog(String message) {
        if (isFinishing() || finishingFromError) return;
        finishingFromError = true;
        new AlertDialog.Builder(this)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        if (service != null) service.stopPlayback();
                        finish();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override public void onCancel(DialogInterface d) {
                        if (service != null) service.stopPlayback();
                        finish();
                    }
                })
                .show();
    }

    /** Android 13+: the notification permission. Asked once, in plain
     *  words, when the audio player first starts — playback never
     *  waits on it, and the foreground-service notification still
     *  shows without it. */
    protected void askNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
    }

    protected static String fmt(long ms) {
        long s = ms / 1000;
        if (s >= 3600) return String.format(java.util.Locale.US,
                "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
        return String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60);
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // Portrait is forced (manifest + onCreate), so this should never
        // fire for a rotation — nothing to do if it does.
    }

    // ------------------------------------------------------------ queue list
}
