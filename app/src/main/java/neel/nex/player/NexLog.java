package neel.nex.player;

import android.util.Log;

/** v3.4: one place to record a failure the app deliberately
 *  survives. Before 3.4 these were empty catch blocks, so a broken
 *  track switch or a failed discovery left no trace in a bug report.
 *  Teardown/cleanup catches (release(), close()) stay silent — a
 *  failure there is expected and useless to report.
 *  Visible with: adb logcat -s NexPlayer */
final class NexLog {
    static final String TAG = "NexPlayer";

    private NexLog() {}

    static void note(String what) {
        Log.w(TAG, SecUtil.redact(what));
    }

    static void survived(String what, Throwable t) {
        // Redacted message only — a stack trace can carry a
        // credential-bearing URI in an exception message.
        Log.w(TAG, SecUtil.redact(what) + ": " + SecUtil.redactError(t));
    }
}
