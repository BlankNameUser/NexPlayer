package neel.nex.player;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.RadioGroup;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;

/**
 * Settings — v8 rebuild as a proper VLC-like Settings screen.
 * Kept (working as before): Theme (White default / Dark), Hardware
 * Acceleration (Full default), Audio Output (AudioTrack default since
 * v7, OpenSL ES still selectable).
 * Added in v8, each one actually wired to behaviour:
 *  - Preferred audio language (default English) — PlayerActivity
 *    auto-selects the matching audio track on the first Playing event.
 *  - Preferred subtitle language (default English) — same, for subtitles.
 *  - Network caching ms (default 1500, like VLC) — browsing uses it
 *    directly; playback uses max(5000, value).
 *  - Prefer SMB 1 (default OFF since v3.4 — SMB2/3 default; check
 *    it only if browsing the SMB server is difficult, i.e. the
 *    server is SMB1-only) — --smb-force-v1 for browsing AND
 *    playback; also lowers the JCIFS floor to SMB1.
 *  - Video screen orientation (Automatic / Portrait / Landscape) —
 *    drives PlayerActivity (applyOrientation + runtime fallback).
 *  - Playback history on/off — gates HistoryStore saving (resume/watched).
 *  - Subtitle size (Small/Medium/Large) + Bold — real libVLC options
 *    --freetype-rel-fontsize / --freetype-bold, verified to exist in
 *    the 3.6.5 AAR's libvlc.so. (If no such API existed the setting
 *    would have been omitted, not faked — it exists, so it is live.)
 *  - Advanced: custom libVLC options (free text, one per line, appended
 *    to the player LibVLC options) and verbose/debug logs (writes the
 *    libVLC log to cache/vlc.log when on).
 */
public class SettingsActivity extends AppCompatActivity {
    private Prefs prefs;
    private EditText etCaching;
    private EditText etCustomVlc;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        prefs = new Prefs(this);

