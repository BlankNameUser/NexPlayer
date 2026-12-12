package neel.nex.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Environment;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.Toast;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Folder browser — internal storage, Local Network (SMB servers/shares) and
 * SMB shares. List + grid views, local thumbnails, next-episode
 * auto-highlight, pin-to-home favourites. v8: the blurred glimpse header
 * is DELETED (it was a 140dp band that showed a black cached frame —
 * "why does it exist?" — it served no purpose the list itself does not).
 */
public class BrowserActivity extends ThemedActivity {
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
    private String playUriPending = null;
    private boolean autoplayPending = false;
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

    int mode;
    String currentUri;
    String smbUser = "", smbPass = "";
    /** 4.5.0: DataWipe generation when this screen's SMB login was
     *  obtained. If the host is forgotten while this screen sits in
     *  the back stack, onResume drops the stale login + listing
     *  instead of reloading the old folder with it. */
    private long credGen = DataWipe.generation();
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
    private String pickTab = "internal";
    private boolean pickMove = false;
    private String pickSummary = null;
    private int freeSpaceGen = 0;
    /** v2.4-phone: pick-mode root state — the three-way root
     *  (Internal / Local Network / USB) or the USB volume list.
     *  Both are shown by loadItems() instead of a real listing. */
    boolean pickRoot = false;
    boolean pickUsbList = false;
    /** v2.4-phone: in-place navigation stack for pick mode — one
     *  entry per folder level, so Back walks up instead of
     *  finishing the picker. */
    private final java.util.ArrayList<PickNav> pickStack = new java.util.ArrayList<>();
    /** v2.4-phone: one pick-mode navigation level. */
    private static final class PickNav {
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
    final SmbClient smb = new SmbClient();
    private ItemSource itemSource;
    SelectionManager selection; // package-visible: SearchFilter prunes through it
    private SearchFilter searchFilter;
    PlaybackLauncher playback; // package-visible: SelectionManager + SearchFilter reach the return flag / chip through it
    private RecyclerView listView;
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
    private boolean sharePromptShown = false;
    /** v11: explicit "Sign in" action on the error screen (fix 1). */
    private android.widget.Button btnSignIn;
    /** v13: "Details" button — shows the full diagnostics wall in a
     *  dialog (with Copy) instead of dumping it on screen. */
    private android.widget.Button btnDetails;
    /** v13: full diagnostics text for the last failed listing, shown
     *  only behind the Details button — never on screen by default. */
    private String lastErrorDetails;
    /** v11: true while a listing is running — progress posts go to the empty view only then. */
    private boolean loading = false;
    /** 4.1 R4: listing generation — every load / share list / re-sort
     *  bumps it, and a result that finishes after a newer one started
     *  is dropped instead of overwriting the newer listing. */
    private int listingGen = 0;
    /** 4.1.4: identity of the listing currently shown (mode + URI +
     *  picker/share state). A load for a DIFFERENT listing is a
     *  folder/list open and starts at the top; a reload of the SAME
     *  listing (returning from the player, rename, mark watched…)
     *  keeps the scroll position where the user left it. */
    private String shownListingKey = null;
    /** 4.1 perf: onCreate already loads; the first onResume right
     *  after it must not start a second (network) listing. */
    private boolean resumedOnce = false;
    /** Gesture/navigation-bar bottom inset, for the list's bottom
     *  padding on screens with no bottom bar of their own. */
    private int navBarInset = 0;
    /** v2.0: USB mount/unmount monitor — if the volume this folder
     *  lives on is unplugged, go back Home instead of showing a
     *  dead folder. Registered in onResume, unregistered in onPause. */
    private BroadcastReceiver usbReceiver;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_browser);
        Intent intent = getIntent();
        mode = intent.getIntExtra(EXTRA_MODE, MODE_INTERNAL);
        autoplayPending = savedInstanceState == null && intent.getBooleanExtra(EXTRA_AUTOPLAY, false);
        playUriPending = savedInstanceState == null ? intent.getStringExtra(EXTRA_PLAY_URI) : null;
        currentUri = intent.getStringExtra(EXTRA_URI);
        String title = intent.getStringExtra(EXTRA_TITLE);
        smbUser = intent.getStringExtra(EXTRA_SMB_USER);
        smbPass = intent.getStringExtra(EXTRA_SMB_PASS);
        if (smbUser == null) smbUser = "";
        if (smbPass == null) smbPass = "";

        ((TextView) findViewById(R.id.tvTitle)).setText(title == null ? "" : title);
        listView = findViewById(R.id.mediaList);
        emptyView = findViewById(R.id.emptyView);

