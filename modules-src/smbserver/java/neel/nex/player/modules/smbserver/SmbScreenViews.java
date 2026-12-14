package neel.nex.player.modules.smbserver;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import neel.nex.player.modules.host.ModuleHost;

/** View factories and drawn helper views for
 *  {@link SmbScreen}: frosted cards, fields, switches,
 *  address boxes, plus the backdrop washes and the drawn
 *  password eye. Split out of SmbScreen to keep every file
 *  under the 599-line chunk limit; design is unchanged.
 *  Reads palette/density/state from SmbScreen live, so
 *  nothing goes stale across resume. */
final class SmbScreenViews {
    private final SmbScreen s;

    SmbScreenViews(SmbScreen screen) { this.s = screen; }

    static int alpha(int color, int a) {
        return (a << 24) | (color & 0x00FFFFFF);
    }
    private int dp(float v) { return s.dp(v); }

    FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
    }
    LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }
    LinearLayout vbox() {
        LinearLayout box = new LinearLayout(s.activity);
        box.setOrientation(LinearLayout.VERTICAL);
        return box;
    }
    TextView text(String str, float sp, int color, boolean bold) {
        TextView tv = new TextView(s.activity);
        tv.setText(str);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(tv.getTypeface(), Typeface.BOLD);
        return tv;
    }
    TextView label(String str) {
        TextView tv = text(str.toUpperCase(), 12, s.palette().secondary, true);
        tv.setPadding(dp(2), dp(14), 0, dp(4));
        return tv;
    }
    TextView helper(String str) {
        TextView tv = text(str, 12, s.palette().secondary, false);
        tv.setPadding(dp(2), dp(5), 0, 0);
        return tv;
    }
    LinearLayout card(LinearLayout parent, String title) {
        LinearLayout card = vbox();
        card.setPadding(dp(18), dp(16), dp(18), dp(18));
        card.setBackground(glassBg());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        card.setLayoutParams(lp);
        TextView head = text(title.toUpperCase(), 12, s.palette().focus, true);
        head.setPadding(0, 0, 0, dp(10));
        card.addView(head);
        parent.addView(card);
        return card;
    }
    LinearLayout row(LinearLayout parent) {
        LinearLayout row = new LinearLayout(s.activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row);
        return row;
    }
    void divider(LinearLayout parent) {
        View line = new View(s.activity);
        line.setBackgroundColor(alpha(s.palette().border, 0x55));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        lp.topMargin = dp(14);
        lp.bottomMargin = dp(14);
        line.setLayoutParams(lp);
        parent.addView(line);
    }
    GradientDrawable glassBg() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(alpha(s.palette().surface, 0xDB));
        g.setCornerRadius(dp(22));
        g.setStroke(Math.max(1, dp(1)), alpha(s.palette().accent, 0x59));
        return g;
    }
    GradientDrawable fieldBg(boolean focused) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(alpha(s.palette().surface, 0xF2));
        g.setCornerRadius(dp(14));
        g.setStroke(Math.max(1, dp(focused ? 2 : 1)),
                focused ? s.palette().focus : alpha(s.palette().border, 0x99));
        return g;
    }
    EditText field(String value, boolean password) {
        EditText et = new EditText(s.activity);
        et.setText(value);
        et.setSingleLine(true);
        et.setTextSize(16);
        et.setTextColor(s.palette().text);
        et.setHintTextColor(alpha(s.palette().secondary, 0x99));
        et.setBackground(fieldBg(false));
        et.setPadding(dp(14), dp(13), dp(14), dp(13));
        et.setMinimumHeight(dp(52));
        if (password) {
            et.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            et.addTextChangedListener(s.simpleWatcher(() -> {
                if (s.suppressDirty) return;
                s.passwordDirty = true;
                s.fieldsDirty = true;
                s.updatePasswordState();
            }));
        }
        et.setOnFocusChangeListener((v, hasFocus) -> {
            et.setBackground(fieldBg(hasFocus));
            if (hasFocus) s.scrollFieldIntoView(et);
        });
        return et;
    }
    Switch themedSwitch() {
        Switch sw = new Switch(s.activity);
        ModuleHost.Palette p = s.palette();
        int[][] states = {{android.R.attr.state_checked}, {}};
        sw.setThumbTintList(new ColorStateList(states,
                new int[]{p.onAccent, p.surface}));
        sw.setTrackTintList(new ColorStateList(states,
                new int[]{p.focus, alpha(p.secondary, 0x59)}));
        sw.setMinimumHeight(dp(48));
        return sw;
    }
    TextView pillButton(String label) {
        TextView tv = text(label, 14, s.palette().focus, true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(18), dp(11), dp(18), dp(11));
        tv.setMinimumHeight(dp(48));
        tv.setClickable(true);
        tv.setFocusable(true);
        GradientDrawable g = new GradientDrawable();
        g.setColor(alpha(s.palette().accentSoft, 0xE6));
        g.setCornerRadius(dp(999));
        g.setStroke(Math.max(1, dp(1)), alpha(s.palette().accent, 0x66));
        tv.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        tv.setLayoutParams(lp);
        return tv;
    }
    /** Address box: prominent (accent-tinted, larger) for the
     *  TV/manual URL, quiet for the Windows command. Tap copies. */
    TextView addressBox(LinearLayout parent, boolean prominent) {
        ModuleHost.Palette p = s.palette();
        TextView tv = text("", prominent ? 16 : 12.5f, p.text, true);
        tv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tv.setLineSpacing(0, 1.2f);
        GradientDrawable g = new GradientDrawable();
        g.setColor(prominent ? alpha(p.accentSoft, 0xE6)
                : alpha(p.surface, 0xF2));
        g.setCornerRadius(dp(14));
        g.setStroke(Math.max(1, dp(1)),
                prominent ? alpha(p.accent, 0x8C) : alpha(p.border, 0x80));
        tv.setBackground(g);
        tv.setPadding(dp(14), dp(13), dp(14), dp(13));
        tv.setMinimumHeight(dp(52));
        tv.setGravity(Gravity.CENTER_VERTICAL);
        tv.setClickable(true);
        tv.setFocusable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(8);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) s.activity
                    .getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("SMB address",
                        tv.getText().toString()));
                toast("Address copied");
            }
        });
        parent.addView(tv);
        return tv;
    }
    void toast(String m) {
        Toast.makeText(s.activity, m, Toast.LENGTH_LONG).show();
    }
}

