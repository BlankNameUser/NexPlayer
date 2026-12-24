package neel.nex.player;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;

import neel.nex.player.modules.host.ModuleHost;

/** Portrait cast screen views (5.4.17), built once by
 *  PlayerCastMode: back + cast icon + device state,
 *  artwork, title, seek with played / remaining, transport
 *  (-10 / play-pause / +10), Audio / Subtitles, Stop /
 *  Disconnect, and the idle black overlay on top. Simple
 *  and professional like VLC's cast screen — no panel, no
 *  volume slider (receiver volume is unreadable). All
 *  behaviour lives in PlayerCastMode via Actions. */
final class PlayerCastUi {
    private PlayerCastUi() {}

    interface Actions {
        void poke();
        void back();
        void playPause();
        void rewind();
        void forward();
        void audio();
        void subtitles();
        void stop();
        void disconnect();
    }

    static final class Refs {
        View root;
        View dimOverlay;
        TextView stateLine, posLabel, remainLabel, totalLabel, info;
        ImageButton playPause;
        ImageView artwork, glyph;
    }

    static Refs build(Activity activity, ModuleHost.Palette p,
                      String title, Actions actions) {
        Refs r = new Refs();
        ViewGroup playerRoot =
                activity.findViewById(R.id.playerRoot);
        if (playerRoot == null) return r;

        FrameLayout screen = new FrameLayout(activity);
        screen.setClipChildren(false);
        screen.setClipToPadding(false);
        screen.setBackgroundColor(p.background);
        screen.setClickable(true);
        screen.setOnTouchListener((v, e) -> {
            actions.poke();
            return false;
        });

        LinearLayout col = new LinearLayout(activity);
        col.setClipChildren(false);
        col.setClipToPadding(false);
        col.setOrientation(LinearLayout.VERTICAL);
        // Edge-to-edge seamless bars: background fills
        // behind transparent status/nav bars, content
        // padded by real insets (like Muse app).
        col.setPadding(dp(activity, 24), dp(activity, 12),
                dp(activity, 24), dp(activity, 16));
        androidx.core.view.ViewCompat
                .setOnApplyWindowInsetsListener(col,
                        (v, insets) -> {
                    androidx.core.graphics.Insets bars =
                            insets.getInsets(
                                androidx.core.view
                                    .WindowInsetsCompat.Type
                                    .systemBars());
                    androidx.core.graphics.Insets cut =
                            insets.getInsets(
                                androidx.core.view
                                    .WindowInsetsCompat.Type
                                    .displayCutout());
                    v.setPadding(dp(activity, 24)
                                    + Math.max(bars.left, cut.left),
                            dp(activity, 10)
                                    + Math.max(bars.top, cut.top),
                            dp(activity, 24)
                                    + Math.max(bars.right, cut.right),
                            dp(activity, 14) + bars.bottom);
                    return insets;
                });

        // Top row: back · filled cast icon · device state.
        LinearLayout top = new LinearLayout(activity);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(iconButton(activity, R.drawable.ic_back,
                "Back", p.text, actions, actions::back),
                new LinearLayout.LayoutParams(
                        dp(activity, 44), dp(activity, 44)));
        ImageView castIcon = new ImageView(activity);
        castIcon.setImageResource(R.drawable.ic_cast_outline);
        castIcon.setColorFilter(p.accent);
        castIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        castIcon.setPadding(dp(activity, 6), dp(activity, 6),
                dp(activity, 6), dp(activity, 6));
        castIcon.setContentDescription("Casting");
        LinearLayout.LayoutParams ciLp =
                new LinearLayout.LayoutParams(
                        dp(activity, 40), dp(activity, 40));
        ciLp.leftMargin = dp(activity, 4);
        top.addView(castIcon, ciLp);
        r.stateLine = text(activity, "Connecting…", 15,
                p.secondary, false);
        r.stateLine.setMaxLines(1);
        LinearLayout.LayoutParams slLp =
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        slLp.leftMargin = dp(activity, 6);
        top.addView(r.stateLine, slLp);
        col.addView(top, full());

        // Artwork, cast glyph tile until a frame lands.
        FrameLayout artFrame = new FrameLayout(activity);
        GradientDrawable artBg = new GradientDrawable();
        artBg.setColor(p.accentSoft);
        artBg.setCornerRadius(dp(activity, 16));
        artFrame.setBackground(artBg);
        artFrame.setClipToOutline(true);
        r.artwork = new ImageView(activity);
        r.artwork.setScaleType(ImageView.ScaleType.CENTER_CROP);
        r.artwork.setContentDescription("Artwork");
        artFrame.addView(r.artwork, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        r.glyph = new ImageView(activity);
        r.glyph.setImageResource(R.drawable.ic_cast_outline);
        r.glyph.setColorFilter(p.focus);
        r.glyph.setScaleType(ImageView.ScaleType.FIT_CENTER);
        FrameLayout.LayoutParams glyphLp =
                new FrameLayout.LayoutParams(
                        dp(activity, 72), dp(activity, 72));
        glyphLp.gravity = Gravity.CENTER;
        artFrame.addView(r.glyph, glyphLp);
        LinearLayout.LayoutParams artLp = full();
        artLp.topMargin = dp(activity, 14);
        artLp.height = dp(activity, 164);
        col.addView(artFrame, artLp);

        TextView heading = text(activity,
                title == null || title.isEmpty() ? "Cast" : title,
                20, p.text, true);
        heading.setMaxLines(2);
        heading.setEllipsize(android.text.TextUtils
                .TruncateAt.END);
        heading.setLineSpacing(dp(activity, 2), 1f);
        LinearLayout.LayoutParams hLp = full();
        hLp.topMargin = dp(activity, 12);
        col.addView(heading, hLp);

        // Played / remaining / total (same engine snapshot
        // as notification; no seek bar on this screen).
        LinearLayout times = new LinearLayout(activity);
        times.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams timesLp = full();
        timesLp.topMargin = dp(activity, 14);
        r.posLabel = text(activity, "0:00 played", 13,
                p.secondary, false);
        r.totalLabel = text(activity, "0:00 total", 13,
                p.secondary, false);
        r.totalLabel.setGravity(Gravity.CENTER);
        r.remainLabel = text(activity, "-0:00 left", 13,
                p.secondary, false);
        r.remainLabel.setGravity(Gravity.END);
        times.addView(r.posLabel, weight());
        times.addView(r.totalLabel, weight());
        times.addView(r.remainLabel, weight());
        col.addView(times, timesLp);

        // Transport: -10 · play/pause · +10. Nothing fake.
        LinearLayout transport = new LinearLayout(activity);
        transport.setClipChildren(false);
        transport.setClipToPadding(false);
        transport.setOrientation(LinearLayout.HORIZONTAL);
        transport.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams trLp = full();
        trLp.topMargin = dp(activity, 8);
        transport.addView(seekButton(activity,
                R.drawable.ic_replay_arrow, "Back 10 seconds",
                p, actions, actions::rewind),
                new LinearLayout.LayoutParams(
                        dp(activity, 60), dp(activity, 60)));
        r.playPause = new CirclePlayPauseButton(activity);
        r.playPause.setImageResource(R.drawable.ic_pause);
        r.playPause.setColorFilter(p.onAccent);
        styleCircularPlayPause(r.playPause, p);
        r.playPause.setScaleType(ImageView.ScaleType.FIT_CENTER);
        r.playPause.setPadding(dp(activity, 18), dp(activity, 18),
                dp(activity, 18), dp(activity, 18));
        r.playPause.setContentDescription("Pause");
        warmPlayPause(r.playPause);
        // Instant touch (6.0.0): fire on ACTION_DOWN like
        // the notification button, not on click-up — pause
        // must land the moment the finger lands. Click
        // stays for accessibility/keyboard (touch consumes,
        // so no double toggle).
        r.playPause.setOnTouchListener((v, e) -> {
            if (e.getActionMasked()
                    == MotionEvent.ACTION_DOWN) {
                actions.poke();
                actions.playPause();
                v.setPressed(true);
                return true;
            }
            if (e.getActionMasked() == MotionEvent.ACTION_UP
                    || e.getActionMasked()
                    == MotionEvent.ACTION_CANCEL) {
                v.setPressed(false);
                return true;
            }
            return true;
        });
        r.playPause.setOnClickListener(v -> {
            actions.poke();
            actions.playPause();
        });
        LinearLayout.LayoutParams ppLp =
                new LinearLayout.LayoutParams(
                        dp(activity, 72), dp(activity, 72));
        ppLp.leftMargin = dp(activity, 28);
        ppLp.rightMargin = dp(activity, 28);
        transport.addView(r.playPause, ppLp);
        transport.addView(seekButton(activity,
                R.drawable.ic_forward_arrow,
                "Forward 10 seconds",
                p, actions, actions::forward),
                new LinearLayout.LayoutParams(
                        dp(activity, 60), dp(activity, 60)));
        col.addView(transport, trLp);

        // Audio / Subtitles pickers.
        LinearLayout pickers = new LinearLayout(activity);
        pickers.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams pkLp = full();
        pkLp.topMargin = dp(activity, 12);
        pickers.addView(softButton(activity, "Audio", p,
                actions, actions::audio), weight());
        LinearLayout.LayoutParams subLp = weight();
        subLp.leftMargin = dp(activity, 12);
        pickers.addView(softButton(activity, "Subtitles", p,
                actions, actions::subtitles), subLp);
        col.addView(pickers, pkLp);

        // Stop / Disconnect (play on this phone).
        LinearLayout actionsRow = new LinearLayout(activity);
        actionsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams acLp = full();
        acLp.topMargin = dp(activity, 10);
        actionsRow.addView(softButton(activity, "Stop", p,
                actions, actions::stop), weight());
        LinearLayout.LayoutParams dcLp = weight();
        dcLp.leftMargin = dp(activity, 12);
        actionsRow.addView(softButton(activity, "Disconnect", p,
                actions, actions::disconnect), dcLp);
        col.addView(actionsRow, acLp);

        // File / network information (5.4.18): fills the
        // empty lower screen with real values, refreshed
        // every 2s by PlayerCastMode. Rows are label/value
        // lines; unknowns read "—", never invented.
        // Information in a soft surface card (professional,
        // grouped; still fits one screen, no scroll).
        LinearLayout infoCard = new LinearLayout(activity);
        infoCard.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(p.surface);
        cardBg.setCornerRadius(dp(activity, 16));
        cardBg.setStroke(Math.max(1, dp(activity, 1)), p.border);
        infoCard.setBackground(cardBg);
        infoCard.setPadding(dp(activity, 16), dp(activity, 12),
                dp(activity, 16), dp(activity, 12));
        TextView infoTitle = text(activity, "Information", 12,
                p.secondary, true);
        infoTitle.setLetterSpacing(0.08f);
        infoCard.addView(infoTitle, full());
        r.info = text(activity, "", 13, p.text, false);
        r.info.setLineSpacing(dp(activity, 3), 1f);
        LinearLayout.LayoutParams infoLp = full();
        infoLp.topMargin = dp(activity, 6);
        infoCard.addView(r.info, infoLp);
        LinearLayout.LayoutParams cardLp = full();
        cardLp.topMargin = dp(activity, 16);
        col.addView(infoCard, cardLp);

        // Non-scrollable: fits one screen (Neel).
        screen.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // Idle black overlay: tap wakes, playback continues.
        r.dimOverlay = new View(activity);
        r.dimOverlay.setBackgroundColor(0xFF000000);
        r.dimOverlay.setAlpha(0f);
        r.dimOverlay.setVisibility(View.GONE);
        r.dimOverlay.setClickable(true);
        r.dimOverlay.setContentDescription(
                "Casting — tap to show controls");
        r.dimOverlay.setOnClickListener(v -> actions.poke());
        screen.addView(r.dimOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        r.root = screen;
        playerRoot.addView(screen, new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        return r;
    }

    /** Play/pause icon change, animated (Neel, 6.0.0;
     *  live renderer 6.0.2): the ICON fades out, swaps,
     *  fades back in while the button dips and springs —
     *  like the notification's animated state change,
     *  never a static swap. CastLiveState.Renderer decides
     *  WHEN (every displayed-icon change, first render and
     *  external notification changes included; same-icon
     *  re-renders never reach here, so the tick cannot
     *  cancel a running animation). This method only
     *  animates to the target it is given.
     *
     *  One animator per button, owned here: a new target
     *  cancels the previous animator with its listeners
     *  removed first, so a stale animator's end can never
     *  swap the icon back to an old state (6.0.1 kept no
     *  animator reference and gated on a shown-icon map,
     *  so an overwritten icon could never heal). Both
     *  icons are preloaded per button at build, so the
     *  first change animates exactly like later ones. */
    private static final class PpAnim {
        android.graphics.drawable.Drawable play, pause;
        android.animation.ValueAnimator animator;
        boolean swapped;
    }

    private static final java.util.Map<ImageButton, PpAnim>
            ppAnims = new java.util.WeakHashMap<>();

    private static PpAnim ppAnim(ImageButton b) {
        PpAnim a = ppAnims.get(b);
        if (a == null) {
            a = new PpAnim();
            a.play = androidx.core.content.ContextCompat
                    .getDrawable(b.getContext(),
                            R.drawable.ic_play);
            a.pause = androidx.core.content.ContextCompat
                    .getDrawable(b.getContext(),
                            R.drawable.ic_pause);
            if (a.play != null) a.play = a.play.mutate();
            if (a.pause != null) a.pause = a.pause.mutate();
            ppAnims.put(b, a);
        }
        return a;
    }

    /** Seamlessly circular play/pause (6.0.4): the
     *  button draws its own anti-aliased accent disc and
     *  clips EVERY layer (disc, icon, ripple, focus
     *  highlight) to a circle inside draw() itself.
     *  Layered oval backgrounds + outline clip still
     *  rasterised a faint square edge at the zoomed-out
     *  (scale 0.82) animation state on device, so no
     *  background drawable, no outline clip, no shadow:
     *  one canvas circle clip is the only shape. The
     *  press ripple is a foreground oval-masked ripple,
     *  itself inside the same circle clip. Parents set
     *  clipChildren=false so the spring overshoot past
     *  scale 1 is never flat-cut by the transport row. */
    private static final class CirclePlayPauseButton
            extends ImageButton {
        private final android.graphics.Paint discPaint =
                new android.graphics.Paint(
                        android.graphics.Paint
                                .ANTI_ALIAS_FLAG);
        private final android.graphics.Path circle =
                new android.graphics.Path();

        CirclePlayPauseButton(android.content.Context c) {
            super(c);
        }

        void setDiscColor(int color) {
            discPaint.setColor(color);
            invalidate();
        }

        @Override protected void onSizeChanged(
                int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            circle.reset();
            float r = Math.min(w, h) / 2f;
            circle.addCircle(w / 2f, h / 2f, r,
                    android.graphics.Path.Direction.CW);
        }

        @Override public void draw(
                android.graphics.Canvas canvas) {
            int save = canvas.save();
            canvas.clipPath(circle);
            super.draw(canvas);
            canvas.restoreToCount(save);
        }

        @Override protected void onDraw(
                android.graphics.Canvas canvas) {
            float r = Math.min(getWidth(), getHeight())
                    / 2f;
            // Inset half a pixel so the anti-aliased rim
            // blends into the page instead of a hard edge.
            canvas.drawCircle(getWidth() / 2f,
                    getHeight() / 2f, r - 0.5f, discPaint);
            super.onDraw(canvas);
        }
    }

    private static void styleCircularPlayPause(
            ImageButton b, ModuleHost.Palette p) {
        if (b instanceof CirclePlayPauseButton)
            ((CirclePlayPauseButton) b)
                    .setDiscColor(p.accent);
        b.setBackground(null);
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(0xFFFFFFFF);
        int ripple = (p.onAccent & 0x00FFFFFF) | 0x33000000;
        b.setForeground(new android.graphics.drawable
                .RippleDrawable(
                        android.content.res.ColorStateList
                                .valueOf(ripple),
                        null, mask));
        b.setOutlineProvider(null);
        b.setClipToOutline(false);
        b.setElevation(0f);
        b.setStateListAnimator(null);
        if (android.os.Build.VERSION.SDK_INT >= 26)
            b.setDefaultFocusHighlightEnabled(false);
    }

    /** Preload both icons + warm animator classes at
     *  build; the button is built showing the pause icon,
     *  so show the preloaded pause drawable from the
     *  start — first swap then decodes nothing. */
    static void warmPlayPause(ImageButton b) {
        PpAnim a = ppAnim(b);
        b.setImageAlpha(255);
        b.setScaleX(1f); b.setScaleY(1f);
        if (a.pause != null) b.setImageDrawable(a.pause);
        android.animation.ValueAnimator.ofFloat(0f, 1f)
                .cancel();
    }

    static void animatePlayPause(ImageButton b, boolean playing,
                                 boolean animate) {
        PpAnim a = ppAnim(b);
        // Latest target wins: kill any running animator
        // without letting its end listener swap the icon.
        if (a.animator != null) {
            a.animator.removeAllUpdateListeners();
            a.animator.removeAllListeners();
            a.animator.cancel();
            a.animator = null;
        }
        b.animate().cancel();
        android.graphics.drawable.Drawable target =
                playing ? a.pause : a.play;
        if (!animate) {
            b.setScaleX(1f); b.setScaleY(1f); b.setAlpha(1f);
            b.setImageAlpha(255);
            b.setImageDrawable(target);
            return;
        }
        final int startAlpha = b.getImageAlpha();
        final float startScale = b.getScaleX();
        a.swapped = false;
        android.animation.ValueAnimator anim =
                android.animation.ValueAnimator
                        .ofFloat(0f, 1f);
        anim.setDuration(320);
        anim.setInterpolator(
                new android.view.animation.LinearInterpolator());
        android.view.animation.OvershootInterpolator spring =
                new android.view.animation
                        .OvershootInterpolator(2.2f);
        anim.addUpdateListener(v -> {
            float t = (Float) v.getAnimatedValue();
            if (t < 0.34f) {
                float f = t / 0.34f;
                b.setImageAlpha(Math.round(
                        startAlpha * (1f - f)));
                float scale = startScale
                        + (0.82f - startScale) * f;
                b.setScaleX(scale); b.setScaleY(scale);
            } else {
                if (!a.swapped) {
                    a.swapped = true;
                    b.setImageDrawable(target);
                }
                float f = (t - 0.34f) / 0.66f;
                b.setImageAlpha(Math.round(255f * f));
                float scale = 0.82f + 0.18f
                        * spring.getInterpolation(f);
                b.setScaleX(scale); b.setScaleY(scale);
            }
        });
        anim.addListener(new android.animation
                .AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(
                    android.animation.Animator x) {
                // Only the live animator may settle the
                // icon; a superseded one was listener-
                // stripped before cancel and never lands
                // here.
                if (a.animator != anim) return;
                a.animator = null;
                b.setImageDrawable(target);
                b.setImageAlpha(255);
                b.setScaleX(1f); b.setScaleY(1f);
            }
        });
        a.animator = anim;
        anim.start();
    }

    /** Transparent seamless bars over cast background. */
    static void seamlessBars(Activity activity,
                             ModuleHost.Palette p) {
        try {
            android.view.Window w = activity.getWindow();
            w.clearFlags(android.view.WindowManager
                    .LayoutParams.FLAG_FULLSCREEN);
            w.addFlags(android.view.WindowManager.LayoutParams
                    .FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            androidx.core.view.WindowCompat
                    .setDecorFitsSystemWindows(w, false);
            w.setStatusBarColor(
                    android.graphics.Color.TRANSPARENT);
            w.setNavigationBarColor(
                    android.graphics.Color.TRANSPARENT);
            if (android.os.Build.VERSION.SDK_INT
                    >= android.os.Build.VERSION_CODES.Q)
                w.setNavigationBarContrastEnforced(false);
            int bg = p.background;
            double lum = (0.299
                    * android.graphics.Color.red(bg)
                    + 0.587 * android.graphics.Color.green(bg)
                    + 0.114 * android.graphics.Color.blue(bg))
                    / 255.0;
            androidx.core.view.WindowInsetsControllerCompat c =
                    androidx.core.view.WindowCompat
                            .getInsetsController(w,
                                    w.getDecorView());
            c.setAppearanceLightStatusBars(lum > 0.5);
            c.setAppearanceLightNavigationBars(lum > 0.5);
            c.show(androidx.core.view.WindowInsetsCompat
                    .Type.systemBars());
        } catch (Exception ignored) {}
    }

    /** 10s seek button like the local player (replay arrow
     *  + "10"), tap = one 10s step, hold = continuous
     *  10s steps every 450ms until release (Neel). */
    private static FrameLayout seekButton(Activity a, int res,
            String desc, ModuleHost.Palette p, Actions actions,
            Runnable run) {
        FrameLayout box = new FrameLayout(a);
        box.setBackgroundResource(R.drawable.ripple_oval);
        box.setContentDescription(desc);
        box.setClickable(true);
        box.setFocusable(true);
        ImageView icon = new ImageView(a);
        icon.setImageResource(res);
        icon.setColorFilter(p.text);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(
                dp(a, 44), dp(a, 44));
        ilp.gravity = Gravity.CENTER;
        box.addView(icon, ilp);
        TextView num = text(a, "10", 11, p.text, true);
        num.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.gravity = Gravity.CENTER;
        nlp.topMargin = dp(a, 3);
        box.addView(num, nlp);
        Handler handler = new Handler(Looper.getMainLooper());
        boolean[] holding = {false};
        Runnable repeat = new Runnable() {
            @Override public void run() {
                if (!holding[0]) return;
                actions.poke();
                run.run();
                handler.postDelayed(this, 450L);
            }
        };
        box.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    holding[0] = true;
                    actions.poke();
                    run.run();
                    handler.removeCallbacks(repeat);
                    handler.postDelayed(repeat, 550L);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    holding[0] = false;
                    handler.removeCallbacks(repeat);
                    return true;
                default:
                    return true;
            }
        });
        return box;
    }