        history = new HistoryStore(this);
        itemSource = new ItemSource(this);
        selection = new SelectionManager(this);
        searchFilter = new SearchFilter(this);
        playback = new PlaybackLauncher(this);
        thumbs = new ThumbnailLoader(this);
        adapter = new MediaAdapter(history, thumbs, new MediaAdapter.Listener() {
            @Override public void onClick(MediaItem item) { playback.onItemClick(item); }
            @Override public void onLongClick(MediaItem item) { onItemLongClick(item); }
            @Override public void onMore(MediaItem item) { itemMenu.show(item); }
            @Override public boolean hasMore(MediaItem item) { return itemMenu.hasMenu(item); }
        });
        itemMenu = new ItemMenu(this);
        adapter.setSmbCreds(smbUser, smbPass);
        listView.setLayoutManager(new LinearLayoutManager(this));
        listView.setAdapter(adapter);
        // 4.1 perf: the list's own size never depends on its rows
        // (it fills the weighted listArea) — say so, so binds never
        // re-measure the whole list. (Was TV-only below.)
        listView.setHasFixedSize(true);
        // 4.1.3: no fading edges / overscroll glow — cards clip
        // cleanly at the list bounds (solid header/sort area above,
        // bottom bar or gesture area below). clipToPadding stays
        // false so the first/last card rests fully clear via the
        // top/bottom padding instead of being half-cut at rest.
        listView.setVerticalFadingEdgeEnabled(false);
        listView.setHorizontalFadingEdgeEnabled(false);
        listView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        listView.setClipToPadding(false);
        applyListInsets();
        // 4.1: 8dp between list rows, 12dp between grid tiles (design §4.5/4.7).
        final int gap8 = Math.round(8 * getResources().getDisplayMetrics().density);
        listView.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override public void getItemOffsets(android.graphics.Rect out, View v,
                                                 RecyclerView parent, RecyclerView.State st) {
                if (pickMode) {
                    out.set(0, 0, 0, 0);
                } else if (parent.getLayoutManager() instanceof GridLayoutManager) {
                    out.set(gap8 * 3 / 8 + 3, 0, gap8 * 3 / 8 + 3, gap8 + gap8 / 2);
                } else {
                    out.set(0, 0, 0, gap8);
                }
            }
        });
        // 4.1: the Videos and Network tabs show the bottom tab bar.
        int tab = intent.getIntExtra(EXTRA_TAB, -1);
        if (tab == BottomNav.VIDEOS || tab == BottomNav.NETWORK) {
            findViewById(R.id.bottomNav).setVisibility(View.VISIBLE);
            BottomNav.attach(this, tab);
        }
        // v1-tv3 (TV only): the list must never animate its rows while
        // the user navigates — the DefaultItemAnimator's change
        // animations (rebinds from the async badge/resolution updates)
        // are what made rows ghost and overlap on TV. No animator, and
        // a fixed size so the list never re-measures mid-navigation.
        if (TvUtil.isTelevision(this)) {
            listView.setItemAnimator(null);
            listView.setHasFixedSize(true);
        }
        // v1-tv3: the "Last played" chip. Tapping it resumes
        // that episode (same path as tapping its row).
        playback.bindLastPlayedChip(findViewById(R.id.lastPlayedChip));
        // 4.1: Sort button (design §4.5) — folders only: not the
        // server list, not All videos (which has filter chips).
        bindSortButton();
        searchFilter.bindChips();
        btnSignIn = findViewById(R.id.btnSignIn);
        if (btnSignIn != null) {
            // v1.0-tv6 (Bug 1): key icon + "SIGN IN" as one centred unit
            // (was drawableStart: icon pinned to the far left edge).
            TvUtil.setKeyIconText(btnSignIn);
            btnSignIn.setVisibility(View.GONE);
            btnSignIn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    // v15: sharesHost is empty when we are inside a
                    // folder (not at a server root) — fall back to the
                    // current folder's host, or the button does nothing.
                    String host = !sharesHost.isEmpty()
                            ? sharesHost : SmbClient.hostOf(currentUri);
                    if (host != null && !host.isEmpty()) askCredentialsForServer(host);
                }
            });
        }
        btnDetails = findViewById(R.id.btnDetails);
        if (btnDetails != null) {
            btnDetails.setVisibility(View.GONE);
            btnDetails.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (lastErrorDetails == null || lastErrorDetails.isEmpty()) return;
                    new AlertDialog.Builder(BrowserActivity.this)
                            .setTitle(R.string.browser_details_title)
                            .setMessage(lastErrorDetails)
                            .setPositiveButton(android.R.string.ok, null)
                            .setNeutralButton(R.string.browser_details_copy,
                                    new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int which) {
                                    ClipboardManager cm = (ClipboardManager)
                                            getSystemService(Context.CLIPBOARD_SERVICE);
                                    if (cm != null) cm.setPrimaryClip(
                                            ClipData.newPlainText(getString(R.string.browser_diagnostics_label),
                                                    lastErrorDetails));
                                    Toast.makeText(BrowserActivity.this,
                                            R.string.browser_details_copied,
                                            Toast.LENGTH_SHORT).show();
                                }
                            })
                            .show();
                }
            });
        }
        // v11 fix 5c: live progress while a listing runs.
        smb.setProgressListener(new SmbClient.ProgressListener() {
            @Override public void onProgress(final String step) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        // v3.4: the screen may have closed while the work ran.
                        if (isFinishing() || isDestroyed()) return;
                        if (loading && emptyView != null) {
                            emptyView.setVisibility(View.VISIBLE);
                            emptyView.setText(step);
                        }
                    }
                });
            }
        });

        findViewById(R.id.btnBack).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                // v2.5-phone: in selection mode Back leaves selection
                // first — it must never close the folder with items
                // still selected.
                if (selection.selectionMode) { selection.exitSelectionMode(); return; }
                // 4.1 Phase 4: in the picker the header button is the
                // design's X — it cancels the copy. System Back still
                // walks up one folder (onBackPressed).
                if (pickMode) { setResult(Activity.RESULT_CANCELED); finish(); return; }
                finish();
            }
        });
        findViewById(R.id.btnViewMode).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleViewMode(); }
        });
        findViewById(R.id.btnPin).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { togglePin(); }
        });
        // v2.5.8-phone: All Videos search. The pin button makes no
        // sense on a flat list (there is no folder to pin), so it
        // is hidden here and the search button takes its place in
        // the header. Tapping search reveals the field; typing
        // filters the list by filename live.
        if (mode == MODE_ALL_VIDEOS) {
            findViewById(R.id.btnPin).setVisibility(View.GONE);
            // 4.1: the search field is always on screen here (design
            // §4.9) — no keyboard until it is tapped.
            findViewById(R.id.searchRow).setVisibility(View.VISIBLE);
            findViewById(R.id.btnSearch).setVisibility(View.VISIBLE);
            findViewById(R.id.btnSearch).setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { searchFilter.toggleSearchRow(); }
            });
            final android.widget.EditText etSearch = findViewById(R.id.etSearch);
            etSearch.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
                @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
                @Override public void afterTextChanged(Editable s) {
                    searchFilter.setQuery(s == null ? "" : s.toString());
                }
            });
            etSearch.setOnEditorActionListener(new TextView.OnEditorActionListener() {
                @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent e) {
                    if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                        searchFilter.hideKeyboard();
                        return true;
                    }
                    return false;
                }
            });
            findViewById(R.id.btnSearchClear).setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { etSearch.setText(""); }
            });
        }
        // v2.5-phone: the multi-select bar — X leaves selection,
        // Select all toggles the whole folder, Delete / Copy act on
        // the whole selection. Hidden unless selection mode is on.
        findViewById(R.id.btnSelClose).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { selection.exitSelectionMode(); }
        });
        findViewById(R.id.btnSelAll).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { selection.toggleSelectAll(); }
        });
        findViewById(R.id.btnSelDelete).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { selection.deleteSelection(); }
        });
        findViewById(R.id.btnSelCopy).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { selection.copySelection(); }
        });
        findViewById(R.id.btnSelMove).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { selection.moveSelection(); }
        });
        findViewById(R.id.btnSelWatched).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { selection.watchedSelection(); }
        });
        // v2.4-phone: pick mode — the destination picker for a copy.
        // No view-mode / pin / Last-played chip here (this is not a
        // media folder); the "Copy here" button returns the current
        // folder as the destination. The root shows the three
        // storages instead of a real listing.
        pickMode = intent.getBooleanExtra(EXTRA_PICK_MODE, false);
        if (pickMode) setupPickMode(intent);
        updatePinButton();
        if (pickMode) updateCopyHereButton();
        load();
    }

    /** v2.4-phone: system Back in pick mode — walk up one folder
     *  level, or cancel the picker at the root. Normal mode keeps
     *  the default (finish). v2.5-phone: in selection mode Back
     *  leaves selection first. */
    @Override public void onBackPressed() {
        if (selection.selectionMode) { selection.exitSelectionMode(); return; }
        if (pickMode) { onPickBack(); return; }
        super.onBackPressed();
    }

    /** v1.4: result of the storage-permission ask from the APK
     *  install flow (Android 8 and below only — Android 10+ needs no
     *  storage permission for its own Downloads file). Granted: the
     *  download continues into the public Downloads folder. Denied:
     *  the download still goes ahead into the app-private Downloads
     *  dir, which needs no permission at all. */
    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                                    int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        ApkInstaller.onStoragePermissionResult(this, requestCode, grantResults);
        // v2.2-phone: a local delete that waited on the storage
        // permission (Android 8 and below only — Android 10+ uses the
        // all-files settings screen, which has no result callback).
        // Granted: carry on with the delete. Denied: the file stays,
        // and the user can long-press again to be asked once more.
        if (requestCode == FileDeleter.REQ_DELETE_STORAGE && selection.pendingDeleteItem != null
                && !selection.pendingDeleteNeedsSignIn) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            final MediaItem item = selection.pendingDeleteItem;
            selection.pendingDeleteItem = null;
            selection.pendingDeleteNeedsSignIn = false;
            if (granted) {
                selection.deleteFileNow(item, false);
            }
        }
        // v2.5-phone: a batch DELETE that waited on the storage
        // permission (Android 8 and below only). Granted: carry on
        // with the batch. Denied: nothing is deleted.
        if (requestCode == FileDeleter.REQ_DELETE_STORAGE && selection.pendingDeleteItems != null
                && !selection.pendingDeleteBatchNeedsSignIn) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            final java.util.List<MediaItem> batch = selection.pendingDeleteItems;
            selection.pendingDeleteItems = null;
            selection.pendingDeleteBatchNeedsSignIn = false;
            if (granted) {
                selection.deleteItemsNow(batch, false);
            }
        }
        // v2.4-phone: a copy that waited on the storage permission
        // (Android 8 and below only — Android 10+ uses the
        // all-files settings screen, which has no result callback).
        // Granted: carry on with the copy. Denied: nothing is
        // copied, and the user can long-press Copy again.
        if (requestCode == FileCopier.REQ_COPY_STORAGE && selection.pendingCopyItem != null
                && !selection.pendingCopyNeedsSignIn) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            final MediaItem item = selection.pendingCopyItem;
            if (granted) {
                selection.copyFileNow(item, true);
            } else {
                selection.pendingCopyItem = null;
            }
        }
        // v2.5-phone: a batch COPY that waited on the storage
        // permission (Android 8 and below only). Granted: carry on
        // with the batch. Denied: nothing is copied.
        if (requestCode == FileCopier.REQ_COPY_STORAGE && selection.pendingCopyItems != null
                && selection.pendingCopyItem == null && !selection.pendingCopyBatchNeedsSignIn) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            if (granted) {
                selection.copyItemsNow(true);
            } else {
                selection.pendingCopyItems = null;
            }
        }
    }

    /** v2.4-phone: the destination picker answered. OK + a folder:
     *  run the copy into it. Cancelled (or no pending copy): forget
     *  the copy — nothing was copied, nothing is pending.
     *  v2.5-phone: one file still takes the v2.4 single-file path
     *  (same conflict dialog, same progress); anything else — one
     *  folder, or several items — takes the batch path. */
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        // 4.1: Details › hero tapped — play / open it the normal way.
        if (requestCode == DetailsActivity.REQ_DETAILS) {
            if (resultCode != Activity.RESULT_OK || data == null) return;
            String uri = data.getStringExtra(DetailsActivity.RESULT_PLAY);
            for (MediaItem it : adapter.getItems()) {
                if (it.uri.equals(uri)) { playback.onItemClick(it); break; }
            }
            return;
        }
        if (requestCode != REQ_PICK_DEST) return;
        if (resultCode != Activity.RESULT_OK || data == null
                || selection.pendingCopyItems == null || selection.pendingCopyItems.isEmpty()) {
            selection.pendingCopyItems = null;
            selection.pendingCopyItem = null;
            return;
        }
        selection.pendingCopyDestUri = data.getStringExtra(EXTRA_DEST_URI);
        selection.pendingCopyDestIsSmb = data.getBooleanExtra(EXTRA_DEST_IS_SMB, false);
        selection.pendingCopyDestUser = data.getStringExtra(EXTRA_DEST_USER);
        selection.pendingCopyDestPass = data.getStringExtra(EXTRA_DEST_PASS);
        selection.pendingCopyDestTitle = data.getStringExtra(EXTRA_DEST_TITLE);
        if (selection.pendingCopyDestUser == null) selection.pendingCopyDestUser = "";
        if (selection.pendingCopyDestPass == null) selection.pendingCopyDestPass = "";
        if (selection.pendingCopyDestTitle == null || selection.pendingCopyDestTitle.isEmpty()) {
            selection.pendingCopyDestTitle = selection.pendingCopyDestUri;
        }
        if (selection.pendingCopyDestUri == null || selection.pendingCopyDestUri.isEmpty()) {
            selection.pendingCopyItems = null;
            selection.pendingCopyItem = null;
            return;
        }
        // 4.1: Move — refuse the folder they're already in, or a
        // folder inside one being moved, before anything is copied.
        String moveProblem = selection.moveDestProblem(selection.pendingCopyDestUri);
        if (moveProblem != null) {
            selection.pendingCopyItems = null;
            selection.pendingIsMove = false;
            new AlertDialog.Builder(this).setTitle(R.string.move_kept_title)
                    .setMessage(moveProblem).setPositiveButton(android.R.string.ok, null).show();
            return;
        }
        // Move always takes the batch path (its listener runs the
        // delete half); a plain single-file copy keeps the v2.4 path.
        if (!selection.pendingIsMove && selection.pendingCopyItems.size() == 1
                && !selection.pendingCopyItems.get(0).isDirectory) {
            selection.pendingCopyItem = selection.pendingCopyItems.get(0);
            selection.copyFileNow(selection.pendingCopyItem, true);
        } else {
            selection.pendingCopyItem = null;
            selection.copyItemsNow(true);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        // 4.5.0: forgotten while in the back stack? Drop the stale
        // login and listing; the reload below is a fresh guest
        // attempt, which offers sign-in on auth failure exactly
        // like a first connect — never the old cached folder.
        String resumeHost = showingShares ? sharesHost
                : SmbClient.hostOf(currentUri);
        if (resumeHost != null && !resumeHost.isEmpty()
                && DataWipe.hostPurgedAfter(resumeHost, credGen)) {
            credGen = DataWipe.generation();
            // A login saved AFTER the forget is fresh — use it.
            // Otherwise guest-first, like a first connect.
            String[] savedNow = new Prefs(this).credsFor(resumeHost);
            smbUser = savedNow == null ? "" : savedNow[0];
            smbPass = savedNow == null ? "" : savedNow[1];
            guestFirstAttempt = savedNow == null;
            credPromptShown = false;
            shownListingKey = null;
            if (adapter != null) {
                adapter.setSmbCreds(smbUser, smbPass);
                adapter.setItems(new ArrayList<MediaItem>());
            }
            if (selection != null) {
                selection.purgeHost(DataWipe.normalizeHost(resumeHost));
            }
        }
        // v15: the adapter's SMB credentials go stale after a sign-in
        // in this activity (askCredentialsForServer updates the
        // fields but the adapter kept the onCreate values — thumbnails
        // then loaded as guest and failed). Re-sync on every resume.
        syncAdapterCreds();
        updatePinButton();
        updateSortButtonLabel();
        // Refresh badges (watched/resume) after coming back from the player.
        // The first resume follows onCreate, which already loaded —
        // listing again here doubled every (network) listing.
        if (resumedOnce) load();
        resumedOnce = true;
        // v2.0: watch for the USB volume vanishing under this folder.
        usbReceiver = UsbStorageMonitor.register(this, new UsbStorageMonitor.Listener() {
            @Override public void onVolumesChanged(List<UsbStorageMonitor.UsbVolume> volumes) {
                onUsbVolumesChanged();
            }
        });
    }

    @Override protected void onPause() {
        super.onPause();
        UsbStorageMonitor.unregister(this, usbReceiver);
        usbReceiver = null;
    }

    /** v2.0: if this folder lives on a USB volume that was just
     *  unplugged, go back Home safely — no crash, no stuck screen.
     *  Internal storage (the primary shared storage dir) never
     *  triggers this, and SMB folders are untouched (mode check). */
    private void onUsbVolumesChanged() {
        if (mode != MODE_INTERNAL || currentUri == null || isFinishing()) return;
        File cur = new File(currentUri);
        if (!cur.getAbsolutePath().startsWith("/storage/")) return;
        try {
            File primary = new File(BottomNav.primaryStorageRoot(this));
            if (cur.getCanonicalPath().startsWith(primary.getCanonicalPath())) return;
        } catch (Exception ignored) {}
        if (!cur.exists()) {
            Toast.makeText(this, R.string.browser_usb_removed, Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    /** v15: push the activity's current SMB credentials into the
     *  adapter, so thumbnails load with the login the user just
     *  signed in with — not the empty values from onCreate. */
    void syncAdapterCreds() {
        if (adapter != null) adapter.setSmbCreds(smbUser, smbPass);
    }

    /** 4.1: the 12sp line under the folder title (design §3), e.g.
     *  "NAS-Home › TV › Severance". Built from the current URI: SMB
     *  host/share/path, or the path under internal storage. Hidden
     *  where there is no folder (Local Network root, picker root). */
    void updateBreadcrumb() {
        if (pickMode) { updatePickTitle(); return; }
        TextView sub = findViewById(R.id.tvSubtitle);
        if (sub == null) return;
        String crumb = breadcrumbFor(currentUri, getString(R.string.browser_phone));
        if (mode == MODE_ALL_VIDEOS || pickRoot || crumb.isEmpty()) {
            sub.setVisibility(View.GONE);
        } else {
            sub.setText(crumb);
            sub.setVisibility(View.VISIBLE);
        }
    }

    static String breadcrumbFor(String uri) {
        return breadcrumbFor(uri, "Phone");
    }

    static String breadcrumbFor(String uri, String phoneLabel) {
        if (uri == null || uri.isEmpty() || uri.startsWith("nexplayer://")) return "";
        String path;
        if (uri.startsWith("smb://")) {
            path = uri.substring(6);
            int at = path.indexOf('@');
            int slash = path.indexOf('/');
            if (at >= 0 && (slash < 0 || at < slash)) path = path.substring(at + 1); // never show a login
        } else {
            // Static helper (CopySheet calls it): no Context here,
            // primaryStorageRoot(null) yields the same path.
            String root = BottomNav.primaryStorageRoot(null);
            path = uri.startsWith(root) ? phoneLabel + uri.substring(root.length()) : uri;
        }
        boolean smb = uri.startsWith("smb://");
        StringBuilder out = new StringBuilder();
        for (String part : path.split("/")) {
            if (part.isEmpty()) continue;
            if (out.length() > 0) out.append(" \u203A ");
            // 4.1 R12f: only SMB segments are percent-encoded, and
            // URLDecoder is form decoding — it turned a literal '+'
            // into a space ("A+B" showed "A B"). Protect '+' first,
            // as HomeActivity/PlaybackLauncher already do. Local
            // path segments are shown exactly as they are.
            if (smb) {
                try {
                    part = java.net.URLDecoder.decode(part.replace("+", "%2B"), "UTF-8");
                } catch (Exception ignored) {}
            }
            out.append(part);
        }
        return out.toString();
    }

    /** Keep the last card clear of the gesture bar
     *  on screens with no bottom nav / action bar / picker footer
     *  (those bars already sit above it). The inset is read once
     *  and re-applied whenever a load finishes, since bar
     *  visibility changes with mode and selection. */
    private void applyListInsets() {
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(listView,
                new androidx.core.view.OnApplyWindowInsetsListener() {
                    @Override public androidx.core.view.WindowInsetsCompat onApplyWindowInsets(
                            View v, androidx.core.view.WindowInsetsCompat insets) {
                        navBarInset = insets.getInsets(
                                androidx.core.view.WindowInsetsCompat.Type.navigationBars()).bottom;
                        updateListBottomPadding();
                        return insets;
                    }
                });
    }

    private void updateListBottomPadding() {
        if (listView == null) return;
        // Post: the overlap maths below needs final layout, which
        // the inset callback can precede.
        listView.post(new Runnable() {
            @Override public void run() {
                if (isFinishing() || isDestroyed()) return;
                boolean ownBar = findViewById(R.id.bottomNav).getVisibility() == View.VISIBLE
                        || findViewById(R.id.selectionActions).getVisibility() == View.VISIBLE
                        || findViewById(R.id.pickFooter).getVisibility() == View.VISIBLE;
                int base = Math.round((pickMode ? 8 : 16)
                        * getResources().getDisplayMetrics().density);
                int extra = 0;
                if (!ownBar && navBarInset > 0) {
                    // Only the part of the gesture bar that actually
                    // overlaps the list needs padding: with the decor
                    // fitting system windows the window already ends
                    // above it (overlap 0 — adding the full inset
                    // would just leave a gap); edge-to-edge it
                    // overlaps by the whole inset.
                    android.graphics.Rect frame = new android.graphics.Rect();
                    getWindow().getDecorView().getWindowVisibleDisplayFrame(frame);
                    int[] loc = new int[2];
                    listView.getLocationOnScreen(loc);
                    int overlap = (loc[1] + listView.getHeight()) - frame.bottom;
                    extra = Math.max(0, Math.min(navBarInset, overlap));
                }
                listView.setPadding(listView.getPaddingStart(), listView.getPaddingTop(),
                        listView.getPaddingEnd(), base + extra);
            }
        });
    }

    private void toggleViewMode() {
        if (adapter.getMode() == MediaAdapter.MODE_LIST) {
            adapter.setMode(MediaAdapter.MODE_GRID);
            listView.setLayoutManager(new GridLayoutManager(this, 2));
            ((android.widget.ImageButton) findViewById(R.id.btnViewMode)).setImageResource(R.drawable.ic_list);
            findViewById(R.id.btnViewMode).setContentDescription(getString(R.string.browser_list_view));
        } else {
            adapter.setMode(MediaAdapter.MODE_LIST);
            listView.setLayoutManager(new LinearLayoutManager(this));
            ((android.widget.ImageButton) findViewById(R.id.btnViewMode)).setImageResource(R.drawable.ic_grid);
            findViewById(R.id.btnViewMode).setContentDescription(getString(R.string.browser_grid_view));
        }
    }

    private void togglePin() {
        if (currentUri == null) return;
        Prefs prefs = new Prefs(this);
        String title = ((TextView) findViewById(R.id.tvTitle)).getText().toString();
        String entry = title + "|" + currentUri;
        boolean added;
        // v3.2: favourites are an ordered list now — pinning
        // APPENDS at the end (first pinned = first shown),
        // unpinning removes just that entry and keeps the
        // rest in place.
        // v3.4: matched on the URI alone, so the same folder opened
        // under a different title is still recognised as pinned.
        if (prefs.isFavoriteUri(currentUri)) {
            prefs.removeFavoriteUri(currentUri);
            added = false;
        } else {
            prefs.addFavorite(entry);
            added = true;
        }
        updatePinButton();
        // v15: the star used to toggle SILENTLY — no animation, no
        // toast, and the icon never changed, so nobody could tell
        // whether the pin applied or reverted. Now: a pop animation
        // on the star + a toast, ONLY for favourite add/remove.
        android.view.View star = findViewById(R.id.btnPin);
        if (star != null) {
            android.view.animation.ScaleAnimation pop = new android.view.animation.ScaleAnimation(
                    1f, 1.35f, 1f, 1.35f,
                    android.view.animation.Animation.RELATIVE_TO_SELF, 0.5f,
                    android.view.animation.Animation.RELATIVE_TO_SELF, 0.5f);
            pop.setDuration(140);
            pop.setRepeatMode(android.view.animation.Animation.REVERSE);
            pop.setRepeatCount(1);
            star.startAnimation(pop);
        }
        Toast.makeText(this,
                added ? R.string.browser_added_favorite : R.string.browser_removed_favorite,
                Toast.LENGTH_SHORT).show();
    }

    /** v15: the star shows its state — filled blue when this folder
     *  is pinned, outline when it is not. (ic_star was always the
     *  filled blue star, so pinned and unpinned looked identical.) */
    private void updatePinButton() {
        android.widget.ImageButton star = findViewById(R.id.btnPin);
        if (star == null || currentUri == null) return;
        boolean pinned = new Prefs(this).isFavoriteUri(currentUri);
        star.setImageResource(pinned ? R.drawable.ic_star : R.drawable.ic_star_outline);
        // 4.1: header icons are nexText; a pinned star is the accent.
        androidx.core.widget.ImageViewCompat.setImageTintList(star,
                android.content.res.ColorStateList.valueOf(Themes.color(this,
                        pinned ? R.attr.nexAccentFg : R.attr.nexText)));
        star.setContentDescription(getString(pinned
                ? R.string.browser_unpin_home : R.string.browser_pin_home));
    }

    /** v2.5-phone: long-press NEVER favourites anything any more —
     *  it enters multi-select mode (or toggles, when already in
     *  it). The star (btnPin) is the ONLY way to favourite a
     *  folder, exactly as before. Server rows keep the saved-login
     *  menu below; share roots and the scan row are never selectable
     *  or deletable, so long-press does nothing on them. Inside the
     *  destination picker a long-press still does nothing. */
    private void onItemLongClick(final MediaItem item) {
        // v2.4-phone: inside the destination picker a long-press
        // does nothing — the picker only picks folders.
        if (pickMode) return;
        // v12: long-press a server row in Local Network to forget its
        // saved login (or sign in as a different user).
        if (mode == MODE_LOCAL && !showingShares && item.uri != null
                && item.uri.startsWith("smb://") && SmbClient.isServerRoot(item.uri)) {
            final String host = SmbClient.hostOf(item.uri);
            String[] saved = new Prefs(this).credsFor(host);
            if (saved == null) { askCredentialsForServer(host); return; }
            // 4.5.0: Forget is a TOTAL WIPE for this host (login,
            // history, track memory, favourites, caches — see
            // DataWipe), and the dialog says so plainly.
            new AlertDialog.Builder(this)
                    .setTitle(getString(R.string.v450_forget_title, host))
                    .setMessage(getString(R.string.v450_forget_msg, host))
                    .setPositiveButton(R.string.v450_forget_confirm, new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            forgetServer(host);
                        }
                    })
                    .setNegativeButton(R.string.browser_sign_in_other, new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            askCredentialsForServer(host);
                        }
                    })
                    .setNeutralButton(R.string.browser_cancel, null)
                    .show();
            return;
        }
        // v2.5-phone: the server list, the shares list (share roots)
        // and the scan row are not selectable — long-press does
        // nothing on them. Only real folder contents can be selected.
        if (!selection.isSelectable(item)) return;
        selection.enterSelectionMode();
        selection.toggleSelection(item);
    }

    /** 4.5.0: forget a server completely (DataWipe.purgeHost).
     *  In-memory browsing state for the host is dropped first and
     *  the listing generation bumped, so a listing still in flight
     *  can neither show its old folders/files nor re-save its
     *  login on success; then the wipe runs off the UI thread and
     *  the server list reloads from what is actually saved now. */
    private void forgetServer(final String host) {
        listingGen++;
        loading = false;
        shownListingKey = null;
        credPromptShown = false;
        guestFirstAttempt = false;
        sharePromptShown = false;
        lastErrorDetails = null;
        String normalized = DataWipe.normalizeHost(host);
        if (normalized.equals(DataWipe.normalizeHost(sharesHost))
                || normalized.equals(DataWipe.normalizeHost(currentUri))) {
            smbUser = "";
            smbPass = "";
            if (adapter != null) adapter.setSmbCreds("", "");
        }
        if (pendingApkItem != null
                && DataWipe.keyMatchesHosts(pendingApkItem.uri,
                        java.util.Collections.singleton(normalized))) {
            pendingApkItem = null;
        }
        if (playback != null && playback.returningFromPlayerUri != null
                && DataWipe.keyMatchesHosts(playback.returningFromPlayerUri,
                        java.util.Collections.singleton(normalized))) {
            playback.returningFromPlayerUri = null;
        }
        if (selection != null) selection.purgeHost(normalized);
        if (adapter != null) adapter.setItems(new ArrayList<MediaItem>());
        new Thread(new Runnable() {
            @Override public void run() {
                DataWipe.purgeHost(BrowserActivity.this, host);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        Toast.makeText(BrowserActivity.this,
                                getString(R.string.v450_forgotten_toast, host),
                                Toast.LENGTH_LONG).show();
                        updatePinButton();
                        load();
                    }
                });
            }
        }).start();
    }

    // ---------------------------------------------------------------
    // v2.4-phone: DESTINATION PICKER (pick mode). One activity,
    // in-place navigation — every folder level pushes a PickNav and
    // reloads the same list, so Back walks up instead of leaving.
    // The picker reaches all three storages: Internal folders,
    // SMB servers/shares/folders (sign-in works here, same as the
    // normal browser), and attached OTG volumes. The "Copy here"
    // button returns the current folder as the destination.
    // ---------------------------------------------------------------

    /** v2.4-phone: tap in pick mode. Root markers navigate to a
     *  storage; a server shows its shares; a share opens as an SMB
     *  folder; a folder is entered; a file only gets a hint (pick
     *  a folder, not a file). */
    void onPickItemClick(MediaItem item) {
        if (item == null || item.uri == null) return;
        if ("nexplayer://root-internal".equals(item.uri)) {
            pushPickNav();
            pickRoot = false;
            pickUsbList = false;
            mode = MODE_INTERNAL;
            currentUri = BottomNav.primaryStorageRoot(this);
            showingShares = false;
            sharesHost = "";
            load();
            return;
        }
        if ("nexplayer://root-local".equals(item.uri)) {
            pushPickNav();
            pickRoot = false;
            pickUsbList = false;
            mode = MODE_LOCAL;
            showingShares = false;
            sharesHost = "";
            load();
            return;
        }
        if ("nexplayer://root-usb".equals(item.uri)) {
            pushPickNav();
            pickRoot = false;
            pickUsbList = true;
            load();
            return;
        }
        if (pickUsbList && !item.isSmb) {
            // A USB volume from the volume list — enter it as a
            // local folder rooted at the mount path.
            pushPickNav();
            pickUsbList = false;
            mode = MODE_INTERNAL;
            currentUri = item.uri;
            showingShares = false;
            load();
            return;
        }
        if (mode == MODE_LOCAL && !showingShares) {
            // A server row — show its shares in place (same
            // guest-first flow as the normal browser).
            sharesHost = SmbClient.hostOf(item.uri);
            String[] saved = new Prefs(this).credsFor(sharesHost);
            boolean haveSaved = saved != null;
            if (haveSaved) { smbUser = saved[0]; smbPass = saved[1]; }
            if (!haveSaved) {
                credPromptShown = false;
                guestFirstAttempt = true;
                smbUser = "";
                smbPass = "";
            }
            pushPickNav();
            showingShares = true;
            if (!pickMode) ((TextView) findViewById(R.id.tvTitle)).setText(
                        getString(R.string.browser_shares_on, sharesHost));
            adapter.setPickKind("share");
            loadShares(sharesHost);
            return;
        }
        if (mode == MODE_LOCAL && showingShares) {
            // A share — open it as an SMB folder, in place.
            pushPickNav();
            mode = MODE_SMB;
            currentUri = item.uri;
            showingShares = false;
            load();
            return;
        }
        if (item.isDirectory) {
            pushPickNav();
            currentUri = item.uri;
            load();
            return;
        }
        Toast.makeText(this, R.string.copy_choose_folder,
                Toast.LENGTH_SHORT).show();
    }

    /** v2.4-phone: remember the current pick level before moving
     *  deeper, so Back can restore it exactly. */
    private void pushPickNav() {
        String title = "";
        try {
            title = ((TextView) findViewById(R.id.tvTitle)).getText().toString();
        } catch (Exception ignored) {}
        pickStack.add(new PickNav(mode, currentUri, showingShares,
                sharesHost, pickRoot, pickUsbList, title));
    }

    /** v2.4-phone: Back (header button or system Back) in pick
     *  mode — restore the previous level, or cancel the picker at
     *  the root. */
    private void onPickBack() {
        if (pickStack.isEmpty()) {
            setResult(Activity.RESULT_CANCELED);
            finish();
            return;
        }
        PickNav prev = pickStack.remove(pickStack.size() - 1);
        mode = prev.mode;
        currentUri = prev.uri;
        showingShares = prev.showingShares;
        sharesHost = prev.sharesHost;
        pickRoot = prev.pickRoot;
        pickUsbList = prev.pickUsbList;
        if (prev.pickRoot) {
            load();
            return;
        }
        if (prev.showingShares) {
            adapter.setPickKind("share");
            updatePickTitle();
            loadShares(prev.sharesHost);
            return;
        }
        updatePickTitle();
        load();
    }

    /** v2.4-phone: "Copy here" — return the current folder as the
     *  destination. Only a real folder counts: not the three-way
     *  root, not the USB volume list, not the server list, not
     *  the shares list. The login used to browse the destination
     *  goes back with it (the copy needs it for an SMB side). */
    private void onPickConfirm() {
        if (!isPickFolder()) return;
        Intent data = new Intent();
        data.putExtra(EXTRA_DEST_URI, ensureTrailingSlash(currentUri));
        data.putExtra(EXTRA_DEST_IS_SMB, mode == MODE_SMB);
        data.putExtra(EXTRA_DEST_USER, smbUser);
        data.putExtra(EXTRA_DEST_PASS, smbPass);
        data.putExtra(EXTRA_DEST_TITLE, pickFolderTitle());
        setResult(Activity.RESULT_OK, data);
        finish();
    }

    /** v2.4-phone: is the current pick level a real folder that a
     *  file can be copied into? */
    private boolean isPickFolder() {
        if (pickRoot || pickUsbList) return false;
        if (mode == MODE_LOCAL) return false; // server / shares list
        return currentUri != null && !currentUri.isEmpty();
    }

    /** v2.4-phone: enable the "Copy here" button only on a real
     *  folder. 4.1 Phase 4: the same test shows "New folder" and the
     *  free space of the folder on screen. */
    private void updateCopyHereButton() {
        android.widget.Button btn = findViewById(R.id.btnCopyHere);
        if (btn == null) return;
        boolean ok = isPickFolder();
        btn.setEnabled(ok);
        btn.setAlpha(ok ? 1f : 0.4f);
        findViewById(R.id.pickNewFolder).setVisibility(ok ? View.VISIBLE : View.GONE);
        updatePickTitle();
        updateFreeSpace();
    }

    /** 4.1 Phase 4: header "Copy to…" / "Move to…" with the summary
     *  line ("3 items · 6.0 GB"), and the breadcrumb under the tabs
     *  ("Phone › Movies › TV", the current folder bold). */
    private void updatePickTitle() {
        if (!pickMode) return;
        TextView tv = findViewById(R.id.tvTitle);
        if (tv != null) tv.setText(pickMove ? R.string.move_pick_title : R.string.copy_pick_title);
        TextView sub = findViewById(R.id.tvSubtitle);
        if (sub != null) {
            boolean has = pickSummary != null && !pickSummary.isEmpty();
            sub.setText(has ? pickSummary : "");
            sub.setVisibility(has ? View.VISIBLE : View.GONE);
        }
        TextView crumb = findViewById(R.id.tvPickCrumb);
        if (crumb == null) return;
        String text;
        if (pickUsbList) {
            text = getString(R.string.pick_crumb_usb) + " \u203A " + getString(R.string.pick_choose_drive);
        } else if (mode == MODE_LOCAL) {
            text = (sharesHost == null || sharesHost.isEmpty() ? "" : SmbClient.displayNameFor(sharesHost) + " \u203A ")
                    + getString(R.string.pick_choose_share);
        } else {
            text = pickCrumbFor(currentUri);
        }
        int cut = text.lastIndexOf(" \u203A ");
        android.text.SpannableString span = new android.text.SpannableString(text);
        int from = cut < 0 ? 0 : cut + 3;
        span.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                from, text.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        span.setSpan(new android.text.style.ForegroundColorSpan(Themes.color(this, R.attr.nexText)),
                from, text.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        crumb.setText(span);
    }

    /** Breadcrumb for a picker folder: "Phone › …", "USB › …" for a
     *  drive, "server › share › …" for SMB. */
    private String pickCrumbFor(String uri) {
        if (uri == null) return "";
        if (mode != MODE_SMB) {
            for (UsbStorageMonitor.UsbVolume v : UsbStorageMonitor.listVolumes(this)) {
                if (v.path != null && (uri.equals(v.path) || uri.startsWith(v.path + "/"))) {
                    String rest = breadcrumbFor("/" + uri.substring(v.path.length()),
                            getString(R.string.browser_phone));
                    return getString(R.string.pick_crumb_usb) + (rest.isEmpty() ? "" : " \u203A " + rest);
                }
            }
        }
        String c = breadcrumbFor(uri, getString(R.string.browser_phone));
        return c.isEmpty() ? getString(R.string.pick_crumb_phone) : c;
    }

    /** 4.1 Phase 4: "Free space here: 41.2 GB" for the folder shown —
     *  read off the UI thread; hidden where it isn't known. */
    private void updateFreeSpace() {
        final TextView tv = findViewById(R.id.tvFreeSpace);
        if (tv == null) return;
        final int gen = ++freeSpaceGen;
        if (!isPickFolder()) { tv.setVisibility(View.GONE); return; }
        final String uri = currentUri;
        final boolean isSmbDest = mode == MODE_SMB;
        final String u = smbUser, pw = smbPass;
        new Thread(new Runnable() {
            @Override public void run() {
                long free = -1;
                try {
                    if (isSmbDest) free = smb.openFile(ensureTrailingSlash(uri), u, pw).getDiskFreeSpace();
                    else free = new File(uri).getUsableSpace();
                } catch (Exception ignored) {}
                final long f = free;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (gen != freeSpaceGen || isFinishing() || isDestroyed()) return;
                        if (f > 0) {
                            tv.setText(getString(R.string.pick_free_space, MediaItem.formatSize(f)));
                            tv.setVisibility(View.VISIBLE);
                        } else {
                            tv.setVisibility(View.GONE);
                        }
                    }
                });
            }
        }, "nex-free-space").start();
    }

    /** 4.1 Phase 4: picker setup (design §4.13). X in the header,
     *  storage tabs, breadcrumb, the folder card with "New folder",
     *  and the footer with free space + "Copy here" / "Move here". */
    private void setupPickMode(Intent intent) {
        pickMove = intent.getBooleanExtra(EXTRA_PICK_MOVE, false);
        pickSummary = intent.getStringExtra(EXTRA_PICK_SUMMARY);
        findViewById(R.id.btnViewMode).setVisibility(View.GONE);
        findViewById(R.id.btnPin).setVisibility(View.GONE);
        findViewById(R.id.btnSearch).setVisibility(View.GONE);
        findViewById(R.id.toolbarRow).setVisibility(View.GONE);
        playback.hideLastPlayedChip();
        android.widget.ImageButton x = findViewById(R.id.btnBack);
        x.setImageResource(R.drawable.ic_close);
        x.setContentDescription(getString(android.R.string.cancel));
        findViewById(R.id.pickTabsScroll).setVisibility(View.VISIBLE);
        findViewById(R.id.tvPickCrumb).setVisibility(View.VISIBLE);
        findViewById(R.id.pickFooter).setVisibility(View.VISIBLE);
        View area = findViewById(R.id.listArea);
        area.setBackgroundResource(R.drawable.card_bg);
        area.setClipToOutline(true);
        int m16 = Math.round(16 * getResources().getDisplayMetrics().density);
        android.view.ViewGroup.MarginLayoutParams lp =
                (android.view.ViewGroup.MarginLayoutParams) area.getLayoutParams();
        lp.setMarginStart(m16);
        lp.setMarginEnd(m16);
        area.setLayoutParams(lp);
        listView.setPadding(0, 0, 0, Math.round(8 * getResources().getDisplayMetrics().density));
        adapter.setMode(MediaAdapter.MODE_PICK);
        findViewById(R.id.pickNewFolder).setOnClickListener(v -> showNewFolderDialog());
        android.widget.Button here = findViewById(R.id.btnCopyHere);
        here.setText(pickMove ? R.string.move_here : R.string.copy_here);
        here.setOnClickListener(v -> onPickConfirm());
        selectPickTab("internal", false);
    }

    /** 4.1 Phase 4: the storage tabs — Internal, one per saved SMB
     *  server, USB (dimmed when no drive is connected). */
    private void buildPickTabs() {
        android.widget.LinearLayout tabs = findViewById(R.id.pickTabs);
        if (tabs == null) return;
        tabs.removeAllViews();
        List<String[]> defs = new ArrayList<>();
        defs.add(new String[]{"internal", getString(R.string.pick_tab_internal)});
        for (String host : new Prefs(this).savedHosts()) {
            defs.add(new String[]{"smb:" + host, SmbClient.displayNameFor(host)});
        }
        defs.add(new String[]{"usb", getString(R.string.pick_tab_usb)});
        boolean usbOn = !UsbStorageMonitor.listVolumes(this).isEmpty();
        boolean fill = defs.size() <= 3;
        float d = getResources().getDisplayMetrics().density;
        for (int i = 0; i < defs.size(); i++) {
            final String key = defs.get(i)[0];
            TextView tv = new TextView(this);
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                    fill ? 0 : android.view.ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(36 * d), fill ? 1f : 0f);
            if (i > 0) lp.setMarginStart(Math.round(4 * d));
            tv.setLayoutParams(lp);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(Math.round(14 * d), 0, Math.round(14 * d), 0);
            tv.setText(defs.get(i)[1]);
            tv.setTextSize(13);
            tv.setMaxLines(1);
            tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tv.setTextColor(Themes.color(this, R.attr.nexText));
            boolean on = key.equals(pickTab);
            tv.setSelected(on);
            if (on) {
                tv.setBackgroundResource(R.drawable.seg_on_pick);
                tv.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
            } else {
                tv.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            }
            boolean enabled = !"usb".equals(key) || usbOn;
            tv.setEnabled(enabled);
            tv.setAlpha(enabled ? 1f : 0.4f);
            if (!enabled) tv.setContentDescription(defs.get(i)[1] + ", " + getString(R.string.home_usb_none));
            tv.setClickable(true);
            tv.setFocusable(true);
            // 4.5.1: press ripple masked to the tab's r10 shape.
            tv.setForeground(getDrawable(R.drawable.ripple_r10));
            tv.setOnClickListener(v -> { if (!key.equals(pickTab)) selectPickTab(key, true); });
            tabs.addView(tv);
        }
    }

    /** 4.1 Phase 4: open a storage tab at its top — Internal storage,
     *  a server's shares, or the USB drive (the list of drives when
     *  more than one is connected). The Back stack starts over. */
    private void selectPickTab(String key, boolean reload) {
        pickTab = key;
        pickStack.clear();
        pickRoot = false;
        pickUsbList = false;
        showingShares = false;
        sharesHost = "";
        if (key.startsWith("smb:")) {
            String host = key.substring(4);
            mode = MODE_LOCAL;
            currentUri = "smb://" + host + "/";
            sharesHost = host;
            String[] saved = new Prefs(this).credsFor(host);
            if (saved != null) {
                smbUser = saved[0];
                smbPass = saved[1];
            } else {
                credPromptShown = false;
                guestFirstAttempt = true;
                smbUser = "";
                smbPass = "";
            }
            syncAdapterCreds();
            showingShares = true;
            buildPickTabs();
            adapter.setPickKind("share");
            adapter.setItems(new ArrayList<MediaItem>());
            updateCopyHereButton();
            loadShares(host);
            return;
        }
        mode = MODE_INTERNAL;
        if ("usb".equals(key)) {
            List<UsbStorageMonitor.UsbVolume> vols = UsbStorageMonitor.listVolumes(this);
            if (vols.size() == 1) {
                currentUri = vols.get(0).path;
            } else {
                pickUsbList = true;
                currentUri = "";
            }
        } else {
            currentUri = BottomNav.primaryStorageRoot(this);
        }
        buildPickTabs();
        adapter.setPickKind(pickUsbList ? "drive" : "");
        if (reload) {
            adapter.setItems(new ArrayList<MediaItem>());
            load();
        }
    }

    /** 4.1 Phase 4: "New folder" in the picker — name it, create it
     *  here (phone, USB or SMB), then open it, ready for "Copy here". */
    private void showNewFolderDialog() {
        if (!isPickFolder()) return;
        if (mode != MODE_SMB && FileDeleter.storagePermissionMissing(this)) {
            FileDeleter.askStoragePermission(this);
            return;
        }
        View v = getLayoutInflater().inflate(R.layout.dialog_new_folder, null);
        final android.widget.EditText et = v.findViewById(R.id.newFolderInput);
        final TextView err = v.findViewById(R.id.newFolderError);
        final View ok = v.findViewById(R.id.newFolderOk);
        final androidx.appcompat.app.AlertDialog dlg =
                new androidx.appcompat.app.AlertDialog.Builder(this).setView(v).create();
        v.findViewById(R.id.newFolderCancel).setOnClickListener(x -> dlg.dismiss());
        final String parent = currentUri;
        final boolean isSmbDest = mode == MODE_SMB;
        final String u = smbUser, pw = smbPass;
        final Runnable submit = () -> {
            final String name = et.getText().toString();
            String bad = FileOps.validateName(name, isSmbDest);
            if (bad != null) { err.setText(bad); err.setVisibility(View.VISIBLE); return; }
            ok.setEnabled(false);
            new Thread(new Runnable() {
                @Override public void run() {
                    String fail = null;
                    String newUri = null;
                    try {
                        if (isSmbDest) {
                            newUri = FileOps.childUri(ensureTrailingSlash(parent), name, true, true);
                            jcifs.smb.SmbFile f = smb.openFile(newUri, u, pw);
                            if (f.exists()) fail = getString(R.string.new_folder_exists, name);
                            else f.mkdir();
                        } else {
                            File f = new File(parent, name);
                            newUri = f.getAbsolutePath();
                            if (f.exists()) fail = getString(R.string.new_folder_exists, name);
                            else if (!f.mkdir()) fail = getString(R.string.new_folder_failed,
                                    getString(R.string.browser_new_folder_readonly));
                        }
                    } catch (Exception e) {
                        NexLog.survived("new folder", e);
                        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                        if (m.contains("ACCESS_DENIED") || m.contains("Access is denied")) {
                            m = getString(R.string.browser_new_folder_denied);
                        }
                        fail = getString(R.string.new_folder_failed, m);
                    }
                    final String fFail = fail, fUri = newUri;
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            if (fFail != null) {
                                ok.setEnabled(true);
                                err.setText(fFail);
                                err.setVisibility(View.VISIBLE);
                                return;
                            }
                            dlg.dismiss();
                            // Still on the folder it was made in? Open the new one.
                            if (!parent.equals(currentUri)) { load(); return; }
                            pushPickNav();
                            currentUri = fUri;
                            load();
                        }
                    });
                }
            }, "nex-new-folder").start();
        };
        ok.setOnClickListener(x -> submit.run());
        et.setOnEditorActionListener((tv, id, e) -> {
            if (id == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { submit.run(); return true; }
            return false;
        });
        et.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                err.setVisibility(View.GONE);
                ok.setEnabled(s.length() > 0);
            }
        });
        ok.setEnabled(false);
        dlg.setOnShowListener(x -> {
            et.requestFocus();
            if (dlg.getWindow() != null) {
                dlg.getWindow().setSoftInputMode(
                        android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            }
        });
        dlg.show();
    }

    /** v2.4-phone: friendly name of the folder being picked
     *  ("Movies", "Media", "Internal memory") — for the success
     *  toast ("Copied to Movies"). */
    private String pickFolderTitle() {
        if (mode == MODE_SMB) {
            String u = SmbClient.stripCredentials(currentUri);
            if (u.endsWith("/")) u = u.substring(0, u.length() - 1);
            int slash = u.lastIndexOf('/');
            return slash >= 0 ? u.substring(slash + 1) : u;
        }
        try {
            File f = new File(currentUri);
            String name = f.getName();
            if (name == null || name.isEmpty()) {
                File primary = new File(BottomNav.primaryStorageRoot(this));
                if (f.getCanonicalPath().equals(primary.getCanonicalPath())) {
                    return getString(R.string.home_internal);
                }
                return getString(R.string.browse_usb);
            }
            return name;
        } catch (Exception e) {
            return currentUri;
        }
    }

    private static String ensureTrailingSlash(String u) {
        return u.endsWith("/") ? u : u + "/";
    }

    /** 4.1: Play all — the video in progress if there is one, else
     *  the Up-next episode, else the first video. */
    private void autoplayFirst(List<MediaItem> items) {
        MediaItem target = null;
        MediaItem last = history.lastPlayed(items);
        if (last != null && !history.isWatched(last.uri)) target = last;
        if (target == null && adapter.getNextIndex() >= 0) target = items.get(adapter.getNextIndex());
        if (target == null) {
            // R4: first in natural (episode) order, not display order.
            for (MediaItem it : items) {
                if (it.isDirectory || !it.isVideo()) continue;
                if (target == null || ItemSource.naturalCompare(it.name, target.name) < 0) {
                    target = it;
                }
            }
        }
        if (target == null) {
            Toast.makeText(this, R.string.menu_no_videos, Toast.LENGTH_SHORT).show();
            return;
        }
        playback.onItemClick(target);
    }

    void load() {
        // Showing a server's shares is loadShares' job — a plain
        // load() here used to fall through to listing a local
        // directory ("/") under the shares title on resume.
        if (mode == MODE_LOCAL && showingShares && !pickRoot) {
            if (pickMode) adapter.setPickKind("share");
            loadShares(sharesHost);
            return;
        }
        loading = true;
        final int gen = ++listingGen;
        // Snapshot every input on the UI thread (see ItemSource).
        final int fMode = mode;
        final String fUri = currentUri, fUser = smbUser, fPass = smbPass;
        final boolean fPick = pickMode, fPickRoot = pickRoot;
        final boolean fPickUsb = pickUsbList, fShares = showingShares;
        final String fListingKey = fMode + "|" + fUri + "|" + fPick
                + "|" + fPickRoot + "|" + fPickUsb + "|" + fShares;
        if (pickMode) adapter.setPickKind(pickUsbList ? "drive" : "");
        updateBreadcrumb();
        if (btnSignIn != null) btnSignIn.setVisibility(View.GONE);
        new Thread(new Runnable() {
            @Override public void run() {
                // v12 safety net: never let a listing failure crash the app.
                // (Non-final locals: a blank final assigned in try
                // cannot also be assigned in catch — javac rejects
                // it as "might already have been assigned".)
                List<MediaItem> items;
                String err;
                String diag;
                try {
                    items = itemSource.loadItems(fMode, fUri, fUser, fPass, fPick, fPickRoot, fPickUsb, fShares);
                    err = smb.lastError();
                    diag = smb.lastDiagnostics();
                } catch (Throwable t) {
                    items = new ArrayList<>();
                    err = getString(R.string.browser_listing_failed);
                    diag = "unexpected error: " + String.valueOf(t.getMessage());
                }
                final List<MediaItem> fItems = items;
                final String fErr = err;
                final String fDiag = diag;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        // v3.4: the screen may have closed while the work ran.
                        if (isFinishing() || isDestroyed()) return;
                        // R4: a newer listing started meanwhile — this
                        // result is stale and must not overwrite it.
                        if (gen != listingGen) return;
                        loading = false;
                        updateListBottomPadding();
                        // v2.5.8-phone: All Videos shows the live
                        // search filter, not the raw scan — the full
                        // list is kept for re-filtering on keystroke
                        // (applySearchFilter), and a reload must not
                        // wipe an active query.
                        final List<MediaItem> shownItems =
                                searchFilter.shownItemsFor(fMode, fItems);
                        adapter.setItems(shownItems);
                        // 4.1.4: a newly opened folder/list (local,
                        // SMB, favourite, All Videos, picker level)
                        // opens at the top / first file. Reloading
                        // the same listing preserves position — in
                        // particular returning from the player no
                        // longer chases the Up-next episode (below).
                        if (!fListingKey.equals(shownListingKey)) {
                            shownListingKey = fListingKey;
                            listView.scrollToPosition(0);
                        }
                        if (autoplayPending) {
                            autoplayPending = false;
                            autoplayFirst(shownItems);
                        }
                        if (playUriPending != null) {
                            String want = playUriPending;
                            playUriPending = null;
                            for (MediaItem it : shownItems) {
                                if (it.isDirectory || it.uri == null) continue;
                                String u = it.isSmb ? SmbClient.stripCredentials(it.uri) : it.uri;
                                if (want.equals(u)) { playback.onItemClick(it); break; }
                            }
                        }
                        // v2.5-phone: a reload drops selected URIs
                        // that are no longer in this folder, and
                        // leaves selection mode if nothing is left.
                        selection.pruneSelection();
                        emptyView.setVisibility(shownItems.isEmpty() ? View.VISIBLE : View.GONE);
                        if (shownItems.isEmpty()) {
                            // v15 fix 4: a guest folder browse that
                            // COMPLETES with zero items and NO error is
                            // not "empty" — the server lists its shares
                            // to guests but will not show a share's
                            // contents without a login. Dead-ending on
                            // "Nothing here yet" with no prompt is the
                            // bug the author hit in v14 (tap the USB share as guest ->
                            // empty, never asked, had to find the
                            // manual form himself). Treat it as "needs
                            // credentials": offer sign-in right here,
                            // once per visit.
                            boolean guestEmpty = mode == MODE_SMB
                                    && (smbUser == null || smbUser.isEmpty())
                                    && smb.lastNeedsCredentials();
                            if (fErr != null && !fErr.isEmpty()) {
                                // v13: SHORT error on screen; the full
                                // diagnostics wall lives behind Details.
                                showListingError(fErr, fDiag, mode == MODE_SMB);
                                // v11 fix 1: a failed SMB listing that needs
                                // credentials gets an explicit "Sign in"
                                // button (the diagnostics for a manual
                                // CONNECT live here, in this empty view —
                                // not on the setup screen, whose guest
                                // diagnostics are stale by then).
                                if (mode == MODE_SMB && btnSignIn != null) {
                                    btnSignIn.setVisibility(View.VISIBLE);
                                }
                                // v12: a server-root listing that failed for
                                // credentials must OFFER sign-in by itself —
                                // the manual CONNECT flow lands here. Once
                                // per visit, so it can never loop.
                                if (mode == MODE_SMB && !credPromptShown
                                        && (smb.lastNeedsCredentials()
                                                || fErr.toLowerCase().contains("denied"))) {
                                    credPromptShown = true;
                                    askCredentialsForServer(SmbClient.hostOf(currentUri));
                                }
                            } else if (guestEmpty) {
                                emptyView.setText(R.string.browser_guest_empty);
                                if (btnSignIn != null) btnSignIn.setVisibility(View.VISIBLE);
                                if (btnDetails != null) btnDetails.setVisibility(View.GONE);
                                if (!credPromptShown) {
                                    credPromptShown = true;
                                    askCredentialsForServer(SmbClient.hostOf(currentUri));
                                }
                            } else {
                                // v2.5.8-phone: a search with no
                                // matches says so, instead of the
                                // generic "Nothing here yet".
                                if (mode == MODE_ALL_VIDEOS && searchFilter.searchQuery != null
                                        && !searchFilter.searchQuery.trim().isEmpty()) {
                                    emptyView.setText(getString(
                                            R.string.all_videos_no_match, searchFilter.searchQuery.trim()));
                                } else if (pickMode && isPickFolder()) {
                                    // 4.1 Phase 4: an empty folder is still a destination.
                                    emptyView.setText(R.string.pick_no_subfolders);
                                } else {
                                    emptyView.setText(R.string.browser_nothing_here);
                                }
                            }
                        }
                        // 4.1.4: NO auto-scroll to the Up-next episode
                        // on open/reload — the "Up next" badge and the
                        // Last played / Up next pill (a manual tap that
                        // resumes/plays, in PlaybackLauncher) are how
                        // the user jumps there. Next-episode playback
                        // and resume are untouched.
                        playback.updateLastPlayedChip();
                        // v2.4-phone: in pick mode the list change
                        // is also a folder change — refresh the
                        // "Copy here" button + destination title.
                        if (pickMode) updateCopyHereButton();
                        // v1.3: offer the next episode after
                        // coming back from the player — once per return.
                        playback.maybeShowUpNext();
                        // v1-tv3 (TV): after a (re)load the RecyclerView
                        // has no focused child — D-pad arrows do nothing
                        // and the user cannot tell where they are (the
                        // tv2 video opens on a list with NO focus
                        // indicator at all). Land focus on the first
                        // VISIBLE row whenever nothing in this activity
                        // has focus — the first row on open (4.1.4: no
                        // longer the Up-next row), and the row already
                        // on screen when coming back from the player,
                        // so focus never drags the list somewhere new.
                        // Never yank focus away from a header button.
                        if (TvUtil.isTelevision(BrowserActivity.this)
                                && getCurrentFocus() == null) {
                            int firstVisible = -1;
                            RecyclerView.LayoutManager lm0 = listView.getLayoutManager();
                            if (lm0 instanceof LinearLayoutManager) {
                                firstVisible = ((LinearLayoutManager) lm0)
                                        .findFirstVisibleItemPosition();
                            }
                            final int target = firstVisible >= 0 ? firstVisible : 0;
                            listView.post(new Runnable() {
                                @Override public void run() {
                                    if (getCurrentFocus() != null) return;
                                    androidx.recyclerview.widget.RecyclerView.LayoutManager lm =
                                            listView.getLayoutManager();
                                    View row = lm == null ? null
                                            : lm.findViewByPosition(target);
                                    if (row != null) row.requestFocus();
                                    else listView.requestFocus();
                                }
                            });
                        }
                    }
                });
            }
        }).start();
    }

    /** Ask for a server's username/password, then list its shares with them. */
    /** v2.5.6: share-name dialog — shown when a server answered but
     *  listed no shares and no share name is saved for it. The name
     *  the user types is saved (Prefs.setShareName) and the listing
     *  retries with it, so it is typed once, never guessed. Cancel
     *  leaves the error on screen; it never loops by itself. */
    private void askShareNameForServer(final String host) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(48, 24, 48, 24);
        final EditText etShare = new EditText(this);
        etShare.setHint(R.string.browser_share_name_hint);
        etShare.setSingleLine(true);
        etShare.setImeOptions(EditorInfo.IME_ACTION_DONE);
        String savedShare = new Prefs(this).shareFor(host);
        if (savedShare != null && !savedShare.isEmpty()) etShare.setText(savedShare);
        TextView hint = new TextView(this);
        hint.setText(R.string.browser_share_name_note);
        hint.setTextSize(13);
        layout.addView(etShare);
        layout.addView(hint);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.browser_open_share_title, host))
                .setView(layout)
                .setPositiveButton(R.string.browser_open, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        String share = etShare.getText().toString().trim();
                        if (share.isEmpty()) return;
                        new Prefs(BrowserActivity.this).setShareName(host, share);
                        loadShares(host);
                    }
                })
                .setNegativeButton(R.string.browser_cancel, null)
                .show();
        etShare.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                            && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    android.widget.Button positive =
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                    if (positive != null) positive.performClick();
                    return true;
                }
                return false;
            }
        });
        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.gravity = Gravity.TOP;
            lp.y = (int) (24 * getResources().getDisplayMetrics().density);
            win.setAttributes(lp);
        }
    }

    void askCredentialsForServer(final String host) {
        sharesHost = host;
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(48, 24, 48, 24);
        final EditText etUser = new EditText(this);
        etUser.setHint(R.string.browser_username);
        // v1-tv4 (TV keyboard, photo 8334): Enter must act as NEXT, not
        // a newline. The fields were multi-line by default, so the TV
        // on-screen keyboard's return key inserted a new line instead
        // of moving on. Username Enter -> Password field.
        etUser.setSingleLine(true);
        etUser.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        final EditText etPass = new EditText(this);
        etPass.setHint(R.string.browser_password);
        // Password Enter -> Connect (via the editor-action listener
        // below, which clicks the dialog's positive button).
        // 4.1 bug 3: setSingleLine(true) must come FIRST — it swaps
        // in the single-line transformation and silently dropped
        // the password masking set just before it, so the password
        // showed in plain text until "Show password" was toggled.
        etPass.setSingleLine(true);
        etPass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPass.setTransformationMethod(
                android.text.method.PasswordTransformationMethod.getInstance());
        etPass.setImeOptions(EditorInfo.IME_ACTION_DONE);
        // v9: "Show password" toggle + hint — the router password
        // contains : % ) characters that are easy to mistype blind, and
        // a single wrong character is an "Access denied" with no other
        // clue. The password is still read untrimmed (see below).
        final CheckBox cbShow = new CheckBox(this);
        cbShow.setText(R.string.browser_show_password);
        cbShow.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                int selStart = etPass.getSelectionStart();
                int selEnd = etPass.getSelectionEnd();
                etPass.setInputType(InputType.TYPE_CLASS_TEXT | (isChecked
                        ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                        : InputType.TYPE_TEXT_VARIATION_PASSWORD));
                etPass.setTransformationMethod(isChecked
                        ? android.text.method.HideReturnsTransformationMethod.getInstance()
                        : android.text.method.PasswordTransformationMethod.getInstance());
                int len = etPass.getText().length();
                etPass.setSelection(Math.max(0, Math.min(selStart, len)),
                        Math.max(0, Math.min(selEnd, len)));
            }
        });
        TextView hint = new TextView(this);
        // v1-tv4: generic wording — the old hint named "your router's
        // USB Sharing panel", which is specific to the author's router and
        // means nothing for any other server.
        hint.setText(R.string.browser_password_note);
        hint.setTextSize(13);
        layout.addView(etUser);
        layout.addView(etPass);
        layout.addView(cbShow);
        layout.addView(hint);
        // v1-tv4: generic wording — "(your router has a fixed one)"
        // is specific to the author's router; other servers have no fixed
        // router username, so the dialog must not say that.
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.browser_sign_in_title, host))
                .setMessage(R.string.browser_sign_in_msg)
                .setView(layout)
                .setPositiveButton(R.string.browser_connect, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        smbUser = etUser.getText().toString().trim();
                        smbPass = etPass.getText().toString(); // never trim a password
                        credGen = DataWipe.generation();
                        // v12: remember the login NOW (see SmbSetupActivity).
                        if (!smbUser.isEmpty()) {
                            new Prefs(BrowserActivity.this).saveServer(host, "", smbUser, smbPass);
                        }
                        openAfterSignIn(host);
                    }
                })
                .setNegativeButton(R.string.browser_guest, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        smbUser = "";
                        smbPass = "";
                        credGen = DataWipe.generation();
                        openAfterSignIn(host);
                    }
                })
                .show();
        // v1-tv4: Password Enter -> Connect. The editor-action listener
        // clicks the dialog's positive button, running exactly the
        // same code as tapping CONNECT.
        etPass.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                            && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    android.widget.Button positive =
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                    if (positive != null) positive.performClick();
                    return true;
                }
                return false;
            }
        });
        // v1-tv4: keep the dialog usable with the keyboard open — the
        // on-screen keyboard used to COVER the GUEST/CONNECT buttons
        // (photo 8328). Anchor the dialog to the top of the screen and
        // let the window pan, so the buttons stay above the keyboard.
        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.gravity = Gravity.TOP;
            lp.y = (int) (24 * getResources().getDisplayMetrics().density);
            win.setAttributes(lp);
        }
    }

    /** After sign-in (or Guest): open the server's shares when we are
     *  at a server root, otherwise retry the current folder with the
     *  new login. v12: the manual CONNECT flow lands in load() on a
     *  server root and must reach loadShares(), not just sit on an
     *  empty browser. */
    private void openAfterSignIn(String host) {
        // v15: the adapter still holds the onCreate credentials —
        // re-sync now, or thumbnails in the reloaded folder load as
        // guest and fail even though the user just signed in.
        syncAdapterCreds();
        // v2.5-phone: a batch COPY that waited on sign-in — retry
        // it now with the login just typed, on the side that needed
        // it (source or destination); a second failure reports
        // instead of asking again (allowSignInAsk=false). Only when
        // the flag says the pending items really came from the batch
        // copy flow.
        if (selection.pendingCopyItems != null && selection.pendingCopyBatchNeedsSignIn) {
            selection.pendingCopyBatchNeedsSignIn = false;
            if (FileCopier.SIDE_SOURCE.equals(selection.pendingCopySide)) {
                selection.pendingCopySrcUser = smbUser;
                selection.pendingCopySrcPass = smbPass;
            } else {
                selection.pendingCopyDestUser = smbUser;
                selection.pendingCopyDestPass = smbPass;
            }
            selection.copyItemsNow(false);
            return;
        }
        // v2.5-phone: a batch DELETE that waited on sign-in — retry
        // it now with the login just typed; a second failure reports
        // instead of asking again (allowSignInAsk=false). Only when
        // the flag says the pending items really came from the batch
        // delete flow.
        if (selection.pendingDeleteItems != null && selection.pendingDeleteBatchNeedsSignIn) {
            java.util.List<MediaItem> batch = selection.pendingDeleteItems;
            selection.pendingDeleteItems = null;
            selection.pendingDeleteBatchNeedsSignIn = false;
            selection.deleteItemsNow(batch, false);
            return;
        }
        // v2.4-phone: a copy that waited on sign-in — retry it now
        // with the login just typed, on the side that needed it
        // (source or destination); a second failure reports instead
        // of asking again (allowSignInAsk=false). Only when the
        // flag says the pending item really came from the copy flow.
        if (selection.pendingCopyItem != null && selection.pendingCopyNeedsSignIn) {
            MediaItem cp = selection.pendingCopyItem;
            selection.pendingCopyNeedsSignIn = false;
            if (FileCopier.SIDE_SOURCE.equals(selection.pendingCopySide)) {
                selection.pendingCopySrcUser = smbUser;
                selection.pendingCopySrcPass = smbPass;
            } else {
                selection.pendingCopyDestUser = smbUser;
                selection.pendingCopyDestPass = smbPass;
            }
            selection.copyFileNow(cp, false);
            return;
        }
        // v2.2-phone: a delete that waited on sign-in — retry it now
        // with the login just typed; a second failure reports instead
        // of asking again (allowSignInAsk=false). Only when the flag
        // says the pending item really came from the delete flow.
        if (selection.pendingDeleteItem != null && selection.pendingDeleteNeedsSignIn) {
            MediaItem del = selection.pendingDeleteItem;
            selection.pendingDeleteItem = null;
            selection.pendingDeleteNeedsSignIn = false;
            selection.deleteFileNow(del, false);
            return;
        }
        // v1.4: an APK was tapped with no login on file — the dialog
        // above just supplied one (or Guest). Carry on with the
        // install now, with the login just typed; the folder is
        // already showing, so no list reload is needed.
        if (pendingApkItem != null) {
            MediaItem apk = pendingApkItem;
            pendingApkItem = null;
            ApkInstaller.promptInstall(this, apk, smbUser, smbPass, smb);
            return;
        }
        if (!sharesHost.isEmpty() || SmbClient.isServerRoot(currentUri)) {
            showingShares = true;
            if (!pickMode) ((TextView) findViewById(R.id.tvTitle)).setText(
                    getString(R.string.browser_shares_on, host));
            loadShares(host);
        } else {
            load();
        }
    }

    void loadShares(final String host) {
        loading = true;
        final int gen = ++listingGen;
        final String fUser = smbUser, fPass = smbPass;
        sharePromptShown = false;
        if (btnSignIn != null) btnSignIn.setVisibility(View.GONE);
        new Thread(new Runnable() {
            @Override public void run() {
                // v12 safety net: never let a listing failure crash the app.
                // (Non-final locals — see load() above for why.)
                List<String> shares;
                String err;
                String diag;
                try {
                    shares = smb.listShares(BrowserActivity.this, host, fUser, fPass);
                    err = smb.lastError();
                    diag = smb.lastDiagnostics();
                } catch (Throwable t) {
                    shares = new ArrayList<>();
                    err = getString(R.string.browser_listing_failed);
                    diag = "unexpected error: " + String.valueOf(t.getMessage());
                }
                final List<String> fShares = shares;
                final String fErr = err;
                final String fDiag = diag;
                final List<MediaItem> items = new ArrayList<>();
                boolean showHidden = new Prefs(BrowserActivity.this).showNomediaVideos();
                for (String s : fShares) {
                    // Bug 2: dot shares follow the same hidden toggle.
                    if (!showHidden && s != null && s.startsWith(".")) continue;
                    items.add(new MediaItem(s, "smb://" + host + "/" + s + "/", true, true, 0));
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        // v3.4: the screen may have closed while the work ran.
                        if (isFinishing() || isDestroyed()) return;
                        // R4: a newer listing started meanwhile — this
                        // result is stale and must not overwrite it.
                        if (gen != listingGen) return;
                        loading = false;
                        updateListBottomPadding();
                        adapter.setItems(items);
                        // 4.1.4: same open-at-top rule as load().
                        String sharesKey = "shares|" + host;
                        if (!sharesKey.equals(shownListingKey)) {
                            shownListingKey = sharesKey;
                            listView.scrollToPosition(0);
                        }
                        playback.updateLastPlayedChip(); // shares are folders — hides the chip
                        // v2.4-phone: in pick mode the shares list is
                        // not a folder — "Copy here" stays disabled.
                        if (pickMode) updateCopyHereButton();
                        emptyView.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                        if (!items.isEmpty()) {
                            // v5: credentials proved good — save them now.
                            // (Guest success saves nothing — saveServer
                            // skips empty usernames.)
                            guestFirstAttempt = false;
                            new Prefs(BrowserActivity.this).saveServer(host, "", smbUser, smbPass);
                        }
                        if (items.isEmpty() && fErr != null && !fErr.isEmpty()) {
                            // v13: SHORT error on screen; the full
                            // diagnostics wall lives behind Details.
                            showListingError(fErr, fDiag, false);
                            // v11 fix 1: same bridge flaw as setup —
                            // the old gate only prompted on "denied",
                            // but a guest attempt that got an empty
                            // list ends in "Connected … did not list
                            // any shares", so no dialog ever appeared.
                            // Now ANY failure where credentials were
                            // not yet tried offers sign-in, and the
                            // "Sign in" button stays visible for a
                            // retry after the dialog is dismissed.
                            boolean credsTried = smbUser != null && !smbUser.isEmpty();
                            boolean needsCreds = smb.lastNeedsCredentials()
                                    || guestFirstAttempt || !credsTried
                                    || fErr.toLowerCase().contains("denied");
                            if (btnSignIn != null) btnSignIn.setVisibility(View.VISIBLE); // any failed listing: Sign in is always offered (v11 fix 1)
                            if (needsCreds && !credPromptShown) {
                                credPromptShown = true;
                                if (guestFirstAttempt) {
                                    guestFirstAttempt = false;
                                } else if (smb.lastProvenAuthFailure()) {
                                    // v13: only a PROVEN credential
                                    // rejection wipes a saved login —
                                    // an "empty" listing or "share not
                                    // found" must never do it (the v12
                                    // recording showed the saved login
                                    // vanishing after a failed folder
                                    // open that was not an auth failure).
                                    // 4.5.0: credential-only removal
                                    // (saved login + libVLC keystore),
                                    // NOT the Forget total wipe — a
                                    // changed password must not delete
                                    // history/favourites. Sequenced
                                    // before the re-prompt so it can
                                    // never delete the login the user
                                    // is about to type.
                                    smbUser = "";
                                    smbPass = "";
                                    if (adapter != null) adapter.setSmbCreds("", "");
                                    new Thread(new Runnable() {
                                        @Override public void run() {
                                            DataWipe.forgetCredentialsOnly(
                                                    BrowserActivity.this, host);
                                            runOnUiThread(new Runnable() {
                                                @Override public void run() {
                                                    if (!isFinishing() && !isDestroyed()) {
                                                        askCredentialsForServer(host);
                                                    }
                                                }
                                            });
                                        }
                                    }).start();
                                    return;
                                }
                                askCredentialsForServer(host);
                            }
                            // v2.5.6: the server answered but listed no
                            // shares and no share name is saved for it
                            // (needsCreds is false here — credentials
                            // WERE tried, so this is not a sign-in
                            // problem). Offer a share-name field once:
                            // the name is saved and the listing retries
                            // with it. Never guessed, never hardcoded.
                            if (!needsCreds && smb.lastNeedsShareName() && !sharePromptShown) {
                                sharePromptShown = true;
                                askShareNameForServer(host);
                            }
                        } else {
                            emptyView.setText(R.string.browser_nothing_here);
                        }
                    }
                });
            }
        }).start();
    }

    /** v13: show a SHORT error in the empty view; the full diagnostics
     *  wall is stored for the Details button — never dumped on screen
     *  (the user asked for simple, not huge long lines). Call on the
     *  UI thread. */
    private void showListingError(String shortText, String details, boolean showSignInHint) {
        lastErrorDetails = details;
        String text = shortText;
        if (showSignInHint) text += "\n" + getString(R.string.browser_sign_in_retry_hint);
        emptyView.setText(text);
        if (btnDetails != null) {
            btnDetails.setVisibility(
                    details != null && !details.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    /** 4.1 bug 14: in portrait the sort button shows the short
     *  label ("A–Z", not "Name A–Z") so the Last-played pill can
     *  never squeeze it into a truncated fragment; landscape keeps
     *  the full label. The content description always reads full. */
    private void updateSortButtonLabel() {
        android.widget.Button btn = findViewById(R.id.btnSort);
        if (btn == null || btn.getVisibility() != View.VISIBLE) return;
        int order = ItemSource.clampSort(new Prefs(this).folderSort());
        boolean portrait = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_PORTRAIT;
        btn.setText(portrait ? ItemSource.SORT_LABELS_SHORT[order]
                : ItemSource.SORT_LABELS[order]);
        btn.setContentDescription(getString(R.string.sort_title) + ": "
                + getString(ItemSource.SORT_LABELS[order]));
    }

    private void bindSortButton() {
        final android.widget.Button btn = findViewById(R.id.btnSort);
        if (btn == null) return;
        if (mode != MODE_INTERNAL && mode != MODE_SMB) { btn.setVisibility(View.GONE); return; }
        final Prefs p = new Prefs(this);
        btn.setVisibility(View.VISIBLE);
        updateSortButtonLabel();
        btn.setOnClickListener(v -> {
            // Newest / Oldest need file dates — local folders only.
            final int[] orders = mode == MODE_SMB
                    ? new int[]{ItemSource.SORT_NAME, ItemSource.SORT_NAME_DESC, ItemSource.SORT_LARGEST}
                    : new int[]{ItemSource.SORT_NAME, ItemSource.SORT_NAME_DESC,
                        ItemSource.SORT_NEWEST, ItemSource.SORT_OLDEST, ItemSource.SORT_LARGEST};
            String[] names = new String[orders.length];
            int checked = 0;
            for (int i = 0; i < orders.length; i++) {
                names[i] = getString(ItemSource.SORT_LABELS[orders[i]]);
                if (orders[i] == ItemSource.clampSort(p.folderSort())) checked = i;
            }
            new android.app.AlertDialog.Builder(this)
                    .setTitle(R.string.sort_title)
                    .setSingleChoiceItems(names, checked, (d, which) -> {
                        d.dismiss();
                        final int order = orders[which];
                        p.setFolderSort(order);
                        updateSortButtonLabel();
                        final List<MediaItem> items = new ArrayList<>(adapter.getItems());
                        // R4: a re-sort is a listing too — if a newer
                        // load started meanwhile, drop this result.
                        final int gen = ++listingGen;
                        new Thread(() -> {
                            ItemSource.sortItems(items, order);
                            runOnUiThread(() -> {
                                if (isFinishing() || isDestroyed()) return;
                                if (gen != listingGen) return;
                                adapter.setItems(items);
                                listView.scrollToPosition(0);
                            });
                        }).start();
                    })
                    .setNegativeButton(R.string.browser_cancel, null)
                    .show();
        });
    }

    /** v4.0: naturalCompare now lives in ItemSource — this
     *  delegate keeps VideoIndex's BrowserActivity.naturalCompare
     *  call working unchanged. */
    static int naturalCompare(String a, String b) {
        return ItemSource.naturalCompare(a, b);
    }

}
