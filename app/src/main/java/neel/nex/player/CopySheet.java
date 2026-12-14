package neel.nex.player;

import android.app.Activity;
import android.app.Dialog;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

/**
 * 4.1 Phase 4: the copy / move progress sheet and the name-conflict
 * dialog (docs/DESIGN_SPEC.md §4.14). They replace the old
 * ProgressDialog and the three-button AlertDialogs in FileCopier.
 *
 * The sheet: "Copying 3 items", "Now: name · 2 of 3", the percent, a
 * 6dp bar, "2.8 GB of 6.0 GB · 64 MB/s" and "About 50 s left", then
 * Cancel and Hide. Hide (or Back) only closes the sheet: the copy keeps
 * running, and TransferService's notification still shows it.
 * Every method is called on the UI thread and does nothing once the
 * sheet is closed, so FileCopier can keep updating it.
 */
final class CopySheet {
    private final Activity a;
    private final Dialog d;
    private final TextView title, now, pct, bytes, eta;
    private final ProgressBar bar;
    private final Button cancel;
    private boolean hidden, dismissed;
    /** First progress sample, for the average speed. */
    private long firstAt = -1, firstBytes;
    /** When the clock was paused for a conflict dialog (0 = running).
     *  Dialog wait is not transfer time: counting it made the speed
     *  (and ETA) sag after every conflict answer. */
    private long pausedAt = 0;

    void pauseClock() {
        if (pausedAt == 0) pausedAt = SystemClock.elapsedRealtime();
    }

    void resumeClock() {
        if (pausedAt == 0) return;
        long waited = SystemClock.elapsedRealtime() - pausedAt;
        pausedAt = 0;
        if (firstAt >= 0) firstAt += waited;
    }

    CopySheet(Activity a, String titleText, boolean move, final Runnable onCancel) {
        this.a = a;
        d = new Dialog(a, R.style.NexSheet);
        View root = LayoutInflater.from(d.getContext()).inflate(R.layout.sheet_copy_progress, null);
        d.setContentView(root);
        Window w = d.getWindow();
        if (w != null) {
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
        }
        title = root.findViewById(R.id.copyTitle);
        now = root.findViewById(R.id.copyNow);
        pct = root.findViewById(R.id.copyPct);
        bytes = root.findViewById(R.id.copyBytes);
        eta = root.findViewById(R.id.copyEta);
        bar = root.findViewById(R.id.copyBar);
        cancel = root.findViewById(R.id.copyCancel);
        if (move) ((ImageView) root.findViewById(R.id.copyIcon)).setImageResource(R.drawable.ic_move);
        title.setText(titleText);
        now.setText(R.string.copy_sheet_preparing);
        setIndeterminate(true);
        // Back and a tap outside hide the sheet; they never cancel.
        d.setCanceledOnTouchOutside(false);
        d.setOnCancelListener(x -> hide());
        cancel.setOnClickListener(v -> {
            onCancel.run();
            cancel.setEnabled(false);
            cancel.setText(R.string.copy_sheet_cancelling);
        });
        root.findViewById(R.id.copyHide).setOnClickListener(v -> hide());
    }

    /** "Copying 3 items" / "Moving 1 item". */
    static String titleFor(Activity a, int items, boolean move) {
        String n = a.getResources().getQuantityString(R.plurals.n_items, items, items);
        return a.getString(move ? R.string.copy_sheet_moving : R.string.copy_sheet_copying, n);
    }

    void show() {
        if (a.isFinishing() || a.isDestroyed()) return;
        try { d.show(); } catch (Exception ignored) {}
    }

    /** The copy is over: close for good. */
    void dismiss() {
        dismissed = true;
        try { if (d.isShowing()) d.dismiss(); } catch (Exception ignored) {}
    }

    private void hide() {
        if (dismissed || hidden) return;
        hidden = true;
        try { if (d.isShowing()) d.dismiss(); } catch (Exception ignored) {}
        if (!a.isFinishing() && !a.isDestroyed()) {
            Toast.makeText(a, R.string.copy_hidden_toast, Toast.LENGTH_SHORT).show();
        }
    }

    /** The second line, e.g. "Now: S01E02.mkv · 2 of 3". */
    void setNow(String text) {
        if (text != null) now.setText(text);
    }

    void setIndeterminate(boolean on) {
        bar.setIndeterminate(on);
        if (on) {
            pct.setText("");
            bytes.setText("");
            eta.setText("");
        }
    }

