package neel.nex.player;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.widget.CompoundButtonCompat;

/**
 * Settings — 4.1 redesign (docs/DESIGN_SPEC.md §4.18): grouped cards of
 * rows instead of one long page of radio lists. Every setting from v8
 * onwards is still here and wired to the same Prefs keys:
 *  - Appearance: Theme — White / Dark / Dimm / System (segmented),
 *    Videos tab show/hide (4.1.4).
 *  - Playback: Hardware acceleration, Audio &amp; subtitle language
 *    (both preferred languages in one dialog), Subtitle size, Bold
 *    subtitles, Screen orientation (video).
 *  - Library: Playback history card, Show hidden media
 *    folders (.nomedia, All videos), Clear cache (real measured
 *    size), Clear history (4.5.0 — see DataWipe; neither touches
 *    logins, favourites, track memory or settings).
 *  - Network &amp; more: Prefer SMB 1, Permissions &amp; setup (wizard),
 *    Advanced (audio output, network caching, custom libVLC options,
 *    verbose logs — the settings the design has no row for), About.
 * A row with a value opens a single-choice dialog; a switch row toggles
 * in place. Behaviour of each setting is unchanged.
 */
public class SettingsActivity extends ThemedActivity {
    private Prefs prefs;
    /** Advanced-dialog free-text fields while the dialog is open, so
     *  onPause can persist them even if the process dies with the
     *  dialog up (they also save as typed — see showAdvanced). */
    private EditText advancedCaching;
    private EditText advancedCustom;
    /** 4.5.0: last measured cache size in bytes (-1 = measuring).
     *  Measured off the UI thread; the row shows the real bytes. */
    private volatile long cacheBytes = -1;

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

