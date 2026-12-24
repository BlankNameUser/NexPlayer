package neel.nex.player;

import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

/** Chunk of SettingsActivity — the Advanced dialog (audio output,
 *  network caching, SMB signing selector, custom libVLC options,
 *  verbose logs), split out so neither file grows past ~600
 *  lines. Behaviour identical to the original single file plus
 *  the signing selector. */
abstract class SettingsAdvancedChunk extends ThemedActivity {
    protected Prefs prefs;
    /** Advanced-dialog free-text fields while the dialog is open, so
     *  onPause can persist them even if the process dies with the
     *  dialog up (they also save as typed — see showAdvanced). */
    protected EditText advancedCaching;
    protected EditText advancedCustom;

    private static final String[] SIGN_VALUES =
            {SmbSigning.OFF, SmbSigning.ON, SmbSigning.SMART};
    private static final int[] SIGN_IDS =
            {R.id.signOff, R.id.signOn, R.id.signSmart};
    private static final int[] SIGN_NOTES = {R.string.settings_sign_off_note,
            R.string.settings_sign_on_note, R.string.settings_sign_smart_note};

    /** Render the signing selector exactly like the theme
     *  segmented control (SettingsActivity.showTheme): selected
     *  segment gets seg_on + ink + bold, the rest quiet; the
     *  subtitle under it explains the selected mode. Theme
     *  attrs only, so White/Dark/Dimm/System all follow. */
    private void showSigning(View v, String mode) {
        int ink = Themes.color(this, R.attr.nexText);
        int quiet = Themes.color(this, R.attr.nexText2);
        for (int i = 0; i < SIGN_IDS.length; i++) {
            TextView b = v.findViewById(SIGN_IDS[i]);
            boolean on = SIGN_VALUES[i].equals(mode);
            b.setBackgroundResource(on ? R.drawable.seg_on : 0);
            b.setTextColor(on ? ink : quiet);
            b.setTypeface(android.graphics.Typeface.create("sans-serif", on
                    ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL));
            b.setContentDescription(on
                    ? getString(R.string.settings_sign_selected, b.getText())
                    : getString(R.string.settings_sign_name, b.getText()));
            if (on) {
                ((TextView) v.findViewById(R.id.signNote)).setText(SIGN_NOTES[i]);
            }
        }
    }

    protected void showAdvanced() {
        View v = LayoutInflater.from(this).inflate(R.layout.dialog_advanced, null);
        RadioGroup audio = v.findViewById(R.id.audioGroup);
        audio.check("audiotrack".equals(prefs.audioOut()) ? R.id.audioTrack : R.id.audioOpensles);
        audio.setOnCheckedChangeListener((g, id) ->
                prefs.setAudioOut(id == R.id.audioTrack ? "audiotrack" : "opensles"));
        final EditText etCaching = v.findViewById(R.id.etCaching);
        etCaching.setText(String.valueOf(prefs.networkCachingMs()));
        final EditText etCustomVlc = v.findViewById(R.id.etCustomVlc);
        etCustomVlc.setText(prefs.customVlcOptions());
        advancedCaching = etCaching;
        advancedCustom = etCustomVlc;
        // Save as typed: these fields used to persist only when the
        // dialog was dismissed, so a process death (or the system
        // killing the app behind the dialog) lost the edit. Every
        // change now goes to Prefs immediately; onPause re-saves as
        // a belt-and-braces measure.
        etCaching.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { saveCaching(s); }
        });
        etCustomVlc.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                prefs.setCustomVlcOptions(s == null ? "" : s.toString());
            }
        });
        // SMB signing: three-way segmented selector mirroring the
        // theme control (seg_track/seg_on + ripple_r9), subtitle
        // explains the selected mode and updates on selection.
        // Persists immediately; applies to the next connection/copy.
        showSigning(v, prefs.smbSigningMode());
        for (int i = 0; i < SIGN_IDS.length; i++) {
            final String value = SIGN_VALUES[i];
            v.findViewById(SIGN_IDS[i]).setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    if (value.equals(prefs.smbSigningMode())) return;
                    prefs.setSmbSigningMode(value);
                    showSigning(v, value);
                }
            });
        }
        SettingsActivity.switchRow(v.findViewById(R.id.rowVerbose), R.string.settings_verbose, R.string.settings_verbose_note,
                prefs.verboseLogs(), new SettingsActivity.Toggle() {
            @Override public void set(boolean on) {
                prefs.setVerboseLogs(on);
                // 6.0.3: seed vlc.log the moment verbose goes on,
                // so the log exists before any playback (cast
                // playback logs to cast-vlc.log, bundled on save).
                if (on) DebugLog.ensureSeed(SettingsAdvancedChunk.this);
                // v3.4: the log can hold network logins — delete it the
                // moment verbose logging is switched off.
                if (!on) Prefs.deleteVlcLog(SettingsAdvancedChunk.this);
            }
        });
        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_advanced)
                .setView(v)
                .setPositiveButton(android.R.string.ok, null)
                .setOnDismissListener(d -> {
                    // Persist the free-text fields however the dialog closes.
                    saveCaching(etCaching.getText());
                    prefs.setCustomVlcOptions(etCustomVlc.getText().toString());
                    advancedCaching = null;
                    advancedCustom = null;
                })
                .show();
    }

    protected void saveCaching(CharSequence text) {
        try {
            String t = text == null ? "" : text.toString().trim();
            if (!t.isEmpty()) prefs.setNetworkCachingMs(Integer.parseInt(t));
        } catch (Exception ignored) {
            // Not a number (yet) — keep the last valid value.
        }
    }
}
