package neel.nex.player;

import android.content.Intent;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Home — 4.1 redesign (docs/DESIGN_SPEC.md §4.4).
 *
 * Sections, top to bottom:
 *  - Header: Refresh (rescans videos) and Search (opens All videos).
 *    4.1.4: with the Videos tab hidden in Settings, Search (and the
 *    Recently added "All videos" link) hide too and Refresh glides
 *    into Search's place; re-enabling glides everything back.
 *  - Continue watching: the most recently played part-watched video
 *    (HistoryStore.latestInProgress). Tapping it opens the video's
 *    folder and plays it there (BrowserActivity.EXTRA_PLAY_URI), so
 *    subtitles, track memory and Up next all behave as usual.
 *  - Favorite: the first two pinned folders as equal cards; "See all"
 *    (and the heading) open the full picker when there are more.
 *  - Browsing: Internal memory, Local Network, USB storage (dimmed
 *    "Not connected" with no drive) and Add server, two columns.
 *  - Recently added: the three newest videos on this phone (the same
 *    MediaStore index All videos uses) + an "All videos" link.
 *  - Bottom tab bar, Home active. Settings and About live under the
 *    Settings tab now.
 * Sections with nothing to show are hidden.
 */
/** Chunk of HomeActivity — split for size only; behavior identical to the
 *  original single file. See HomeActivity for the assembled class. */
abstract class HomeContinueChunk extends HomeOpenChunk {
    protected List<Object[]> continueCandidates() {
        if (!prefs.historyEnabled()) return new ArrayList<>();
        String raw = prefs.historyJson() + "|" + prefs.hiddenFoldersPrivate();
        if (raw.equals(candidatesRaw) && candidatesCache != null) {
            return candidatesCache;
        }
        // 4.1.1: the in-progress rule lives in HistoryStore alone
        // (video-only, finish tail, newest first) — no second copy
        // of it here to drift out of sync.
        List<Object[]> out = history.inProgressVideos();
        candidatesRaw = raw;
        candidatesCache = out;
        return out;
    }

    protected void loadContinue() {
        View section = findViewById(R.id.sectionContinue);
        Object[] chosen = null;
        for (Object[] e : continueCandidates()) {
            String uri = (String) e[0];
            if (uri.startsWith("smb://")) {
                long[] cached = smbExistsCache.get(uri);
                // Known-dead (checked, not there): fall through to
                // the next in-progress video instead of hiding all.
                if (cached != null && cached[0] == 0) continue;
                chosen = e;
                break;
            }
            // A local file that was deleted or moved away: skip it
            // and offer the next in-progress video, if any.
            if (new File(uri).isFile()) { chosen = e; break; }
        }
        if (chosen == null) {
            shownContinueKey = null;
            section.setVisibility(View.GONE);
            return;
        }
        final String uri = (String) chosen[0];
        long pos = (Long) chosen[1], dur = (Long) chosen[2];
        boolean smb = uri.startsWith("smb://");
        String key = uri + "|" + pos + "|" + dur;
        if (key.equals(shownContinueKey) && section.getVisibility() == View.VISIBLE) {
            if (smb) checkSmbContinueExists(uri);
            return; // already showing exactly this — no thumb reload
        }
        shownContinueKey = key;
        section.setVisibility(View.VISIBLE);
        MediaItem item = new MediaItem(lastSegment(uri), uri, false, smb, 0);
        String name = item.displayName();
        long leftMin = Math.max(1, (dur - pos) / 60000);
        String left = getString(R.string.home_min_left, (int) leftMin);
        ((TextView) findViewById(R.id.continueName)).setText(name);
        ((TextView) findViewById(R.id.continueSub)).setText(
                lastSegment(parentOf(uri)) + " \u00B7 " + left);
        ((ProgressBar) findViewById(R.id.continueProgress))
                .setProgress((int) Math.max(1, Math.min(100, pos * 100 / dur)));
        findViewById(R.id.continueFrame).setClipToOutline(true);
        // M3: automatic credential use only on the network where
        // the user last connected to this server. Elsewhere (or
        // identity unknown) the card shows with a placeholder and
        // no login is sent until the user taps it.
        boolean trusted = smb && SecUtil.trustedForAutoAuth(
                this, SmbClient.hostOf(uri));
        String[] creds = trusted ? prefs.credsFor(SmbClient.hostOf(uri)) : null;
        // 🎬 placeholder like the browser rows (the layout has no
        // emoji view and res/ is not ours to edit, so it is an
        // overlay under the play button, as in DetailsActivity).
        thumbs.load(item, (ImageView) findViewById(R.id.continueThumb),
                creds == null ? "" : creds[0], creds == null ? "" : creds[1],
                null, homeEmoji((android.widget.FrameLayout) findViewById(R.id.continueFrame), 36f));
        View card = findViewById(R.id.cardContinue);
        card.setContentDescription(getString(R.string.home_continue_desc,
                getString(R.string.home_continue), name, left));
        card.setOnClickListener(v -> openAndPlay(uri));
        if (smb) checkSmbContinueExists(uri);
    }

