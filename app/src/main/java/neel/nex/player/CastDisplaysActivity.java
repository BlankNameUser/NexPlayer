package neel.nex.player;

import android.app.Activity;
import android.os.Bundle;

/** Translucent trampoline for the notification's Output
 *  action (5.4.17): opens the host Displays dialog (pick /
 *  switch TV, DISCONNECT) and finishes when it dismisses.
 *  Dormant without the enabler — openDisplays gates and
 *  this activity finishes at once if nothing opened. */
public class CastDisplaysActivity extends Activity {
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        boolean opened = CastHostState.openDisplays(this,
                null, this::finish);
        if (!opened) finish();
    }
}