    /** Bytes done of the whole copy: percent, bar, speed, time left. */
    void setBytes(long done, long total) {
        if (total <= 0) return;
        if (bar.isIndeterminate()) bar.setIndeterminate(false);
        done = Math.max(0, Math.min(done, total));
        bar.setProgress((int) (done * 1000 / total));
        pct.setText((done * 100 / total) + "%");
        long t = SystemClock.elapsedRealtime();
        if (firstAt < 0) { firstAt = t; firstBytes = done; }
        long ms = t - firstAt;
        long speed = ms >= 1000 ? (done - firstBytes) * 1000 / ms : 0;
        if (speed > 0) {
            bytes.setText(a.getString(R.string.copy_sheet_bytes, MediaItem.formatSize(done),
                    MediaItem.formatSize(total), MediaItem.formatSize(speed)));
            long left = (total - done) / speed;
            eta.setText(left < 90
                    ? a.getString(R.string.copy_sheet_eta_s, Math.max(1, (int) left))
                    : a.getString(R.string.copy_sheet_eta_min, (int) Math.round(left / 60.0)));
        } else {
            bytes.setText(MediaItem.formatSize(done) + " / " + MediaItem.formatSize(total));
            eta.setText("");
        }
    }

    // ------------------------------------------------------- conflict

    /** Own interface, written when minSdk was 23 (IntConsumer needs 24). */
    private interface Choice { void accept(int choice); }

    /** Conflict answers: 0 overwrite, 1 keep both, 2 skip (one file of
     *  a batch) or cancel (a single-file copy). */
    interface ConflictCallback {
        void onAnswer(int choice, boolean applyAll);
    }

    /**
     * "A file with this name already exists": Keep both (name (1).ext),
     * Overwrite, Skip this file. In a batch with more files to go,
     * "Apply to all (n more)" is offered. The answer comes back once,
     * on the UI thread; closing the dialog counts as Skip / Cancel.
     */
    static void askConflict(Activity a, String name, String destFolderUri, String keepBothName,
                            int more, boolean batch, final ConflictCallback cb) {
        View v = LayoutInflater.from(a).inflate(R.layout.dialog_copy_conflict, null);
        ((TextView) v.findViewById(R.id.conflictTitle)).setText(R.string.copy_conflict_title);
        // Real decoded destination path (breadcrumb decodes SMB
        // segments, credentials stripped), bidi-sanitized so a
        // crafted name cannot visually reorder the path.
        String where = BrowserActivity.breadcrumbFor(destFolderUri);
        if (where.isEmpty()) {
            where = SmbClient.decodeSmbPath(
                    SmbClient.stripCredentials(destFolderUri));
        }
        ((TextView) v.findViewById(R.id.conflictBody)).setText(
                a.getString(R.string.copy_conflict_msg,
                        SecUtil.sanitizeDisplay(name),
                        SecUtil.sanitizeDisplay(where)));
        final CheckBox all = v.findViewById(R.id.conflictApplyAll);
        if (batch && more > 0) {
            all.setText(a.getString(R.string.copy_apply_to_all_more, more));
            all.setVisibility(View.VISIBLE);
        }
        ((Button) v.findViewById(R.id.conflictKeepBoth)).setText(
                a.getString(R.string.copy_keep_both,
                        SecUtil.sanitizeDisplay(keepBothName)));
        ((Button) v.findViewById(R.id.conflictSkip)).setText(
                batch ? a.getString(R.string.copy_skip_file) : a.getString(android.R.string.cancel));
        final AlertDialog dlg = new AlertDialog.Builder(a).setView(v).create();
        final boolean[] answered = {false};
        final Choice answer = choice -> {
            if (answered[0]) return;
            answered[0] = true;
            cb.onAnswer(choice, all.getVisibility() == View.VISIBLE && all.isChecked());
        };
        v.findViewById(R.id.conflictOverwrite).setOnClickListener(x -> { answer.accept(0); dlg.dismiss(); });
        v.findViewById(R.id.conflictKeepBoth).setOnClickListener(x -> { answer.accept(1); dlg.dismiss(); });
        v.findViewById(R.id.conflictSkip).setOnClickListener(x -> { answer.accept(2); dlg.dismiss(); });
        dlg.setOnDismissListener(x -> answer.accept(2));
        try {
            dlg.show();
        } catch (Exception e) {
            answer.accept(2);
        }
    }
}
