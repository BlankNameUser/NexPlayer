package neel.nex.player;

import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

/** Launcher router: first run -> Welcome, otherwise -> Home. */
public class MainActivity extends AppCompatActivity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UpdateChecker.maybeDailyCheck(this);
        ModuleAppEvents.appStarted(this);
        Prefs prefs = new Prefs(this);
        Intent next = new Intent(this, prefs.isFirstRunDone() ? HomeActivity.class : WelcomeActivity.class);
        startActivity(next);
        finish();
    }
}
