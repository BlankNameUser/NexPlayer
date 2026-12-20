package neel.nex.player;

import android.content.BroadcastReceiver;
import android.widget.Button;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * Folder browser — internal storage, Local Network (SMB servers/shares) and
 * SMB shares. List + grid views, local thumbnails, next-episode
 * auto-highlight, pin-to-home favourites. v8: the blurred glimpse header
 * is DELETED (it was a 140dp band that showed a black cached frame —
 * "why does it exist?" — it served no purpose the list itself does not).
 */
/** Chunk of BrowserActivity — split for size only; behavior identical to the
 *  original single file. See BrowserActivity for the assembled class. */
abstract class BrowserStateChunk extends ThemedActivity {
    protected abstract BrowserActivity selfBrowserActivity();
    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_URI = "uri";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_SMB_USER = "smb_user";
    public static final String EXTRA_SMB_PASS = "smb_pass";
    /** 4.1: set when opened from the bottom tab bar (BottomNav.VIDEOS /
     *  NETWORK) — that root screen then shows the tab bar. */
    public static final String EXTRA_TAB = "tab";
    /** 4.1: ⋮ › Play all — play this folder's next video once listed. */
    public static final String EXTRA_AUTOPLAY = "autoplay";
    /** 4.1: play this video (a credentials-free URI / path) once the
     *  folder has listed — Home's Continue watching / Recently added. */
    public static final String EXTRA_PLAY_URI = "play_uri";
    protected String playUriPending = null;
    protected boolean autoplayPending = false;
    /** v2.4-phone: launch this browser as a DESTINATION picker for
     *  a file copy (EXTRA_PICK_MODE=true). The picker navigates
     *  in-place (no new activities per folder), shows only folders,
     *  and returns the chosen folder via setResult — see
     *  EXTRA_DEST_* below. The caller starts it with
     *  startActivityForResult(REQ_PICK_DEST). */
    public static final String EXTRA_PICK_MODE = "pick_mode";
    /** 4.1 Phase 4: picker header line ("3 items · 6.0 GB") and
     *  whether it is a Move ("Move to…", "Move here"). */
    public static final String EXTRA_PICK_SUMMARY = "pick_summary";
    public static final String EXTRA_PICK_MOVE = "pick_move";
    /** 5.0.14-test module folder picker: local/internal storage
     *  only — no SMB/USB tabs, result is a plain local path in
     *  ModuleHost.EXTRA_PICKED_FOLDER. */
    public static final String EXTRA_PICK_LOCAL_ONLY = "pick_local_only";
    /** v2.4-phone: pick-mode root — the picker opens on the
     *  three-way root (Internal storage / Local Network / USB
     *  storage) instead of a folder. Pass as EXTRA_URI. */
    public static final String PICK_ROOT_URI = "nexplayer://pick-root";
    /** v2.4-phone: result extras of a picked destination folder. */
    public static final String EXTRA_DEST_URI = "dest_uri";
    public static final String EXTRA_DEST_IS_SMB = "dest_is_smb";
    public static final String EXTRA_DEST_USER = "dest_user";
    public static final String EXTRA_DEST_PASS = "dest_pass";
    public static final String EXTRA_DEST_TITLE = "dest_title";
    /** v2.4-phone: request code for the destination picker. */
    static final int REQ_PICK_DEST = 2103;

    public static final int MODE_INTERNAL = 0;
    public static final int MODE_LOCAL = 1;
    public static final int MODE_SMB = 2;
    /** v2.5.8-phone: All Videos — ONE flat list of every video
     *  under internal storage, most recent first, with search.
     *  currentUri is the storage root (the containment check in
     *  FileDeleter and the pin button's entry both read it); the
     *  videos' own folders are used for subtitle memory and
     *  external subtitles instead (see onItemClick /
     *  collectSubtitles). */
    public static final int MODE_ALL_VIDEOS = 3;
    /** 5.3: a network-source module's folder (DLNA), read-only. */
    public static final int MODE_MODULE = 4;
    /** 5.3: with MODE_MODULE, the module that lists the folder. */
    public static final String EXTRA_SOURCE_MODULE = "source_module";
    /** 5.3: with MODE_MODULE, the trail of names to this folder. */
    public static final String EXTRA_MODULE_CRUMB = "module_crumb";

    int mode;
    /** 5.3: MODE_MODULE only: the module that lists this folder. */
    String sourceModuleId;
    /** 5.3: MODE_MODULE only: "Server › Folder › …" shown under the title. */
    String moduleCrumb;

