package neel.nex.player.modules.nxtheme;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/** Colour picker dialog: HSV hue/saturation/value sliders, a row
 *  of preset swatches and a hex field, all feeding one live
 *  colour. Every change fires onLive so the preview and the role
 *  row update while picking; Cancel fires onDone(false) and the
 *  caller reverts, OK fires onDone(true). The nav role also gets
 *  a "Use card colour" choice (0 = auto). */
final class ColorPicker {
    interface Listener {
        void onLive(int argb);
        void onDone(boolean accepted);
    }

    private static final int[] SWATCHES = {
            0xFF16181D, 0xFF23262D, 0xFFF2F3F5, 0xFFFFFFFF, 0xFF7C8DA6,
            0xFF2E86AB, 0xFF4C956C, 0xFFE07A5F, 0xFFC86B8A, 0xFFF2A65A,
            0xFF5FB8D9, 0xFF7FBF92, 0xFFE79AB4, 0xFF9DB2CC, 0xFF3A3F47,
            0xFF0B1B26, 0xFF101A12, 0xFF211418, 0xFF1E141A, 0xFF62666E};

    private final Activity activity;
    private final ThemeUi ui;
    private final Listener listener;
    private final float[] hsv = new float[3];
    private boolean syncing;
    private View previewSwatch;
    private EditText hexField;
    private SeekBar hueBar, satBar, valBar;
    private TextView hueVal, satVal, valVal;

    private ColorPicker(Activity activity, ThemeUi ui, int initial,
                        Listener listener) {
        this.activity = activity;
        this.ui = ui;
        this.listener = listener;
        Color.colorToHSV(initial == 0 ? ui.pal.surface : initial, hsv);
    }

    static void show(Activity activity, ThemeUi ui, String title,
                     int initial, boolean allowAuto, Listener listener) {
        new ColorPicker(activity, ui, initial, listener)
                .build(title, allowAuto);
    }

    private int currentColor() {
        return Color.HSVToColor(hsv);
    }

    private void build(String title, boolean allowAuto) {
        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(4));

        LinearLayout top = ui.row();
        previewSwatch = new View(activity);
        previewSwatch.setLayoutParams(
                new LinearLayout.LayoutParams(ui.dp(52), ui.dp(52)));
        top.addView(previewSwatch);
        hexField = new EditText(activity);
        hexField.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        hexField.setTextColor(ui.pal.text);
        hexField.setHint("#RRGGBB");
        hexField.setHintTextColor(ui.pal.secondary);
        LinearLayout.LayoutParams hexLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hexLp.leftMargin = ui.dp(14);
        top.addView(hexField, hexLp);
        col.addView(top);

        TextView[] out = new TextView[1];
        col.addView(ui.sliderLabelRow("Hue", out));
        hueVal = out[0];
        hueBar = ui.slider(360, Math.round(hsv[0]), hsvListener(0));
        col.addView(hueBar);
        col.addView(ui.sliderLabelRow("Saturation", out));
        satVal = out[0];
        satBar = ui.slider(100, Math.round(hsv[1] * 100), hsvListener(1));
        col.addView(satBar);
        col.addView(ui.sliderLabelRow("Brightness", out));
        valVal = out[0];
        valBar = ui.slider(100, Math.round(hsv[2] * 100), hsvListener(2));
        col.addView(valBar);

        col.addView(swatchGrid());

        if (allowAuto) {
            Button auto = ui.ghostButton("Use card colour (auto)", v -> {
                listener.onLive(0);
            });
            col.addView(auto);
            col.addView(ui.note("Auto follows the Cards colour. "
                    + "Picking any colour above overrides it."));
        }

        hexField.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,
                    int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s,
                    int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (syncing) return;
                String v = s.toString().trim();
                if (!v.startsWith("#")) v = "#" + v;
                if (v.length() != 7 && v.length() != 9) return;
                try {
                    int color = Color.parseColor(v);
                    Color.colorToHSV(color, hsv);
                    syncControls(false);
                    listener.onLive(currentColor());
                } catch (IllegalArgumentException ignored) {}
            }
        });

        ScrollView scroll = new ScrollView(activity);
        scroll.addView(col);
        syncControls(true);

        new AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(scroll)
                .setPositiveButton("Done", (d, w) -> listener.onDone(true))
                .setNegativeButton("Cancel", (d, w) -> listener.onDone(false))
                .setOnCancelListener(d -> listener.onDone(false))
                .show();
    }

    private SeekBar.OnSeekBarChangeListener hsvListener(final int channel) {
        return new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar,
                    int progress, boolean fromUser) {
                if (!fromUser || syncing) return;
                if (channel == 0) hsv[0] = progress;
                else hsv[channel] = progress / 100f;
                syncControls(true);
                listener.onLive(currentColor());
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        };
    }

    private View swatchGrid() {
        LinearLayout grid = new LinearLayout(activity);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(0, ui.dp(14), 0, 0);
        int perRow = 10;
        for (int r = 0; r < SWATCHES.length; r += perRow) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            for (int i = r; i < Math.min(r + perRow, SWATCHES.length); i++) {
                final int color = SWATCHES[i];
                View sw = ui.swatch(color, 30);
                LinearLayout.LayoutParams lp =
                        (LinearLayout.LayoutParams) sw.getLayoutParams();
                lp.setMargins(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));
                sw.setOnClickListener(v -> {
                    Color.colorToHSV(color, hsv);
                    syncControls(true);
                    listener.onLive(currentColor());
                });
                row.addView(sw);
            }
            grid.addView(row);
        }
        return grid;
    }

    /** Push hsv into swatch, sliders, labels and (optionally) the
     *  hex field, without re-firing listeners. */
    private void syncControls(boolean updateHex) {
        syncing = true;
        int color = currentColor();
        previewSwatch.setBackground(ui.rounded(color, 14,
                ThemeDraft.withAlpha(ui.pal.border, 0xAA)));
        hueBar.setProgress(Math.round(hsv[0]));
        satBar.setProgress(Math.round(hsv[1] * 100));
        valBar.setProgress(Math.round(hsv[2] * 100));
        hueVal.setText(Math.round(hsv[0]) + "°");
        satVal.setText(Math.round(hsv[1] * 100) + "%");
        valVal.setText(Math.round(hsv[2] * 100) + "%");
        if (updateHex) {
            hexField.setText(ThemeDraft.hex(color));
            hexField.setSelection(hexField.getText().length());
        }
        syncing = false;
    }
}