    private static int dp(Activity a, int v) {
        return Math.round(v * a.getResources()
                .getDisplayMetrics().density);
    }

    private static LinearLayout.LayoutParams full() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    private static TextView text(Activity a, String value,
            int sp, int color, boolean bold) {
        TextView t = new TextView(a);
        t.setText(value);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private static TextView softButton(Activity a, String label,
            ModuleHost.Palette p, Actions actions, Runnable run) {
        TextView t = text(a, label, 15, p.text, true);
        t.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x00000000);
        bg.setCornerRadius(dp(a, 999));
        bg.setStroke(Math.max(1, dp(a, 1)), p.border);
        t.setBackground(bg);
        t.setPadding(dp(a, 16), dp(a, 12), dp(a, 16), dp(a, 12));
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(v -> {
            actions.poke();
            run.run();
        });
        return t;
    }

    private static ImageButton iconButton(Activity a, int res,
            String desc, int tint, Actions actions, Runnable run) {
        ImageButton b = new ImageButton(a);
        b.setImageResource(res);
        b.setColorFilter(tint);
        b.setBackgroundResource(R.drawable.ripple_oval);
        b.setContentDescription(desc);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setPadding(dp(a, 12), dp(a, 12), dp(a, 12), dp(a, 12));
        b.setOnClickListener(v -> {
            actions.poke();
            run.run();
        });
        return b;
    }
}
