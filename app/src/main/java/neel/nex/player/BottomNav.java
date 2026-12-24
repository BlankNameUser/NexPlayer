package neel.nex.player;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.ImageViewCompat;

import java.io.File;

/**
 * Bottom nav — Home, Videos (All videos), Network (Local
 * Network) and Settings. Shared by Home, Settings and the two
 * top-level Browser screens. Tabs are siblings: switching from one
 * non-Home tab to another replaces it, so Back always returns Home
 * instead of walking every tab visited.
 *
 * The bar is one straight, solid, compact pill (JellyNavView)
 * sitting low in its own area at the bottom of the layout flow.
 * Because tab switches launch a new activity with no window
 * transition, the indicator's jelly slide is handed over: go()
 * remembers the exact position it left (static + intent extras
 * with a timestamp), and the next screen's attach() animates the
 * indicator from there — the pill sits in the same place on every
 * tab screen, so the slide reads as one continuous motion in both
 * directions. (4.1.2 asymmetry: a fresh destination's nav has
 * width 0 in onCreate and the slide was discarded, so Home ->
 * other jumped while other -> retained Home slid; JellyNavView
 * now holds the slide until first layout.) The page content
 * cross-fades/slides in attach() instead of a window transition,
 * so the pill itself never fades or moves between screens.
 *
 * 4.1.4: the Videos tab can be hidden from Settings (Prefs,
 * default shown). Logical tab ids never change — HOME/VIDEOS/
 * NETWORK/SETTINGS are what every caller (Browser included) passes
 * to attach() and receives from drag/click — only the Videos cell's
 * layout weight animates 1 <-> 0 in JellyNavView, so Network and
 * Settings glide to their 3-tab slots and back with no jump, and a
 * nav recreated on another screen is placed at the settled weight
 * (or continues an in-flight toggle) before its first frame.
 * Hiding also hides Home's search button (HomeActivity), which
 * opens All videos. A screen that still asks for VIDEOS while it
 * is hidden is sent Home instead of being stranded on a tab that
 * no longer exists.
 *
 * attach() also makes the host edge-to-edge: transparent system bars
 * over the page background (no colour-mismatch band around the
 * pill), the page content padded below the status bar/cutout, and
 * the pill resting a small margin above the gesture area (and
 * above the keyboard when it is open).
 */
public final class BottomNav {
    public static final int HOME = 0, VIDEOS = 1, NETWORK = 2, MODULES = 3, SETTINGS = 4;
    private static final int[] IDS = {R.id.navHome, R.id.navVideos, R.id.navNetwork, R.id.navModules, R.id.navSettings};
    private static final int[] ICONS = {R.id.navHomeIcon, R.id.navVideosIcon, R.id.navNetworkIcon, R.id.navModulesIcon, R.id.navSettingsIcon};
    private static final int[] LABELS = {R.id.navHomeLabel, R.id.navVideosLabel, R.id.navNetworkLabel, R.id.navModulesLabel, R.id.navSettingsLabel};
    /** Host tab icons, restored when no theme fills the slot. */
    private static final int[] DEFAULT_ICONS = {R.drawable.ic_home, R.drawable.ic_movie, R.drawable.ic_server, R.drawable.ic_grid, R.drawable.ic_tune};

    /** Resting geometry of the bar container, dp — must match
     *  view_bottom_nav.xml. Insets are always applied on top of
     *  these constants, never on top of the view's current padding,
     *  so repeated attach() calls (Home re-attaches on every resume)
     *  are idempotent and can never accumulate insets and lift the
     *  pill. The 6dp bottom is the small margin kept between the
     *  pill and the gesture bar (or the keyboard when it is open). */
    private static final float BAR_SIDE_DP = 12f;
    private static final float BAR_TOP_DP = 6f;
    private static final float BAR_BOTTOM_DP = 6f;