        // 4.1.4: show/hide the Videos (All videos) bottom-nav tab.
        // BottomNav persists it and animates this screen's bar;
        // Home's search button follows the same choice.
        switchRow(R.id.rowVideosTab, R.string.settings_videos_tab,
                R.string.settings_videos_tab_note, prefs.videosTabShown(), new Toggle() {
            @Override public void set(boolean on) {
                BottomNav.setVideosTabShown(SettingsActivity.this, on);
            }
        });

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
        switchRow(R.id.rowNomedia, R.string.settings_nomedia_short, R.string.settings_nomedia_note,
                prefs.showNomediaVideos(), new Toggle() {
            @Override public void set(boolean on) { prefs.setShowNomediaVideos(on); }
        });
        // 4.5.2: hidden-folder privacy. Switching on also purges
        // existing hidden-folder history/track memory (backups
        // scrubbed) so nothing hidden can resurface in a list.
        switchRow(R.id.rowHiddenPrivate, R.string.settings_hidden_private,
                R.string.settings_hidden_private_note,
                prefs.hiddenFoldersPrivate(), new Toggle() {
            @Override public void set(boolean on) {
                prefs.setHiddenFoldersPrivate(on);
                if (!on) return;
                new Thread(new Runnable() {
                    @Override public void run() {
                        DataWipe.purgeHiddenPrivate(SettingsActivity.this);
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (isFinishing() || isDestroyed()) return;
                                android.widget.Toast.makeText(SettingsActivity.this,
                                        R.string.settings_hidden_private_on,
                                        android.widget.Toast.LENGTH_SHORT).show();
                                refresh();
                            }
                        });
                    }
                }, "nex-hidden-privacy").start();
            }
        });
        // 4.5.0: Clear cache — value is the real measured size of
        // the app-owned thumbnail/icon/temp caches (DataWipe).
        valueRow(R.id.rowClearCache, R.string.v450_clear_cache,
                R.string.v450_clear_cache_note, new Runnable() {
            @Override public void run() { confirmClearCache(); }
        });
        // 4.5.0: Clear history — resume/watched/Continue watching,
        // with confirmation; logins/favourites/tracks/settings stay.
        valueRow(R.id.rowClearHistory, R.string.v450_clear_history,
                R.string.v450_clear_history_note, new Runnable() {
            @Override public void run() { confirmClearHistory(); }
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
        TextView labelView = row.findViewById(R.id.rowLabel);
        labelView.setText(label);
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
                row.sendAccessibilityEvent(
                        android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED);
            }
        });
        // TalkBack: the row IS the switch. The visual SwitchCompat is
        // decorative (not clickable/focusable), so without this the
        // row was announced as plain text with no on/off state.
        // Expose the row with the Switch class, checkable + live
        // checked state, and the label (+ note) as its description;
        // the child texts step aside so nothing is read twice.
        String description = labelView.getText().toString();
        TextView noteView = row.findViewById(R.id.rowNote);
        if (note != 0 && noteView.getText().length() > 0) {
            description = description + ". " + noteView.getText();
        }
        row.setContentDescription(description);
        labelView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        noteView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ViewCompat.setAccessibilityDelegate(row, new AccessibilityDelegateCompat() {
            @Override public void onInitializeAccessibilityNodeInfo(
                    View host, AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Switch");
                info.setCheckable(true);
                info.setChecked(sw.isChecked());
                info.setClickable(true);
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
        // 4.5.6: update red dot on the About row too (tab dot
        // already existed), same source of truth, clears when
        // current. Dot itself is not a TalkBack stop; the row
        // description carries "Update available" once.
        boolean updateWaiting = UpdateChecker.updateWaiting(this);
        View aboutRow = findViewById(R.id.rowAbout);
        if (aboutRow != null) {
            View dot = aboutRow.findViewById(R.id.rowUpdateDot);
            if (dot != null) dot.setVisibility(
                    updateWaiting ? View.VISIBLE : View.GONE);
            View label = aboutRow.findViewById(R.id.rowLabel);
            View value = aboutRow.findViewById(R.id.rowValue);
            if (updateWaiting) {
                aboutRow.setContentDescription(
                        getString(R.string.settings_about_row) + ", "
                        + BuildConfig.VERSION_NAME + ", "
                        + getString(R.string.nav_update_available));
                if (label != null) label.setImportantForAccessibility(
                        View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                if (value != null) value.setImportantForAccessibility(
                        View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            } else {
                aboutRow.setContentDescription(null);
                if (label != null) label.setImportantForAccessibility(
                        View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
                if (value != null) value.setImportantForAccessibility(
                        View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            }
        }
        setValue(R.id.rowClearCache, cacheBytes < 0
                ? "\u2026" : MediaItem.formatSize(cacheBytes));
        measureCache();
    }

    /** 4.5.0: measure the real cache size off the UI thread (the
     *  thumbnail cache alone can hold thousands of files), then
     *  show it on the row. */
    private void measureCache() {
        new Thread(new Runnable() {
            @Override public void run() {
                final long bytes = DataWipe.cacheSizeBytes(SettingsActivity.this);
                final int history = DataWipe.historyCount(SettingsActivity.this);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        cacheBytes = bytes;
                        setValue(R.id.rowClearCache, MediaItem.formatSize(bytes));
                        setValue(R.id.rowClearHistory, getString(
                                R.string.v450_history_entries, history));
                    }
                });
            }
        }).start();
    }

    private void confirmClearCache() {
        if (cacheBytes == 0) {
            android.widget.Toast.makeText(this,
                    R.string.v450_cache_already_empty,
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        String size = cacheBytes < 0 ? "\u2026" : MediaItem.formatSize(cacheBytes);
        new AlertDialog.Builder(this)
                .setTitle(R.string.v450_clear_cache)
                .setMessage(getString(R.string.v450_clear_cache_msg, size))
                .setPositiveButton(R.string.v450_clear_cache_confirm,
                        new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(
                            android.content.DialogInterface d, int which) {
                        new Thread(new Runnable() {
                            @Override public void run() {
                                final DataWipe.Result r =
                                        DataWipe.clearCache(SettingsActivity.this);
                                final long remaining = DataWipe.cacheSizeBytes(
                                        SettingsActivity.this);
                                runOnUiThread(new Runnable() {
                                    @Override public void run() {
                                        if (isFinishing() || isDestroyed()) return;
                                        cacheBytes = remaining;
                                        setValue(R.id.rowClearCache,
                                                MediaItem.formatSize(remaining));
                                        android.widget.Toast.makeText(
                                                SettingsActivity.this,
                                                getString(R.string.v450_cache_cleared_toast,
                                                        MediaItem.formatSize(r.bytesFreed)),
                                                android.widget.Toast.LENGTH_SHORT).show();
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void confirmClearHistory() {
        final int count = DataWipe.historyCount(this);
        if (count == 0) {
            android.widget.Toast.makeText(this,
                    R.string.v450_history_already_empty,
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.v450_clear_history)
                .setMessage(getString(R.string.v450_clear_history_msg, count))
                .setPositiveButton(R.string.v450_clear_history_confirm,
                        new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(
                            android.content.DialogInterface d, int which) {
                        new Thread(new Runnable() {
                            @Override public void run() {
                                final int removed =
                                        DataWipe.clearHistory(SettingsActivity.this);
                                runOnUiThread(new Runnable() {
                                    @Override public void run() {
                                        if (isFinishing() || isDestroyed()) return;
                                        setValue(R.id.rowClearHistory, getString(
                                                R.string.v450_history_entries,
                                                DataWipe.historyCount(
                                                        SettingsActivity.this)));
                                        android.widget.Toast.makeText(
                                                SettingsActivity.this,
                                                getString(R.string.v450_history_cleared_toast,
                                                        removed),
                                                android.widget.Toast.LENGTH_SHORT).show();
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private String langName(String code) {
        int i = indexOf(LANG_VALUES, code, 0);
        return i == LANG_VALUES.length - 1 ? getString(R.string.settings_lang_off)
                : getString(LANG_LABELS[i]);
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
            b.setContentDescription(on
                    ? getString(R.string.settings_theme_selected, b.getText())
                    : getString(R.string.settings_theme_name, b.getText()));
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
            rb.setText(i == LANG_VALUES.length - 1
                    ? getString(R.string.settings_lang_off) : getString(LANG_LABELS[i]));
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
                    saveCaching(etCaching.getText());
                    prefs.setCustomVlcOptions(etCustomVlc.getText().toString());
                    advancedCaching = null;
                    advancedCustom = null;
                })
                .show();
    }

    private void saveCaching(CharSequence text) {
        try {
            String t = text == null ? "" : text.toString().trim();
            if (!t.isEmpty()) prefs.setNetworkCachingMs(Integer.parseInt(t));
        } catch (Exception ignored) {
            // Not a number (yet) — keep the last valid value.
        }
    }

    @Override protected void onResume() {
        super.onResume();
        // 4.5.0: cache size / history count are live values.
        // 4.5.6: re-attach nav so the tab dot syncs after About.
        BottomNav.attach(this, BottomNav.SETTINGS);
        if (prefs != null) refresh();
    }

    @Override protected void onPause() {
        super.onPause();
        // Advanced dialog still open when we leave: persist its
        // fields now, not only on dismiss.
        if (advancedCaching != null) saveCaching(advancedCaching.getText());
        if (advancedCustom != null) {
            prefs.setCustomVlcOptions(advancedCustom.getText().toString());
        }
    }
}
