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
        Log.w(TAG, what);
    }

    static void survived(String what, Throwable t) {
        Log.w(TAG, what + ": " + t, t);
    }
}
