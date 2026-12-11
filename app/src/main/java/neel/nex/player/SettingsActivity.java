package neel.nex.player;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.widget.CompoundButtonCompat;

/**
 * Settings — 4.1 redesign (docs/DESIGN_SPEC.md §4.18): grouped cards of
 * rows instead of one long page of radio lists. Every setting from v8
 * onwards is still here and wired to the same Prefs keys:
 *  - Appearance: Theme — White / Dark / Dimm / System (segmented).
 *  - Playback: Hardware acceleration, Audio &amp; subtitle language
 *    (both preferred languages in one dialog), Subtitle size, Bold
 *    subtitles, Screen orientation (video).
 *  - Library: Playback history (resume / Up next), Show hidden media
 *    folders (.nomedia, All videos).
 *  - Network &amp; more: Prefer SMB 1, Permissions &amp; setup (wizard),
 *    Advanced (audio output, network caching, custom libVLC options,
 *    verbose logs — the settings the design has no row for), About.
 * A row with a value opens a single-choice dialog; a switch row toggles
 * in place. Behaviour of each setting is unchanged.
 */
public class SettingsActivity extends ThemedActivity {
    private Prefs prefs;

    private static final String[] HW_VALUES = {"full", "decoding", "auto", "disabled"};
    private static final int[] HW_LABELS = {R.string.settings_hw_full, R.string.settings_hw_decoding,
            R.string.settings_hw_auto, R.string.settings_hw_disabled};
    private static final String[] LANG_VALUES = {"en", "ja", "de", "fr", "es", "none"};
    private static final int[] LANG_LABELS = {R.string.settings_lang_en, R.string.settings_lang_ja,
            R.string.settings_lang_de, R.string.settings_lang_fr, R.string.settings_lang_es,
            R.string.settings_lang_none};
    private static final String[] SUB_VALUES = {"small", "medium", "large"};
    private static final int[] SUB_LABELS = {R.string.settings_sub_small, R.string.settings_sub_medium,
            R.string.settings_sub_large};
    private static final int[] SEEK_VALUES = {5, 10, 15, 20, 30, 60};
    private static final int[] SEEK_LABELS = {R.string.seek_step_5, R.string.seek_step_10,
            R.string.seek_step_15, R.string.seek_step_20, R.string.seek_step_30, R.string.seek_step_60};
    private static final String[] ORIENT_VALUES = {"automatic", "portrait", "landscape"};
    private static final int[] ORIENT_LABELS = {R.string.settings_orientation_auto,
            R.string.settings_orientation_portrait, R.string.settings_orientation_landscape};
    private static final String[] THEME_VALUES = {Themes.WHITE, Themes.DARK, Themes.DIMM, Themes.SYSTEM};
    private static final int[] THEME_IDS = {R.id.themeWhite, R.id.themeDark, R.id.themeDimm, R.id.themeSystem};

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        prefs = new Prefs(this);
        BottomNav.attach(this, BottomNav.SETTINGS);