    /** SMB sanity check for Continue watching: off the UI thread,
     *  cached (5 min for a definite answer, 1 min for a failure),
     *  one check in flight per URI. The card shows optimistically;
     *  only a definite "not there" removes it (and falls back to
     *  the next candidate) — a server that is merely off or slow
     *  must not make the section vanish. */
    protected void checkSmbContinueExists(final String uri) {
        long[] cached = smbExistsCache.get(uri);
        if (cached != null) {
            long ttl = cached[0] < 0 ? 60 * 1000L : 5 * 60 * 1000L;
            if (System.currentTimeMillis() - cached[1] < ttl) return;
        }
        if (!smbChecking.add(uri)) return;
        final boolean trusted = SecUtil.trustedForAutoAuth(
                this, SmbClient.hostOf(uri));
        String[] creds = trusted ? prefs.credsFor(SmbClient.hostOf(uri)) : null;
        final String user = creds == null ? "" : creds[0];
        final String pass = creds == null ? "" : creds[1];
        final String host = SmbClient.hostOf(uri);
        new Thread(new Runnable() {
            @Override public void run() {
                long result = -1;
                try {
                    if (trusted) {
                        result = new SmbClient(HomeContinueChunk.this)
                                .openFile(uri, user, pass).exists() ? 1 : 0;
                    } else {
                        // M3: different/unknown network — TCP-only
                        // probe, no authenticated JCIFS session.
                        // Reachable or not, the card stays (a TCP
                        // failure does not prove the file is gone).
                        SecUtil.tcpProbe(host, 1200);
                        result = -1;
                    }
                } catch (Exception ignored) {
                    result = -1;
                } finally {
                    putSmbExists(uri, result);
                    smbChecking.remove(uri);
                }
                if (result == 0) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            shownContinueKey = null;
                            loadContinue(); // falls back to the next video
                        }
                    });
                }
            }
        }, "nex-continue-check").start();
    }

    // ---- Recently added ---------------------------------------------------------

    /** Last Recently added list, so onResume can re-apply the Settings toggle. */
    protected List<MediaItem> lastRecent;

    protected void showRecent(List<MediaItem> recent) {
        // 4.5.2: a list scanned before the privacy toggle changed
        // must not leak hidden-folder videos on re-apply.
        if (prefs.hiddenFoldersPrivate()) recent = HiddenPaths.filterOut(recent);
        lastRecent = recent;
        boolean enabled = prefs.homeRecentEnabled();
        findViewById(R.id.sectionRecent).setVisibility(
                recent.isEmpty() || !enabled ? View.GONE : View.VISIBLE);
        // 4.1 perf: onResume re-applies the toggle through here —
        // if the same three videos are already built, keep the rows
        // (and their thumbnails) instead of rebuilding every time.
        List<String> uris = new ArrayList<>();
        for (MediaItem it : recent) uris.add(it.uri);
        if (uris.equals(shownRecentUris) && enabled == shownRecentEnabled) return;
        shownRecentUris = uris;
        shownRecentEnabled = enabled;
        LinearLayout list = findViewById(R.id.recentList);
        list.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (final MediaItem it : recent) {
            View row = inflater.inflate(R.layout.item_home_recent, list, false);
            String name = it.displayName();
            ((TextView) row.findViewById(R.id.recentName)).setText(name);
            StringBuilder sub = new StringBuilder(lastSegment(parentOf(it.uri)));
            long dur = history.durationMs(it.uri);
            if (dur > 0) sub.append(" \u00B7 ").append(durationLabel(dur));
            ((TextView) row.findViewById(R.id.recentSub)).setText(sub);
            final TextView res = row.findViewById(R.id.recentRes);
            ImageView thumb = row.findViewById(R.id.recentThumb);
            android.widget.FrameLayout frame = row.findViewById(R.id.recentFrame);
            frame.setClipToOutline(true);
            showRes(res, it.uri);
            // Badge from the load's own completion (frame or known
            // resolution), not a blind 1500 ms guess; 🎬 placeholder
            // like the browser rows until a frame lands.
            thumbs.load(it, thumb, "", "", () -> showRes(res, it.uri),
                    homeEmoji(frame, 24f));
            row.setContentDescription(name + ", " + sub);
            row.setOnClickListener(v -> openAndPlay(it.uri));
            list.addView(row);
        }
    }

    /** 🎬 overlay for a Home thumb frame (above the thumb, below
     *  the play button / resolution badge), created once per
     *  frame and reused on later loads. */
    protected TextView homeEmoji(android.widget.FrameLayout frame, float sp) {
        Object tag = frame.getTag();
        if (tag instanceof TextView) return (TextView) tag;
        TextView emoji = new TextView(this);
        emoji.setText("\uD83C\uDFAC"); // 🎬
        emoji.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp);
        emoji.setGravity(android.view.Gravity.CENTER);
        emoji.setIncludeFontPadding(false);
        emoji.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        frame.addView(emoji, 1, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        frame.setTag(emoji);
        return emoji;
    }

    protected void showRes(TextView res, String uri) {
        String r = thumbs.resolutionFor(uri);
        if (r != null && !r.isEmpty()) {
            res.setText(r);
            res.setVisibility(View.VISIBLE);
        }
    }

    /** "52 min" / "2 h 46 min". */
    protected String durationLabel(long ms) {
        long min = Math.max(1, ms / 60000);
        if (min < 60) return getString(R.string.row_minutes, (int) min);
        return getString(R.string.row_hours_minutes, (int) (min / 60), (int) (min % 60));
    }

    // ---- Opening a video from Home ----------------------------------------------

    /** Parent folder: a path locally; for SMB, the URI with its trailing "/". */
    protected static String parentOf(String uri) {
        boolean smb = uri.startsWith("smb://");
        String u = uri.endsWith("/") ? uri.substring(0, uri.length() - 1) : uri;
        int i = u.lastIndexOf('/');
        if (i <= 0) return u;
        return smb ? u.substring(0, i + 1) : u.substring(0, i);
    }

    /** Last path segment, percent-decoded for SMB URIs. */
    protected static String lastSegment(String uri) {
        String u = uri.endsWith("/") ? uri.substring(0, uri.length() - 1) : uri;
        String seg = u.substring(u.lastIndexOf('/') + 1);
        if (uri.startsWith("smb://")) {
            try {
                seg = java.net.URLDecoder.decode(seg.replace("+", "%2B"), "UTF-8");
            } catch (Exception ignored) {}
        }
        return seg;
    }

    /** Open the video's folder and play it there, so its subtitles,
     *  track memory, resume prompt and Up next work as usual. */
    protected void openAndPlay(String uri) {
        // User-initiated: this network becomes the trusted one
        // for automatic Continue checks of this server.
        if (uri.startsWith("smb://")) {
            SecUtil.recordNetworkIdentity(this, SmbClient.hostOf(uri));
        }
        String folder = parentOf(uri);
        Intent i = new Intent(this, BrowserActivity.class);
        if (uri.startsWith("smb://")) {
            i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_SMB);
            String[] creds = prefs.credsFor(SmbClient.hostOf(uri));
            if (creds != null) {
                i.putExtra(BrowserActivity.EXTRA_SMB_USER, creds[0]);
                i.putExtra(BrowserActivity.EXTRA_SMB_PASS, creds[1]);
            }
        } else {
            i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_INTERNAL);
        }
        i.putExtra(BrowserActivity.EXTRA_URI, folder);
        i.putExtra(BrowserActivity.EXTRA_TITLE, lastSegment(folder));
        i.putExtra(BrowserActivity.EXTRA_PLAY_URI, uri);
        startActivity(i);
    }
}