    /** Intent extras carrying the hand-over (survives the static
     *  being lost; the timestamp makes a stale/recreated intent
     *  inert, and attach() removes them once consumed). */
    private static final String EXTRA_NAV_FROM = "nex_nav_from";
    private static final String EXTRA_NAV_AT = "nex_nav_at";
    private static final String EXTRA_NAV_VEL = "nex_nav_vel";
    private static final long HANDOVER_FRESH_MS = 3000L;

    /** Position (tab units) the indicator should slide from on the
     *  next attach(), and when it was left. NaN = no hand-over. The
     *  static covers returning to the retained Home activity, whose
     *  intent is not redelivered (CLEAR_TOP | SINGLE_TOP). */
    private static float pendingFromPos = Float.NaN;
    private static float pendingFromVel = 0f;
    private static long pendingAt = 0L;
    /** Double-tap / double-navigation guard. */
    private static long lastGoAt = 0L;
    private static int lastGoTo = -1;
    /** Last tab actually shown selected, for the Back-return slide:
     *  Back has no go() hand-over, so without this the indicator
     *  teleported (Settings -> Back -> Home). attach() falls back
     *  to sliding from here when no fresh hand-over exists. */
    private static int lastShownTab = -1;
    /** 4.1.4 Videos show/hide toggle in flight, so a nav recreated
     *  on the next screen mid-toggle continues from the exact
     *  weight the previous screen had reached, not from settled. */
    private static final long TOGGLE_MS = 340L;
    // Per hideable tab (VIDEOS / MODULES), so both can be mid-glide
    // at once and each screen continues each from its own weight.
    private static final long[] toggleStartAt = new long[5];
    private static final float[] toggleFromWeight = {1f, 1f, 1f, 0f, 1f};
    private static final boolean[] toggleTargetShown =
            {true, true, true, false, true};

    /** True while the bar is hidden inside a module page, so the
     *  Modules screen can slide it back in on return. */
    private static boolean barHiddenForModule = false;

    private BottomNav() {}

    /** Instant hide for entering a module page (ghost fix):
     *  slide+fade drew the bar over the module screen during
     *  transitions, so the bar is simply GONE, settled. */
    public static void hideBarAnimated(Activity a) {
        final View bar = a.findViewById(R.id.bottomNav);
        if (bar == null) return;
        barHiddenForModule = true;
        bar.setClickable(false);
        bar.animate().cancel();
        bar.clearAnimation();
        bar.setAlpha(1f);
        bar.setTranslationY(0f);
        bar.setVisibility(View.GONE);
    }

    /** Module-page attach (5.4.9 ghost fix): edge-to-edge
     *  insets + instant GONE ONLY. Deliberately skips
     *  everything attach() does that can ghost over the
     *  module UI or disturb nav state: no animateContentIn
     *  (content fade/slide under a hidden bar), no
     *  lastShownTab update (the Modules tab stays the last
     *  shown), no stranded-tab go() hop, no handover
     *  consumption, no item wiring for a bar nobody sees.
     *  The Modules screen's attach()+showBarAnimated() on
     *  return restores the settled bar. */
    public static void attachHidden(Activity a) {
        final View bar = a.findViewById(R.id.bottomNav);
        if (bar == null) return;
        barHiddenForModule = true;
        bar.setClickable(false);
        bar.animate().cancel();
        bar.clearAnimation();
        bar.setAlpha(1f);
        bar.setTranslationY(0f);
        bar.setVisibility(View.GONE);
        applyEdgeToEdge(a, bar);
    }

    /** Show the bar again after returning from a module
     *  page: INSTANT and settled (5.4.9 ghost fix — the old
     *  slide/fade-in drew the bar over the returning screen
     *  while the module UI was still leaving: old + new
     *  double-draw). No-op when it was not hidden. */
    public static void showBarAnimated(Activity a) {
        final View bar = a.findViewById(R.id.bottomNav);
        if (bar == null || !barHiddenForModule) return;
        barHiddenForModule = false;
        bar.animate().cancel();
        bar.clearAnimation();
        bar.setAlpha(1f);
        bar.setTranslationY(0f);
        bar.setVisibility(View.VISIBLE);
        bar.setClickable(true);
    }