        // Appearance — segmented theme control.
        for (int i = 0; i < THEME_IDS.length; i++) {
            final String value = THEME_VALUES[i];
            findViewById(THEME_IDS[i]).setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (value.equals(prefs.theme())) return;
                    showTheme(value);
                    onThemeChosen(value);
                }
            });
        }
        showTheme(prefs.theme());

        // Playback.
        valueRow(R.id.rowHw, R.string.settings_hw, 0, new Runnable() {
            @Override public void run() {
                choose(R.string.settings_hw, HW_LABELS, indexOf(HW_VALUES, prefs.hwAccel(), 0),
                        new Choice() { @Override public void pick(int i) { prefs.setHwAccel(HW_VALUES[i]); refresh(); } });
            }
        });
        valueRow(R.id.rowLang, R.string.settings_lang_row, 0, new Runnable() {
            @Override public void run() { showLanguages(); }
        });
        valueRow(R.id.rowSubSize, R.string.settings_sub_size, 0, new Runnable() {
            @Override public void run() {
                choose(R.string.settings_sub_size, SUB_LABELS, indexOf(SUB_VALUES, prefs.subSize(), 1),
                        new Choice() { @Override public void pick(int i) { prefs.setSubSize(SUB_VALUES[i]); refresh(); } });
            }
        });
        switchRow(R.id.rowSubBold, R.string.settings_sub_bold, 0, prefs.subBold(), new Toggle() {
            @Override public void set(boolean on) { prefs.setSubBold(on); }
        });
        valueRow(R.id.rowOrient, R.string.settings_orientation, 0, new Runnable() {
            @Override public void run() {
                choose(R.string.settings_orientation, ORIENT_LABELS,
                        indexOf(ORIENT_VALUES, prefs.videoOrientation(), 2),
                        new Choice() { @Override public void pick(int i) { prefs.setVideoOrientation(ORIENT_VALUES[i]); refresh(); } });
            }
        });

        // 4.1: the player's skip forward / back step (centre buttons,
        // double-tap, remote Left/Right).
        valueRow(R.id.rowSeekStep, R.string.settings_seek_step, 0, new Runnable() {
            @Override public void run() {
                choose(R.string.settings_seek_step, SEEK_LABELS, seekIndex(prefs.seekStepSec()),
                        new Choice() { @Override public void pick(int i) { prefs.setSeekStepSec(SEEK_VALUES[i]); refresh(); } });
            }
        });

        // Library.
        switchRow(R.id.rowHistory, R.string.settings_history, R.string.settings_history_short_note,
                prefs.historyEnabled(), new Toggle() {
            @Override public void set(boolean on) { prefs.setHistoryEnabled(on); }
        });
        // 4.1: show or hide "Recently added" on the Home screen.
        switchRow(R.id.rowHomeRecent, R.string.settings_home_recent, R.string.settings_home_recent_note,
                prefs.homeRecentEnabled(), new Toggle() {
            @Override public void set(boolean on) { prefs.setHomeRecentEnabled(on); }
        });
        // v3.4: All Videos — also list videos in folders that contain a
        // .nomedia file (Android leaves those out).
        switchRow(R.id.rowNomedia, R.string.settings_nomedia_short, 0,
                prefs.showNomediaVideos(), new Toggle() {
            @Override public void set(boolean on) { prefs.setShowNomediaVideos(on); }
        });

        // Network & more.
        switchRow(R.id.rowSmb1, R.string.settings_smb1, R.string.settings_smb1_short_note,
                prefs.preferSmb1(), new Toggle() {
            @Override public void set(boolean on) { prefs.setPreferSmb1(on); }
        });
        // v2.0: Permissions & setup wizard (storage, SMB User Mode, USB).
        valueRow(R.id.rowSetup, R.string.settings_permissions_setup, 0, new Runnable() {
            @Override public void run() {
                startActivity(new Intent(SettingsActivity.this, SetupWizardActivity.class));
            }
        });
        valueRow(R.id.rowAdvanced, R.string.settings_advanced, 0, new Runnable() {
            @Override public void run() { showAdvanced(); }
        });
        valueRow(R.id.rowAbout, R.string.settings_about_row, 0, new Runnable() {
            @Override public void run() {
                startActivity(new Intent(SettingsActivity.this, AboutActivity.class));
            }
        });
        refresh();
    }

    // ---------------------------------------------------------------- rows

    private interface Choice { void pick(int index); }
    interface Toggle { void set(boolean on); }

    private View valueRow(int id, int label, int note, final Runnable onTap) {
        View row = findViewById(id);
        ((TextView) row.findViewById(R.id.rowLabel)).setText(label);
        setNote(row, note);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onTap.run(); }
        });
        return row;
    }

    private static void setNote(View row, int note) {
        TextView n = row.findViewById(R.id.rowNote);
        if (note != 0) { n.setText(note); n.setVisibility(View.VISIBLE); }
        else n.setVisibility(View.GONE);
    }

    /** Turn an item_setting_row into a switch row. */
    static void switchRow(final View row, int label, int note, boolean on, final Toggle toggle) {
        ((TextView) row.findViewById(R.id.rowLabel)).setText(label);
        setNote(row, note);
        row.findViewById(R.id.rowValue).setVisibility(View.GONE);
        row.findViewById(R.id.rowChevron).setVisibility(View.GONE);
        final SwitchCompat sw = row.findViewById(R.id.rowSwitch);
        // Every row's switch has the same id (one include layout), so
        // Android's saved-state restore after a theme change would copy
        // the LAST switch's state onto all of them. Prefs is the only
        // source of truth: never save/restore the view state.
        sw.setSaveEnabled(false);
        sw.setVisibility(View.VISIBLE);
        sw.setChecked(on);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sw.setChecked(!sw.isChecked());
                toggle.set(sw.isChecked());
            }
        });
    }

    private void switchRow(int id, int label, int note, boolean on, Toggle toggle) {
        switchRow(findViewById(id), label, note, on, toggle);
    }

    private void setValue(int rowId, CharSequence value) {
        ((TextView) findViewById(rowId).findViewById(R.id.rowValue)).setText(value);
    }

    /** Re-read every value row from Prefs. */
    private static int seekIndex(int sec) {
        for (int i = 0; i < SEEK_VALUES.length; i++) if (SEEK_VALUES[i] == sec) return i;
        return 1;
    }

    private void refresh() {
        setValue(R.id.rowHw, getString(HW_LABELS[indexOf(HW_VALUES, prefs.hwAccel(), 0)]));
        String a = langName(prefs.prefAudioLang()), s = langName(prefs.prefSubLang());
        setValue(R.id.rowLang, a.equals(s) ? a : a + " / " + s);
        setValue(R.id.rowSubSize, getString(SUB_LABELS[indexOf(SUB_VALUES, prefs.subSize(), 1)]));
        setValue(R.id.rowOrient, getString(ORIENT_LABELS[indexOf(ORIENT_VALUES, prefs.videoOrientation(), 2)]));
        setValue(R.id.rowSeekStep, getString(SEEK_LABELS[seekIndex(prefs.seekStepSec())]));
        setValue(R.id.rowSetup, "");
        setValue(R.id.rowAdvanced, "");
        setValue(R.id.rowAbout, BuildConfig.VERSION_NAME);
    }

    private String langName(String code) {
        int i = indexOf(LANG_VALUES, code, 0);
        return i == LANG_VALUES.length - 1 ? "Off" : getString(LANG_LABELS[i]);
    }

    private static int indexOf(String[] values, String v, int fallback) {
        for (int i = 0; i < values.length; i++) if (values[i].equals(v)) return i;
        return fallback;
    }

    // ------------------------------------------------------------- theme

    private void showTheme(String theme) {
        int ink = Themes.color(this, R.attr.nexText);
        int quiet = Themes.color(this, R.attr.nexText2);
        for (int i = 0; i < THEME_IDS.length; i++) {
            TextView b = findViewById(THEME_IDS[i]);
            boolean on = THEME_VALUES[i].equals(theme);
            b.setBackgroundResource(on ? R.drawable.seg_on : 0);
            b.setTextColor(on ? ink : quiet);
            b.setTypeface(android.graphics.Typeface.create("sans-serif", on
                    ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL));
            b.setContentDescription(b.getText() + " theme" + (on ? ", selected" : ""));
        }
    }

    // ----------------------------------------------------------- dialogs

    private void choose(int title, int[] labels, int checked, final Choice choice) {
        String[] items = new String[labels.length];
        for (int i = 0; i < labels.length; i++) items[i] = getString(labels[i]);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    choice.pick(which);
                    d.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showLanguages() {
        View v = LayoutInflater.from(this).inflate(R.layout.dialog_languages, null);
        RadioGroup audio = v.findViewById(R.id.audioLangGroup);
        RadioGroup subs = v.findViewById(R.id.subLangGroup);
        fillLangGroup(audio, prefs.prefAudioLang());
        fillLangGroup(subs, prefs.prefSubLang());
        audio.setOnCheckedChangeListener((g, id) -> { prefs.setPrefAudioLang(LANG_VALUES[id]); refresh(); });
        subs.setOnCheckedChangeListener((g, id) -> { prefs.setPrefSubLang(LANG_VALUES[id]); refresh(); });
        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_lang_row)
                .setView(v)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    /** One radio per language; the radio's id is its LANG_VALUES index. */
    private void fillLangGroup(RadioGroup g, String current) {
        ColorStateList tint = ColorStateList.valueOf(Themes.color(this, R.attr.nexAccentFg));
        int checked = indexOf(LANG_VALUES, current, 0);
        for (int i = 0; i < LANG_VALUES.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(i);
            rb.setText(i == LANG_VALUES.length - 1 ? "Off" : getString(LANG_LABELS[i]));
            rb.setTextSize(15);
            rb.setTextColor(Themes.color(this, R.attr.nexText));
            rb.setMinHeight(Math.round(44 * getResources().getDisplayMetrics().density));
            CompoundButtonCompat.setButtonTintList(rb, tint);
            g.addView(rb);
        }
        g.check(checked);
    }

    private void showAdvanced() {
        View v = LayoutInflater.from(this).inflate(R.layout.dialog_advanced, null);
        RadioGroup audio = v.findViewById(R.id.audioGroup);
        audio.check("audiotrack".equals(prefs.audioOut()) ? R.id.audioTrack : R.id.audioOpensles);
        audio.setOnCheckedChangeListener((g, id) ->
                prefs.setAudioOut(id == R.id.audioTrack ? "audiotrack" : "opensles"));
        final EditText etCaching = v.findViewById(R.id.etCaching);
        etCaching.setText(String.valueOf(prefs.networkCachingMs()));
        final EditText etCustomVlc = v.findViewById(R.id.etCustomVlc);
        etCustomVlc.setText(prefs.customVlcOptions());
        switchRow(v.findViewById(R.id.rowVerbose), R.string.settings_verbose, R.string.settings_verbose_note,
                prefs.verboseLogs(), new Toggle() {
            @Override public void set(boolean on) {
                prefs.setVerboseLogs(on);
                // v3.4: the log can hold network logins — delete it the
                // moment verbose logging is switched off.
                if (!on) Prefs.deleteVlcLog(SettingsActivity.this);
            }
        });
        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_advanced)
                .setView(v)
                .setPositiveButton(android.R.string.ok, null)
                .setOnDismissListener(d -> {
                    // Persist the free-text fields however the dialog closes.
                    try {
                        String t = etCaching.getText().toString().trim();
                        if (!t.isEmpty()) prefs.setNetworkCachingMs(Integer.parseInt(t));
                    } catch (Exception ignored) {
                        // Not a number — keep the old value.
                    }
                    prefs.setCustomVlcOptions(etCustomVlc.getText().toString());
                })
                .show();
    }
}