    /** 5.3: the trail for a folder opened from one whose trail is {@code parent}. */
    static String childCrumb(String parent, String name) {
        String n = name == null ? "" : name;
        return parent == null || parent.isEmpty() ? n : parent + " \u203a " + n;
    }
    String currentUri;
    String smbUser = "", smbPass = "";
    /** 4.5.0: DataWipe generation when this screen's SMB login was
     *  obtained. If the host is forgotten while this screen sits in
     *  the back stack, onResume drops the stale login + listing
     *  instead of reloading the old folder with it. */
    protected long credGen = DataWipe.generation();
    /** v1.4: APK tapped while no login was on file for its server —
     *  the sign-in dialog is showing; when it closes, install this
     *  APK with the login just typed instead of reloading the list. */
    MediaItem pendingApkItem = null;
    /** v2.4-phone: pick mode — this activity IS the destination
     *  picker for a copy. Navigation is in-place (see pickStack),
     *  only folders are shown, and the "Copy here" button returns
     *  the current folder as the destination. */
    boolean pickMode = false;
    /** 4.1 Phase 4: picker state — the storage tab shown ("internal",
     *  "usb", "smb:<host>"), Move vs Copy, the header summary, and a
     *  generation counter so a slow free-space read can't overwrite
     *  the one for the folder now shown. */
    protected String pickTab = "internal";
    protected boolean pickMove = false;
    protected boolean pickLocalOnly = false;
    protected String pickSummary = null;
    protected int freeSpaceGen = 0;
    /** v2.4-phone: pick-mode root state — the three-way root
     *  (Internal / Local Network / USB) or the USB volume list.
     *  Both are shown by loadItems() instead of a real listing. */
    boolean pickRoot = false;
    boolean pickUsbList = false;
    /** v2.4-phone: in-place navigation stack for pick mode — one
     *  entry per folder level, so Back walks up instead of
     *  finishing the picker. */
    protected final java.util.ArrayList<PickNav> pickStack = new java.util.ArrayList<>();
    /** v2.4-phone: one pick-mode navigation level. */
    protected static final class PickNav {
        final int mode;
        final String uri;
        final boolean showingShares;
        final String sharesHost;
        final boolean pickRoot;
        final boolean pickUsbList;
        final String title;
        PickNav(int m, String u, boolean s, String h, boolean r, boolean ul, String t) {
            mode = m; uri = u; showingShares = s; sharesHost = h;
            pickRoot = r; pickUsbList = ul; title = t;
        }
    }
    MediaAdapter adapter;
    ThumbnailLoader thumbs; // package-visible: ItemMenu loads sheet thumbnails
    /** 4.1: the ⋮ menu and its actions. */
    ItemMenu itemMenu;
    HistoryStore history;
    SmbClient smb; // H1: built in onCreate with Context (Prefer SMB 1)
    protected ItemSource itemSource;
    SelectionManager selection; // package-visible: SearchFilter prunes through it
    protected SearchFilter searchFilter;
    PlaybackLauncher playback; // package-visible: SelectionManager + SearchFilter reach the return flag / chip through it
    protected RecyclerView listView;
    TextView emptyView;
    boolean showingShares = false;
    /** True while the current share listing is a guest-first attempt —
     *  an auth failure on it means "ask for credentials", not "give up". */
    boolean guestFirstAttempt = false;
    String sharesHost = "";
    /** Only auto-prompt for credentials once per server, so a wrong password cannot loop dialogs. */
    boolean credPromptShown = false;
    /** v2.5.6: same one-shot guard for the share-name dialog — a
     *  failed listing offers it once per attempt, never in a loop. */
    protected boolean sharePromptShown = false;
    /** v11: explicit "Sign in" action on the error screen (fix 1). */
    protected android.widget.Button btnSignIn;
    /** v13: "Details" button — shows the full diagnostics wall in a
     *  dialog (with Copy) instead of dumping it on screen. */
    protected android.widget.Button btnDetails;
    /** v13: full diagnostics text for the last failed listing, shown
     *  only behind the Details button — never on screen by default. */
    protected String lastErrorDetails;
    /** v11: true while a listing is running — progress posts go to the empty view only then. */
    protected boolean loading = false;
    /** 4.1 R4: listing generation — every load / share list / re-sort
     *  bumps it, and a result that finishes after a newer one started
     *  is dropped instead of overwriting the newer listing. */
    protected int listingGen = 0;
    /** 4.1.4: identity of the listing currently shown (mode + URI +
     *  picker/share state). A load for a DIFFERENT listing is a
     *  folder/list open and starts at the top; a reload of the SAME
     *  listing (returning from the player, rename, mark watched…)
     *  keeps the scroll position where the user left it. */
    protected String shownListingKey = null;
    /** 4.1 perf: onCreate already loads; the first onResume right
     *  after it must not start a second (network) listing. */
    protected boolean resumedOnce = false;
    /** Gesture/navigation-bar bottom inset, for the list's bottom
     *  padding on screens with no bottom bar of their own. */
    protected int navBarInset = 0;
    /** v2.0: USB mount/unmount monitor — if the volume this folder
     *  lives on is unplugged, go back Home instead of showing a
     *  dead folder. Registered in onResume, unregistered in onPause. */
    protected BroadcastReceiver usbReceiver;
}