    /** 4.1.4: is the Videos tab shown? (Prefs, default true.) */
    public static boolean videosTabShown(Context ctx) {
        return new Prefs(ctx).videosTabShown();
    }

    /** Modules tab shown? (Prefs, default false.) */
    public static boolean modulesTabShown(Context ctx) {
        return new Prefs(ctx).modulesTabShown();
    }

    static boolean tabShown(Context ctx, int tab) {
        if (tab == VIDEOS) return videosTabShown(ctx);
        if (tab == MODULES) return modulesTabShown(ctx);
        return true;
    }

    /** Settings toggles. Persist the choice and animate the cell
     *  in/out of {@code a}'s nav (siblings glide to their new
     *  slots, widths redistribute by weight, the indicator stays
     *  under the active tab); every other screen picks the settled
     *  state up in attach(). Videos and Modules are independent:
     *  all four on/off combinations lay out by the same weights. */
    public static void setVideosTabShown(Activity a, boolean shown) {
        new Prefs(a).setVideosTabShown(shown);
        animateTabToggle(a, VIDEOS, shown);
    }

    public static void setModulesTabShown(Activity a, boolean shown) {
        new Prefs(a).setModulesTabShown(shown);
        animateTabToggle(a, MODULES, shown);
    }

    private static void animateTabToggle(Activity a, int tab, boolean shown) {
        JellyNavView jelly = a.findViewById(R.id.jellyNav);
        float from = jelly != null ? jelly.tabWeight(tab) : (shown ? 0f : 1f);
        toggleFromWeight[tab] = from;
        toggleTargetShown[tab] = shown;
        toggleStartAt[tab] = System.currentTimeMillis();
        if (jelly != null) {
            jelly.setTabSelectable(tab, shown);
            jelly.animateTabWeight(tab, from, shown ? 1f : 0f, TOGGLE_MS);
        }
        View item = a.findViewById(IDS[tab]);
        if (item != null) applyItemState(a, item, tab, shown, false);
    }