        // v2.0: Permissions & setup wizard (storage, SMB User Mode, USB).
        findViewById(R.id.btnSetupWizard).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(SettingsActivity.this, SetupWizardActivity.class));
            }
        });

        RadioGroup theme = findViewById(R.id.themeGroup);
        if (prefs.isDark()) theme.check(R.id.themeDark); else theme.check(R.id.themeWhite);
        theme.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int checkedId) {
                boolean dark = checkedId == R.id.themeDark;
                prefs.setTheme(dark ? "dark" : "white");
                AppCompatDelegate.setDefaultNightMode(
                        dark ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
            }
        });

        RadioGroup hw = findViewById(R.id.hwGroup);
        switch (prefs.hwAccel()) {
            case "decoding": hw.check(R.id.hwDecoding); break;
            case "auto": hw.check(R.id.hwAuto); break;
            case "disabled": hw.check(R.id.hwDisabled); break;
            default: hw.check(R.id.hwFull); break;
        }
        hw.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int checkedId) {
                if (checkedId == R.id.hwDecoding) prefs.setHwAccel("decoding");
                else if (checkedId == R.id.hwAuto) prefs.setHwAccel("auto");
                else if (checkedId == R.id.hwDisabled) prefs.setHwAccel("disabled");
                else prefs.setHwAccel("full");
            }
        });

        RadioGroup audio = findViewById(R.id.audioGroup);
        if ("audiotrack".equals(prefs.audioOut())) audio.check(R.id.audioTrack);
        else audio.check(R.id.audioOpensles);
        audio.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int checkedId) {
                prefs.setAudioOut(checkedId == R.id.audioTrack ? "audiotrack" : "opensles");
            }
        });

        RadioGroup audioLang = findViewById(R.id.audioLangGroup);
        checkLang(audioLang, prefs.prefAudioLang(),
                R.id.audioLangEn, R.id.audioLangJa, R.id.audioLangDe,
                R.id.audioLangFr, R.id.audioLangEs, R.id.audioLangNone);
        audioLang.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int checkedId) {
                prefs.setPrefAudioLang(langFor(checkedId,
                        R.id.audioLangJa, R.id.audioLangDe, R.id.audioLangFr,
                        R.id.audioLangEs, R.id.audioLangNone));
            }
        });

        RadioGroup subLang = findViewById(R.id.subLangGroup);
        checkLang(subLang, prefs.prefSubLang(),
                R.id.subLangEn, R.id.subLangJa, R.id.subLangDe,
                R.id.subLangFr, R.id.subLangEs, R.id.subLangNone);
        subLang.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int checkedId) {
                prefs.setPrefSubLang(langFor(checkedId,
                        R.id.subLangJa, R.id.subLangDe, R.id.subLangFr,
                        R.id.subLangEs, R.id.subLangNone));
            }
        });

        etCaching = findViewById(R.id.etCaching);
        etCaching.setText(String.valueOf(prefs.networkCachingMs()));
        etCaching.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { saveCaching(); }
        });

        CheckBox cbSmb1 = findViewById(R.id.cbSmb1);
        cbSmb1.setChecked(prefs.preferSmb1());
        cbSmb1.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                prefs.setPreferSmb1(checked);
            }
        });

        RadioGroup orient = findViewById(R.id.orientGroup);
        switch (prefs.videoOrientation()) {
            case "automatic": orient.check(R.id.orientAuto); break;
            case "portrait": orient.check(R.id.orientPortrait); break;
            default: orient.check(R.id.orientLandscape); break;
        }
        orient.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int checkedId) {
                if (checkedId == R.id.orientAuto) prefs.setVideoOrientation("automatic");
                else if (checkedId == R.id.orientPortrait) prefs.setVideoOrientation("portrait");
                else prefs.setVideoOrientation("landscape");
            }
        });

        CheckBox cbHistory = findViewById(R.id.cbHistory);
        cbHistory.setChecked(prefs.historyEnabled());
        cbHistory.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                prefs.setHistoryEnabled(checked);
            }
        });

        // v3.4: All Videos — also list videos in folders that
        // contain a .nomedia file (Android leaves those out).
        CheckBox cbShowNomedia = findViewById(R.id.cbShowNomedia);
        cbShowNomedia.setChecked(prefs.showNomediaVideos());
        cbShowNomedia.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                prefs.setShowNomediaVideos(checked);
            }
        });

        RadioGroup subSize = findViewById(R.id.subSizeGroup);
        switch (prefs.subSize()) {
            case "small": subSize.check(R.id.subSmall); break;
            case "large": subSize.check(R.id.subLarge); break;
            default: subSize.check(R.id.subMedium); break;
        }
        subSize.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int checkedId) {
                if (checkedId == R.id.subSmall) prefs.setSubSize("small");
                else if (checkedId == R.id.subLarge) prefs.setSubSize("large");
                else prefs.setSubSize("medium");
            }
        });

        CheckBox cbSubBold = findViewById(R.id.cbSubBold);
        cbSubBold.setChecked(prefs.subBold());
        cbSubBold.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                prefs.setSubBold(checked);
            }
        });

        etCustomVlc = findViewById(R.id.etCustomVlc);
        etCustomVlc.setText(prefs.customVlcOptions());
        etCustomVlc.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                prefs.setCustomVlcOptions(s.toString());
            }
        });

        CheckBox cbVerbose = findViewById(R.id.cbVerbose);
        cbVerbose.setChecked(prefs.verboseLogs());
        cbVerbose.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                prefs.setVerboseLogs(checked);
                // v3.4: the log can hold network logins — delete it
                // the moment verbose logging is switched off.
                if (!checked) Prefs.deleteVlcLog(SettingsActivity.this);
            }
        });
    }

    @Override protected void onPause() {
        super.onPause();
        // Persist the free-text fields even if the user leaves mid-edit.
        saveCaching();
        if (etCustomVlc != null) prefs.setCustomVlcOptions(etCustomVlc.getText().toString());
    }

    private void saveCaching() {
        if (etCaching == null) return;
        try {
            String t = etCaching.getText().toString().trim();
            if (!t.isEmpty()) prefs.setNetworkCachingMs(Integer.parseInt(t));
        } catch (Exception ignored) {
            // Not a number yet (e.g. mid-edit) — keep the old value.
        }
    }

    /** Check the radio matching a stored language code ("en"/"ja"/"de"/"fr"/"es"/"none"). */
    private static void checkLang(RadioGroup g, String code, int en, int ja, int de, int fr, int es, int none) {
        if ("ja".equals(code)) g.check(ja);
        else if ("de".equals(code)) g.check(de);
        else if ("fr".equals(code)) g.check(fr);
        else if ("es".equals(code)) g.check(es);
        else if ("none".equals(code)) g.check(none);
        else g.check(en);
    }

    /** Language code for a checked radio id (ids passed in ja/de/fr/es/none order). */
    private static String langFor(int checkedId, int ja, int de, int fr, int es, int none) {
        if (checkedId == ja) return "ja";
        if (checkedId == de) return "de";
        if (checkedId == fr) return "fr";
        if (checkedId == es) return "es";
        if (checkedId == none) return "none";
        return "en";
    }
}