/** Soft accent washes behind the frosted cards. Decorative
 *  only — no text ever sits directly on this layer. */
final class BackdropView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int accent, accentSoft;
    BackdropView(Context ctx, ModuleHost.Palette p) {
        super(ctx);
        accent = p.accent;
        accentSoft = p.accentSoft;
    }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        paint.setColor(SmbScreenViews.alpha(accentSoft, 0x73));
        canvas.drawCircle(w * 0.92f, h * 0.02f, w * 0.55f, paint);
        paint.setColor(SmbScreenViews.alpha(accent, 0x2E));
        canvas.drawCircle(w * 0.05f, h * 0.98f, w * 0.5f, paint);
    }
}

/** Drawn vector eye (no emoji): open eye when the password is
 *  visible, slashed eye when masked. 48dp touch target. */
final class EyeView extends View {
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private boolean shown;
    EyeView(Context ctx, int color, float density) {
        super(ctx);
        this.density = density;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2f * density);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setColor(color);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(color);
        setClickable(true);
        setFocusable(true);
    }
    void setShown(boolean shown) {
        this.shown = shown;
        invalidate();
    }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float ew = 11f * density;   // half eye width
        float eh = 6.5f * density;  // half eye height
        Path eye = new Path();
        eye.moveTo(cx - ew, cy);
        eye.quadTo(cx, cy - eh * 2f, cx + ew, cy);
        eye.quadTo(cx, cy + eh * 2f, cx - ew, cy);
        eye.close();
        canvas.drawPath(eye, stroke);
        canvas.drawCircle(cx, cy, 3.2f * density, fill);
        if (!shown) {
            float sx = 8.5f * density, sy = 8.5f * density;
            canvas.drawLine(cx - sx, cy + sy, cx + sx, cy - sy, stroke);
        }
    }
}