    /** Clickable / focusable / accessibility state of a hideable
     *  cell. Hidden: out of every input path at once, even while
     *  the shrink animation is still running. */
    private static void applyItemState(Activity a, View item, int tab,
                                       boolean shown, boolean selected) {
        item.setClickable(shown);
        item.setFocusable(shown);
        item.setImportantForAccessibility(shown
                ? View.IMPORTANT_FOR_ACCESSIBILITY_YES
                : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        item.setSelected(shown && selected);
        if (!shown) {
            item.setContentDescription(null);
            if (item.hasFocus()) item.clearFocus();
        } else {
            TextView label = a.findViewById(LABELS[tab]);
            if (label != null) {
                item.setContentDescription(selected
                        ? a.getString(R.string.nav_tab_selected, label.getText())
                        : label.getText());
            }
        }
    }

    /** Put a hideable cell at its current weight on this screen:
     *  settled instantly (matching the screen we came from), or
     *  continuing an in-flight toggle from the weight it had
     *  reached when the user switched screens mid-animation. */
    private static void applyTabWeight(JellyNavView jelly, int tab, boolean shown) {
        long elapsed = System.currentTimeMillis() - toggleStartAt[tab];
        if (toggleTargetShown[tab] == shown && elapsed >= 0 && elapsed < TOGGLE_MS) {
            float t = elapsed / (float) TOGGLE_MS;
            float eased = 1f - (float) Math.pow(1f - t, 2.8);
            float target = shown ? 1f : 0f;
            float now = toggleFromWeight[tab]
                    + (target - toggleFromWeight[tab]) * eased;
            jelly.animateTabWeight(tab, now, target, TOGGLE_MS - elapsed);
        } else {
            jelly.setTabWeight(tab, shown ? 1f : 0f);
        }
    }

    /** Wire the bar inside {@code a}'s layout and highlight {@code active}.
     *  Safe to call again (e.g. from onResume) — it re-wires in place.
     *  {@code active} is a logical tab id; if it is VIDEOS while the
     *  Videos tab is hidden, Home is highlighted and the host is
     *  sent Home (see class doc) instead of stranding it. */
    public static void attach(final Activity a, final int active) {
        final View bar = a.findViewById(R.id.bottomNav);
        if (bar == null) return;
        final JellyNavView jelly = a.findViewById(R.id.jellyNav);
        final boolean videosShown = videosTabShown(a);
        final boolean modulesShown = modulesTabShown(a);
        final boolean stranded = (active == VIDEOS && !videosShown)
                || (active == MODULES && !modulesShown);
        final int shownActive = stranded ? HOME : active;
        // Accent ink (not the brighter accent foreground) keeps the
        // active icon/label readable on the soft indicator in every
        // theme — deep coral on Dimm's soft-pink indicator was only
        // ~2.3:1, while its derived accent ink is ~4.6:1.
        int on = Themes.color(a, R.attr.nexAccentInk);
        int off = Themes.color(a, R.attr.nexText2);
        int pill = Themes.color(a, R.attr.nexCard);
        int pillActive = Themes.color(a, R.attr.nexAccentSoft);
        ThemeEngine.Active themed = ThemeEngine.active(a);
        if (themed != null) {
            // Frosted glass pill over the theme wallpaper in blur
            // mode (contrast-guarded alpha), opaque palette pill
            // in solid mode.
            on = themed.palette.focus;
            off = themed.palette.secondary;
            int pillAlpha = ThemeEngine.glassAlpha(themed.palette,
                    themed.blurMode(), themed.blurIntensity, 0x80);
            pill = ThemeEngine.withAlpha(themed.navColor != 0
                    ? themed.navColor : themed.palette.surface, pillAlpha);
            pillActive = ThemeEngine.withAlpha(themed.palette.accentSoft,
                    themed.blurMode() ? 0xB3 : 0xFF);
        }
        if (jelly != null) {
            jelly.setPillColors(pill, pillActive);
            // 4.1.4: Videos cell state before first draw, so this
            // nav matches the previous screen exactly.
            jelly.setTabSelectable(VIDEOS, videosShown);
            applyTabWeight(jelly, VIDEOS, videosShown);
            jelly.setTabSelectable(MODULES, modulesShown);
            applyTabWeight(jelly, MODULES, modulesShown);
        }
        if (jelly != null) {
            // Drag-release on the pill selects the nearest tab.
            // (JellyNavView never reports a hidden tab; `active`
            // stays the real host tab so go() finishes it correctly
            // even on the stranded-Videos safety path.)
            jelly.setOnDragSelectListener(new JellyNavView.OnDragSelectListener() {
                @Override public void onDragSelect(int tab, float fromPos, float fromVel) {
                    if (tab == active) {
                        jelly.setActiveTab(shownActive, fromPos, fromVel);
                    } else {
                        go(a, active, tab, fromPos, fromVel);
                    }
                }
            });
        }
        for (int t = 0; t < IDS.length; t++) {
            final int tab = t;
            View item = a.findViewById(IDS[t]);
            if (item == null) continue;
            int c = t == shownActive ? on : off;
            ImageView icon = a.findViewById(ICONS[t]);
            if (icon != null) {
                // Theme icon slot (5.0.16-test): maker artwork is
                // shown untinted, inactive tabs dimmed; slots the
                // maker left empty (and no-theme) keep/restore the
                // host icon with the normal active/inactive tint.
                if (themed != null && ThemeIcons.apply(icon, themed,
                        ThemeIcons.NAV_SLOTS[t])) {
                    icon.setAlpha(t == shownActive ? 1f : 0.55f);
                } else {
                    if (icon.getTag(R.id.themeIconKey) != null) {
                        icon.setTag(R.id.themeIconKey, null);
                        icon.setImageResource(DEFAULT_ICONS[t]);
                    }
                    icon.setAlpha(1f);
                    ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(c));
                }
            }
            TextView label = a.findViewById(LABELS[t]);
            if (label != null) {
                label.setTextColor(c);
                label.setTypeface(Typeface.create("sans-serif-medium",
                        t == shownActive ? Typeface.BOLD : Typeface.NORMAL));
                item.setContentDescription(t == shownActive
                        ? a.getString(R.string.nav_tab_selected, label.getText())
                        : label.getText());
            }
            item.setSelected(t == shownActive);
            item.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (tab == active) {
                        if (jelly != null) jelly.pressBounce();
                    } else {
                        go(a, active, tab);
                    }
                }
            });
            // setOnClickListener re-enables clickable; a hidden
            // Videos cell must stay out of every input path.
            if (t == VIDEOS || t == MODULES) {
                boolean shown = t == VIDEOS ? videosShown : modulesShown;
                applyItemState(a, item, t, shown, shownActive == t);
                if (shown && label != null) {
                    item.setContentDescription(shownActive == t
                            ? a.getString(R.string.nav_tab_selected, label.getText())
                            : label.getText());
                }
            }
        }
        // 5.1: a module asked for attention (e.g. Updates has one
        // waiting) -> red dot on the Modules tab.
        View modDot = a.findViewById(R.id.navModulesDot);
        if (modDot != null) {
            boolean attention = modulesTabShown(a) && ModuleAttention.anyLoaded(a);
            modDot.setVisibility(attention ? View.VISIBLE : View.GONE);
            View modulesItem = a.findViewById(IDS[MODULES]);
            if (attention && modulesItem != null
                    && modulesItem.getContentDescription() != null) {
                modulesItem.setContentDescription(
                        modulesItem.getContentDescription() + ", "
                                + a.getString(R.string.nav_needs_attention));
            }
        }
        applyEdgeToEdge(a, bar);
        if (jelly != null) {
            float[] handover = consumeHandover(a, shownActive);
            float fromPos = handover[0];
            if (Float.isNaN(fromPos) && !stranded
                    && lastShownTab >= 0 && lastShownTab != shownActive) {
                // No go() hand-over: a Back return (or a recreated
                // nav). Slide from the tab last shown selected
                // instead of teleporting the indicator.
                fromPos = lastShownTab;
            }
            jelly.setActiveTab(shownActive, fromPos, handover[1]);
            if (!Float.isNaN(fromPos) && !stranded) {
                animateContentIn(a, bar, fromPos, shownActive);
            }
        }
        lastShownTab = shownActive;
        if (stranded) {
            // Videos was hidden while this screen was (or became)
            // the Videos tab: land Home, finishing this host, so
            // Back can never return to a hidden tab. Posted so
            // attach() finishes wiring first; go()'s burst guard
            // and isFinishing check keep it to exactly one hop.
            bar.post(new Runnable() {
                @Override public void run() {
                    if (!a.isFinishing()) go(a, active, HOME);
                }
            });
        }
    }

    /** The hand-over position for this attach(), or NaN. Static
     *  first (retained Home), then the intent extras (fresh
     *  destination). Either way it is consumed exactly once, and a
     *  stale one (process death / recreation / Back much later)
     *  never animates and never selects the wrong tab — {@code
     *  active} always comes from the host screen itself. */
    /** @return {fromPos (NaN = none), fromVel tabs/second} */
    private static float[] consumeHandover(Activity a, int active) {
        long now = System.currentTimeMillis();
        float fromPos = Float.NaN;
        float fromVel = 0f;
        if (!Float.isNaN(pendingFromPos) && now - pendingAt < HANDOVER_FRESH_MS) {
            fromPos = pendingFromPos;
            fromVel = pendingFromVel;
        }
        pendingFromPos = Float.NaN;
        pendingFromVel = 0f;
        Intent in = a.getIntent();
        if (in != null && in.hasExtra(EXTRA_NAV_FROM)) {
            float intentFrom = in.getFloatExtra(EXTRA_NAV_FROM, Float.NaN);
            float intentVel = in.getFloatExtra(EXTRA_NAV_VEL, 0f);
            long at = in.getLongExtra(EXTRA_NAV_AT, 0L);
            in.removeExtra(EXTRA_NAV_FROM);
            in.removeExtra(EXTRA_NAV_AT);
            in.removeExtra(EXTRA_NAV_VEL);
            if (Float.isNaN(fromPos) && !Float.isNaN(intentFrom)
                    && now - at < HANDOVER_FRESH_MS) {
                fromPos = intentFrom;
                fromVel = intentVel;
            }
        }
        if (!Float.isNaN(fromPos) && Math.abs(fromPos - active) < 0.001f
                && Math.abs(fromVel) < 0.1f) {
            fromPos = Float.NaN;
            fromVel = 0f;
        }
        return new float[]{fromPos, fromVel};
    }

    /** Page transition at 1x: everything except the pill fades and
     *  slides in from the direction of travel (340 ms, matched to
     *  the indicator slide so content and pill land together on
     *  every tab), while the
     *  pill stays pixel-identical and the indicator jelly-slides.
     *  Set before the first frame of the destination (attach runs
     *  in onCreate / onResume), so there is no flash of the settled
     *  page and no instant jump. */
    private static void animateContentIn(Activity a, View bar, float fromPos, int active) {
        ViewGroup content = a.findViewById(android.R.id.content);
        if (content == null || content.getChildCount() == 0) return;
        View root = content.getChildAt(0);
        if (!(root instanceof ViewGroup)) return;
        float density = a.getResources().getDisplayMetrics().density;
        int dir = active > fromPos ? 1 : -1;
        if (root.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) dir = -dir;
        float startX = dir * 24f * density;
        ViewGroup group = (ViewGroup) root;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == bar || child.getVisibility() != View.VISIBLE) continue;
            child.animate().cancel();
            child.setAlpha(0f);
            child.setTranslationX(startX);
            child.animate().alpha(1f).translationX(0f)
                    .setDuration(340L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                    .start();
        }
    }

    /** Transparent bars + insets: content below the status bar/cutout,
     *  pill above the gesture area / keyboard. The page background
     *  (nexBg on the host root) shows through everywhere else. */
    private static void applyEdgeToEdge(final Activity a, final View bar) {
        Window window = a.getWindow();
        if (window == null) return;
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.setNavigationBarContrastEnforced(false);
        }
        ViewGroup content = a.findViewById(android.R.id.content);
        if (content == null || content.getChildCount() == 0) return;
        final View root = content.getChildAt(0);
        final float density = a.getResources().getDisplayMetrics().density;
        final int side = Math.round(BAR_SIDE_DP * density);
        final int top = Math.round(BAR_TOP_DP * density);
        final int baseBottom = Math.round(BAR_BOTTOM_DP * density);
        ViewCompat.setOnApplyWindowInsetsListener(root,
                new androidx.core.view.OnApplyWindowInsetsListener() {
                    @Override public WindowInsetsCompat onApplyWindowInsets(
                            View v, WindowInsetsCompat insets) {
                        Insets bars = insets.getInsets(
                                WindowInsetsCompat.Type.systemBars());
                        Insets cutout = insets.getInsets(
                                WindowInsetsCompat.Type.displayCutout());
                        Insets ime = insets.getInsets(
                                WindowInsetsCompat.Type.ime());
                        root.setPadding(cutout.left, bars.top, cutout.right, 0);
                        // Pill rests BAR_BOTTOM_DP above whichever is
                        // taller: the gesture/navigation bar, or the
                        // keyboard while it is open. Derived purely
                        // from constants + current insets, so applying
                        // it any number of times gives the same result.
                        int bottom = Math.max(bars.bottom, ime.bottom);
                        bar.setPadding(side, top, side, baseBottom + bottom);
                        return WindowInsetsCompat.CONSUMED;
                    }
                });
        ViewCompat.requestApplyInsets(root);
    }

    static void go(Activity a, int from, int to) {
        go(a, from, to, from);
    }

    static void go(Activity a, int from, int to, float fromPos) {
        go(a, from, to, fromPos, 0f);
    }

    static void go(Activity a, int from, int to, float fromPos, float fromVel) {
        if (from == to || a.isFinishing()) return;
        // 4.1.4: never open the hidden Videos tab (its cell, the
        // Home search button and the All-videos link are all gone;
        // this guards any other caller).
        if (to == VIDEOS && !videosTabShown(a)) return;
        if (to == MODULES && !modulesTabShown(a)) return;
        long now = System.currentTimeMillis();
        // One navigation per tap burst: a double-tap (or a tap
        // racing a drag-release) must not stack two destinations.
        if (to == lastGoTo && now - lastGoAt < 400L) return;
        lastGoAt = now;
        lastGoTo = to;
        Intent i;
        switch (to) {
            case HOME:
                i = new Intent(a, HomeActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                break;
            case VIDEOS:
                i = new Intent(a, BrowserActivity.class);
                i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_ALL_VIDEOS);
                i.putExtra(BrowserActivity.EXTRA_URI, primaryStorageRoot(a));
                i.putExtra(BrowserActivity.EXTRA_TITLE,
                        a.getString(R.string.home_all_videos));
                i.putExtra(BrowserActivity.EXTRA_TAB, VIDEOS);
                break;
            case NETWORK:
                i = new Intent(a, BrowserActivity.class);
                i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_LOCAL);
                i.putExtra(BrowserActivity.EXTRA_TITLE,
                        a.getString(R.string.nav_local_network_title));
                i.putExtra(BrowserActivity.EXTRA_TAB, NETWORK);
                break;
            case MODULES:
                i = new Intent(a, ModulesActivity.class);
                break;
            default:
                i = new Intent(a, SettingsActivity.class);
                break;
        }
        // Hand the jelly slide to the next screen's attach(): static
        // for the retained Home, intent extras for a fresh screen.
        pendingFromPos = fromPos;
        pendingFromVel = fromVel;
        pendingAt = now;
        i.putExtra(EXTRA_NAV_FROM, fromPos);
        i.putExtra(EXTRA_NAV_AT, now);
        i.putExtra(EXTRA_NAV_VEL, fromVel);
        a.startActivity(i);
        // No window transition between tabs — a window fade would
        // fade the pill too. The indicator slide + the content
        // fade/slide in attach() are the transition, and the pill
        // must not move or ghost between screens.
        a.overridePendingTransition(0, 0);
        if (from != HOME) a.finish();
    }

    /**
     * Primary shared-storage root for All Videos, without the
     * deprecated Environment.getExternalStorageDirectory() on modern
     * Android: StorageManager's primary volume directory (API 30+),
     * falling back to the deprecated call only below API 30 where
     * there is no replacement. Same path either way, so Browser's
     * containment checks see exactly what they saw before.
     */
    static String primaryStorageRoot(Context ctx) {
        if (ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                StorageManager sm = (StorageManager)
                        ctx.getSystemService(Context.STORAGE_SERVICE);
                if (sm != null) {
                    StorageVolume primary = sm.getPrimaryStorageVolume();
                    File dir = primary == null ? null : primary.getDirectory();
                    if (dir != null) return dir.getAbsolutePath();
                }
            } catch (Exception ignored) {
                // Fall through to the legacy path below.
            }
        }
        return Environment.getExternalStorageDirectory().getAbsolutePath();
    }
}
