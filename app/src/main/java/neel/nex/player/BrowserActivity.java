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
import java.util.Set;

/**
 * Folder browser — internal storage, Local Network (SMB servers/shares) and
 * SMB shares. List + grid views, local thumbnails, next-episode
 * auto-highlight, pin-to-home favourites. v8: the blurred glimpse header
 * is DELETED (it was a 140dp band that showed a black cached frame —
 * "why does it exist?" — it served no purpose the list itself does not).
 */
public class BrowserActivity extends AppCompatActivity {
    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_URI = "uri";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_SMB_USER = "smb_user";
    public static final String EXTRA_SMB_PASS = "smb_pass";
    /** v2.4-phone: launch this browser as a DESTINATION picker for
     *  a file copy (EXTRA_PICK_MODE=true). The picker navigates
     *  in-place (no new activities per folder), shows only folders,
     *  and returns the chosen folder via setResult — see
     *  EXTRA_DEST_* below. The caller starts it with
     *  startActivityForResult(REQ_PICK_DEST). */
    public static final String EXTRA_PICK_MODE = "pick_mode";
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
    private static final int REQ_PICK_DEST = 2103;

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

    private int mode;
    private String currentUri;
    private String smbUser = "", smbPass = "";
    /** v1.4: APK tapped while no login was on file for its server —
     *  the sign-in dialog is showing; when it closes, install this
     *  APK with the login just typed instead of reloading the list. */
    private MediaItem pendingApkItem = null;
    /** v2.2-phone: same shape for a DELETE that needs a login first —
     *  the sign-in dialog is showing; when it closes, delete this
     *  file with the login just typed (allowSignInAsk=false, so a
     *  second failure reports instead of looping dialogs). */
    private MediaItem pendingDeleteItem = null;
    /** v2.2-phone: true ONLY when pendingDeleteItem was set by the
     *  delete flow's onNeedsSignIn (not by a plain long-press). The
     *  sign-in resume in openAfterSignIn consumes the pending delete
     *  only when this is true — a stale long-press pending item must
     *  never delete a file as a side effect of an unrelated sign-in. */
    private boolean pendingDeleteNeedsSignIn = false;
    /** v2.4-phone: a COPY that is waiting on the destination
     *  picker (user has not chosen a folder yet) or on a sign-in.
     *  Source login is snapshotted at copy start so a later
     *  sign-in for the DESTINATION side cannot overwrite it (the
     *  activity's smbUser/smbPass fields hold whichever login was
     *  typed last). pendingCopySide says which side needed the
     *  sign-in ("source" / "destination", FileCopier constants);
     *  pendingCopyNeedsSignIn is true ONLY when the pending copy
     *  really came from the copy flow's onNeedsSignIn. */
    private MediaItem pendingCopyItem = null;
    private String pendingCopySrcUser = "", pendingCopySrcPass = "";
    private String pendingCopyDestUri = null;
    private boolean pendingCopyDestIsSmb = false;
    private String pendingCopyDestUser = "", pendingCopyDestPass = "";
    private String pendingCopyDestTitle = "";
    private boolean pendingCopyNeedsSignIn = false;
    private String pendingCopySide = "";
    /** v2.5-phone: multi-select state — the URIs selected in THIS
     *  folder's activity (selection lives in one folder only;
     *  opening a subfolder is a new activity with no selection). */
    private final java.util.LinkedHashSet<String> selectedUris = new java.util.LinkedHashSet<>();
    private boolean selectionMode = false;
    /** v2.5-phone: a batch DELETE that is waiting on sign-in or a
     *  permission — same shape as the single-item pendings. */
    private java.util.List<MediaItem> pendingDeleteItems = null;
    private boolean pendingDeleteBatchNeedsSignIn = false;
    /** v2.5-phone: a batch COPY that is waiting on the destination
     *  picker, a sign-in or a permission. pendingCopyItem is the
     *  single file of a v2.4-style copy (one file, no folders);
     *  pendingCopyItems is the whole selection otherwise. */
    private java.util.List<MediaItem> pendingCopyItems = null;
    private boolean pendingCopyBatchNeedsSignIn = false;
    /** v2.5-phone: the indeterminate "Deleting…" dialog while a
     *  batch delete runs (the batch itself has no progress UI). */
    private android.app.ProgressDialog batchDeleteProgress = null;
    /** v2.4-phone: pick mode — this activity IS the destination
     *  picker for a copy. Navigation is in-place (see pickStack),
     *  only folders are shown, and the "Copy here" button returns
     *  the current folder as the destination. */
    private boolean pickMode = false;
    /** v2.4-phone: pick-mode root state — the three-way root
     *  (Internal / Local Network / USB) or the USB volume list.
     *  Both are shown by loadItems() instead of a real listing. */
    private boolean pickRoot = false;
    private boolean pickUsbList = false;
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
    private MediaAdapter adapter;
    private ThumbnailLoader thumbs;
    private HistoryStore history;
    /** v2.5.8-phone: All Videos search — the full unfiltered list
     *  (set on every load) and the live query. Filtering never
     *  re-scans the disk; it filters this list. */
    private List<MediaItem> allVideosFull = null;
    private String searchQuery = "";
    private final SmbClient smb = new SmbClient();
    private RecyclerView listView;
    private TextView emptyView;
    private boolean showingShares = false;
    /** True while the current share listing is a guest-first attempt —
     *  an auth failure on it means "ask for credentials", not "give up". */
    private boolean guestFirstAttempt = false;
    private String sharesHost = "";
    /** Only auto-prompt for credentials once per server, so a wrong password cannot loop dialogs. */
    private boolean credPromptShown = false;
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
    /** v1-tv3: the "Last played" chip (null only if the layout has
     *  no chip view — the phone layout has one since v2.1-phone). */
    private View lastPlayedChip;
    /** v1-tv3: the item the chip currently points at, if any. */
    private MediaItem lastPlayedItem;
    /** v1.3: URI of the video just opened in the player.
     *  When the user comes back to this folder, the next episode in
     *  this folder is offered once (see maybeShowUpNext). Cleared the
     *  first time the reloaded list is shown after the return — so the
     *  offer appears at most once per return, and never when a folder
     *  is simply opened. Set only for videos (never APKs/audio). */
    private String returningFromPlayerUri = null;
    /** v2.0: USB mount/unmount monitor — if the volume this folder
     *  lives on is unplugged, go back Home instead of showing a
     *  dead folder. Registered in onResume, unregistered in onPause. */
    private BroadcastReceiver usbReceiver;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_browser);
        Intent intent = getIntent();
        mode = intent.getIntExtra(EXTRA_MODE, MODE_INTERNAL);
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
        thumbs = new ThumbnailLoader(this);
        adapter = new MediaAdapter(history, thumbs, new MediaAdapter.Listener() {
            @Override public void onClick(MediaItem item) { onItemClick(item); }
            @Override public void onLongClick(MediaItem item) { onItemLongClick(item); }
        });
        adapter.setSmbCreds(smbUser, smbPass);
        listView.setLayoutManager(new LinearLayoutManager(this));
        listView.setAdapter(adapter);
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
        lastPlayedChip = findViewById(R.id.lastPlayedChip);
        if (lastPlayedChip != null) {
            lastPlayedChip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (lastPlayedItem != null) onItemClick(lastPlayedItem);
                }
            });
        }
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
                                            ClipData.newPlainText("NexPlayer diagnostics",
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
                if (selectionMode) { exitSelectionMode(); return; }
                // v2.4-phone: in pick mode Back walks UP one folder
                // level (or cancels at the root) instead of leaving.
                if (pickMode) { onPickBack(); return; }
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
            findViewById(R.id.btnSearch).setVisibility(View.VISIBLE);
            findViewById(R.id.btnSearch).setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { toggleSearchRow(); }
            });
            final android.widget.EditText etSearch = findViewById(R.id.etSearch);
            etSearch.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
                @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
                @Override public void afterTextChanged(Editable s) {
                    searchQuery = s == null ? "" : s.toString();
                    applySearchFilter();
                }
            });
            etSearch.setOnEditorActionListener(new TextView.OnEditorActionListener() {
                @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent e) {
                    if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                        hideKeyboard();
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
            @Override public void onClick(View v) { exitSelectionMode(); }
        });
        findViewById(R.id.btnSelAll).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleSelectAll(); }
        });
        findViewById(R.id.btnSelDelete).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { deleteSelection(); }
        });
        findViewById(R.id.btnSelCopy).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { copySelection(); }
        });
        // v2.4-phone: pick mode — the destination picker for a copy.
        // No view-mode / pin / Last-played chip here (this is not a
        // media folder); the "Copy here" button returns the current
        // folder as the destination. The root shows the three
        // storages instead of a real listing.
        pickMode = intent.getBooleanExtra(EXTRA_PICK_MODE, false);
        if (pickMode) {
            pickRoot = PICK_ROOT_URI.equals(currentUri);
            findViewById(R.id.btnViewMode).setVisibility(View.GONE);
            findViewById(R.id.btnPin).setVisibility(View.GONE);
            if (lastPlayedChip != null) lastPlayedChip.setVisibility(View.GONE);
            android.widget.Button btnCopyHere = findViewById(R.id.btnCopyHere);
            if (btnCopyHere != null) {
                btnCopyHere.setVisibility(View.VISIBLE);
                btnCopyHere.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { onPickConfirm(); }
                });
            }
            if (pickRoot) {
                ((TextView) findViewById(R.id.tvTitle))
                        .setText(R.string.copy_pick_title);
            }
        }
        updatePinButton();
        if (pickMode) updateCopyHereButton();
        load();
    }

    /** v2.4-phone: system Back in pick mode — walk up one folder
     *  level, or cancel the picker at the root. Normal mode keeps
     *  the default (finish). v2.5-phone: in selection mode Back
     *  leaves selection first. */
    @Override public void onBackPressed() {
        if (selectionMode) { exitSelectionMode(); return; }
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
        if (requestCode == FileDeleter.REQ_DELETE_STORAGE && pendingDeleteItem != null
                && !pendingDeleteNeedsSignIn) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            final MediaItem item = pendingDeleteItem;
            pendingDeleteItem = null;
            pendingDeleteNeedsSignIn = false;
            if (granted) {
                deleteFileNow(item, false);
            }
        }
        // v2.5-phone: a batch DELETE that waited on the storage
        // permission (Android 8 and below only). Granted: carry on
        // with the batch. Denied: nothing is deleted.
        if (requestCode == FileDeleter.REQ_DELETE_STORAGE && pendingDeleteItems != null
                && !pendingDeleteBatchNeedsSignIn) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            final java.util.List<MediaItem> batch = pendingDeleteItems;
            pendingDeleteItems = null;
            pendingDeleteBatchNeedsSignIn = false;
            if (granted) {
                deleteItemsNow(batch, false);
            }
        }
        // v2.4-phone: a copy that waited on the storage permission
        // (Android 8 and below only — Android 10+ uses the
        // all-files settings screen, which has no result callback).
        // Granted: carry on with the copy. Denied: nothing is
        // copied, and the user can long-press Copy again.
        if (requestCode == FileCopier.REQ_COPY_STORAGE && pendingCopyItem != null
                && !pendingCopyNeedsSignIn) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            final MediaItem item = pendingCopyItem;
            if (granted) {
                copyFileNow(item, true);
            } else {
                pendingCopyItem = null;
            }
        }
        // v2.5-phone: a batch COPY that waited on the storage
        // permission (Android 8 and below only). Granted: carry on
        // with the batch. Denied: nothing is copied.
        if (requestCode == FileCopier.REQ_COPY_STORAGE && pendingCopyItems != null
                && pendingCopyItem == null && !pendingCopyBatchNeedsSignIn) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            if (granted) {
                copyItemsNow(true);
            } else {
                pendingCopyItems = null;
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
        if (requestCode != REQ_PICK_DEST) return;
        if (resultCode != Activity.RESULT_OK || data == null
                || pendingCopyItems == null || pendingCopyItems.isEmpty()) {
            pendingCopyItems = null;
            pendingCopyItem = null;
            return;
        }
        pendingCopyDestUri = data.getStringExtra(EXTRA_DEST_URI);
        pendingCopyDestIsSmb = data.getBooleanExtra(EXTRA_DEST_IS_SMB, false);
        pendingCopyDestUser = data.getStringExtra(EXTRA_DEST_USER);
        pendingCopyDestPass = data.getStringExtra(EXTRA_DEST_PASS);
        pendingCopyDestTitle = data.getStringExtra(EXTRA_DEST_TITLE);
        if (pendingCopyDestUser == null) pendingCopyDestUser = "";
        if (pendingCopyDestPass == null) pendingCopyDestPass = "";
        if (pendingCopyDestTitle == null || pendingCopyDestTitle.isEmpty()) {
            pendingCopyDestTitle = pendingCopyDestUri;
        }
        if (pendingCopyDestUri == null || pendingCopyDestUri.isEmpty()) {
            pendingCopyItems = null;
            pendingCopyItem = null;
            return;
        }
        if (pendingCopyItems.size() == 1 && !pendingCopyItems.get(0).isDirectory) {
            pendingCopyItem = pendingCopyItems.get(0);
            copyFileNow(pendingCopyItem, true);
        } else {
            pendingCopyItem = null;
            copyItemsNow(true);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        // v15: the adapter's SMB credentials go stale after a sign-in
        // in this activity (askCredentialsForServer updates the
        // fields but the adapter kept the onCreate values — thumbnails
        // then loaded as guest and failed). Re-sync on every resume.
        syncAdapterCreds();
        updatePinButton();
        // Refresh badges (watched/resume) after coming back from the player.
        load();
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
            File primary = Environment.getExternalStorageDirectory();
            if (cur.getCanonicalPath().startsWith(primary.getCanonicalPath())) return;
        } catch (Exception ignored) {}
        if (!cur.exists()) {
            Toast.makeText(this, "USB storage removed", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    /** v15: push the activity's current SMB credentials into the
     *  adapter, so thumbnails load with the login the user just
     *  signed in with — not the empty values from onCreate. */
    private void syncAdapterCreds() {
        if (adapter != null) adapter.setSmbCreds(smbUser, smbPass);
    }

    private void toggleViewMode() {
        if (adapter.getMode() == MediaAdapter.MODE_LIST) {
            adapter.setMode(MediaAdapter.MODE_GRID);
            listView.setLayoutManager(new GridLayoutManager(this, 2));
            ((android.widget.ImageButton) findViewById(R.id.btnViewMode)).setImageResource(R.drawable.ic_list);
        } else {
            adapter.setMode(MediaAdapter.MODE_LIST);
            listView.setLayoutManager(new LinearLayoutManager(this));
            ((android.widget.ImageButton) findViewById(R.id.btnViewMode)).setImageResource(R.drawable.ic_grid);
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
        if (prefs.isFavorite(entry)) {
            prefs.removeFavorite(entry);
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
                added ? "Added to favorites" : "Removed from favorites",
                Toast.LENGTH_SHORT).show();
    }

    /** v15: the star shows its state — filled blue when this folder
     *  is pinned, outline when it is not. (ic_star was always the
     *  filled blue star, so pinned and unpinned looked identical.) */
    private void updatePinButton() {
        android.widget.ImageButton star = findViewById(R.id.btnPin);
        if (star == null || currentUri == null) return;
        String title = ((TextView) findViewById(R.id.tvTitle)).getText().toString();
        boolean pinned = new Prefs(this).isFavorite(title + "|" + currentUri);
        star.setImageResource(pinned ? R.drawable.ic_star : R.drawable.ic_star_outline);
        star.setContentDescription(pinned ? "Remove from favorites" : "Pin to home");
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
            new AlertDialog.Builder(this)
                    .setTitle("Saved login")
                    .setMessage("Saved login for " + host + ".")
                    .setPositiveButton("Forget login", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            new Prefs(BrowserActivity.this).removeServer(host);
                            load();
                        }
                    })
                    .setNegativeButton("Sign in as different user", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            askCredentialsForServer(host);
                        }
                    })
                    .setNeutralButton("Cancel", null)
                    .show();
            return;
        }
        // v2.5-phone: the server list, the shares list (share roots)
        // and the scan row are not selectable — long-press does
        // nothing on them. Only real folder contents can be selected.
        if (!isSelectable(item)) return;
        enterSelectionMode();
        toggleSelection(item);
    }

    /** v2.2-phone: run the delete itself (after confirm + permission +
     *  sign-in), with the shared listener below. */
    private void deleteFileNow(final MediaItem item, boolean allowSignInAsk) {
        FileDeleter.deleteNow(this, item, currentUri, smb, smbUser, smbPass,
                allowSignInAsk, deleteListener());
    }

    /** v2.2-phone: the delete callbacks. Success: the row is gone —
     *  re-list the folder so badges/chip/Up-next re-sync, and clear
     *  the Up-next return flag if the deleted file was the one just
     *  played. Failure: the REAL reason, in a dialog, never a toast
     *  the user might miss. Sign-in needed: ask once (pendingDelete
     *  flow — openAfterSignIn retries with the login just typed). */
    private FileDeleter.Listener deleteListener() {
        return new FileDeleter.Listener() {
            @Override public void onDeleted(MediaItem item) {
                pendingDeleteItem = null;
                pendingDeleteNeedsSignIn = false;
                if (item.uri != null && item.uri.equals(returningFromPlayerUri)) {
                    returningFromPlayerUri = null;
                }
                Toast.makeText(BrowserActivity.this,
                        "Deleted " + item.name, Toast.LENGTH_SHORT).show();
                load();
            }
            @Override public void onFailed(MediaItem item, String reason) {
                pendingDeleteItem = null;
                pendingDeleteNeedsSignIn = false;
                // v2.5-phone: a partial folder delete leaves some
                // entries behind — reload so the list shows what is
                // actually still there (harmless for a failed file
                // delete too).
                load();
                new AlertDialog.Builder(BrowserActivity.this)
                        .setTitle(R.string.delete_failed_title)
                        .setMessage(reason)
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
            }
            @Override public void onNeedsSignIn(MediaItem item) {
                pendingDeleteItem = item;
                pendingDeleteNeedsSignIn = true;
                askCredentialsForServer(SmbClient.hostOf(item.uri));
            }
        };
    }

    /** v2.4-phone: start a COPY — snapshot the SOURCE login (the
     *  destination picker will overwrite the activity's smbUser /
     *  smbPass fields with the DESTINATION login while navigating,
     *  and the copy must not lose the source one), then open the
     *  destination picker. The copy itself runs in onActivityResult
     *  once a folder is picked. v2.5-phone: the copy is a LIST now
     *  (the whole selection) — one file still takes the v2.4
     *  single-file path there, anything else takes the batch path. */
    private void startCopyFlow(java.util.List<MediaItem> items) {
        pendingCopyItems = new java.util.ArrayList<>(items);
        pendingCopyItem = null;
        pendingCopySrcUser = smbUser;
        pendingCopySrcPass = smbPass;
        pendingCopyDestUri = null;
        pendingCopyDestIsSmb = false;
        pendingCopyDestUser = "";
        pendingCopyDestPass = "";
        pendingCopyDestTitle = "";
        pendingCopyNeedsSignIn = false;
        pendingCopyBatchNeedsSignIn = false;
        pendingCopySide = "";
        Intent i = new Intent(this, BrowserActivity.class);
        i.putExtra(EXTRA_PICK_MODE, true);
        i.putExtra(EXTRA_URI, PICK_ROOT_URI);
        i.putExtra(EXTRA_TITLE, getString(R.string.copy_pick_title));
        startActivityForResult(i, REQ_PICK_DEST);
    }

    /** v2.5-phone: run the batch copy itself (after the destination
     *  was picked, the permission was granted, or a sign-in supplied
     *  the missing login), with the shared listener below. */
    private void copyItemsNow(boolean allowSignInAsk) {
        if (pendingCopyItems == null || pendingCopyItems.isEmpty()) return;
        FileCopier.startCopyItems(this, pendingCopyItems, currentUri,
                pendingCopySrcUser, pendingCopySrcPass,
                pendingCopyDestUri, pendingCopyDestIsSmb,
                pendingCopyDestUser, pendingCopyDestPass,
                pendingCopyDestTitle, smb, allowSignInAsk, batchCopyListener());
    }

    /** v2.5-phone: the batch copy callbacks. Success: toast naming
     *  the folder the items landed in, selection cleared. Failure
     *  (or a skip): an honest summary — how many went, what failed
     *  and why, what was skipped — never a plain toast the user
     *  might miss. Sign-in needed: ask once for the side that needs
     *  it (openAfterSignIn retries with the login just typed).
     *  Cancelled: a plain toast, nothing copied. */
    private FileCopier.BatchListener batchCopyListener() {
        return new FileCopier.BatchListener() {
            @Override public void onFinished(int copied, java.util.List<String> failures,
                                             java.util.List<String> skipped) {
                restoreSourceCreds();
                final int total = pendingCopyItems == null ? copied : pendingCopyItems.size();
                final String destTitle = pendingCopyDestTitle;
                pendingCopyItems = null;
                pendingCopyBatchNeedsSignIn = false;
                exitSelectionMode();
                if (failures.isEmpty() && skipped.isEmpty()) {
                    Toast.makeText(BrowserActivity.this,
                            getString(R.string.sel_copied, copied, destTitle),
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                StringBuilder msg = new StringBuilder();
                msg.append(getString(R.string.sel_copy_partial_title, copied, total));
                if (!skipped.isEmpty()) {
                    msg.append("\n\nSkipped: ");
                    for (int i = 0; i < skipped.size(); i++) {
                        if (i > 0) msg.append(", ");
                        msg.append(skipped.get(i));
                    }
                }
                if (!failures.isEmpty()) {
                    msg.append("\n\n");
                    for (int i = 0; i < failures.size(); i++) {
                        if (i > 0) msg.append("\n");
                        msg.append("• ").append(failures.get(i));
                    }
                }
                new AlertDialog.Builder(BrowserActivity.this)
                        .setTitle(R.string.copy_failed_title)
                        .setMessage(msg.toString())
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
            }
            @Override public void onNeedsSignIn(String side) {
                pendingCopySide = side;
                pendingCopyBatchNeedsSignIn = true;
                String host;
                if (FileCopier.SIDE_SOURCE.equals(side)) {
                    host = SmbClient.hostOf(pendingCopyItems.get(0).uri);
                } else {
                    host = SmbClient.hostOf(pendingCopyDestUri);
                }
                askCredentialsForServer(host);
            }
            @Override public void onCancelled() {
                restoreSourceCreds();
                pendingCopyItems = null;
                pendingCopyBatchNeedsSignIn = false;
                Toast.makeText(BrowserActivity.this,
                        R.string.copy_cancelled, Toast.LENGTH_SHORT).show();
            }
        };
    }

    /** v2.5-phone: run a batch DELETE (the whole selection) with
     *  the shared listener below. The indeterminate "Deleting…"
     *  dialog shows while the batch runs — FileDeleter.deleteItems
     *  returns false when the batch did NOT start (it bounced to a
     *  permission or sign-in ask instead), and then no dialog shows.
     *  If the current folder itself was deleted... it cannot be —
     *  items are always children of this folder — but if the video
     *  just played was inside a deleted folder, its Up-next return
     *  flag is cleared so no offer points at a gone file. */
    private void deleteItemsNow(final java.util.List<MediaItem> items, boolean allowSignInAsk) {
        pendingDeleteItems = new java.util.ArrayList<>(items);
        pendingDeleteBatchNeedsSignIn = false;
        if (returningFromPlayerUri != null) {
            for (MediaItem it : items) {
                if (returningFromPlayerUri.startsWith(
                        it.isSmb ? SmbClient.stripCredentials(it.uri) : it.uri)) {
                    returningFromPlayerUri = null;
                    break;
                }
            }
        }
        boolean started = FileDeleter.deleteItems(this, items, currentUri, smb,
                smbUser, smbPass, allowSignInAsk, batchDeleteListener());
        if (started) showBatchDeleteProgress();
    }

    /** v2.5-phone: the batch delete callbacks. Success: the rows
     *  are gone — reload so badges/chip/Up-next re-sync. Partial:
     *  an honest summary dialog ("Deleted X of N items" + the real
     *  reasons). Sign-in needed: ask once (openAfterSignIn retries
     *  with the login just typed). */
    private FileDeleter.BatchListener batchDeleteListener() {
        return new FileDeleter.BatchListener() {
            @Override public void onFinished(int deleted, java.util.List<String> failures) {
                dismissBatchDeleteProgress();
                final int total = pendingDeleteItems == null ? deleted : pendingDeleteItems.size();
                pendingDeleteItems = null;
                pendingDeleteBatchNeedsSignIn = false;
                exitSelectionMode();
                load();
                if (failures.isEmpty()) {
                    Toast.makeText(BrowserActivity.this,
                            getString(R.string.sel_deleted, deleted),
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                StringBuilder msg = new StringBuilder();
                msg.append(getString(R.string.sel_delete_partial_title, deleted, total));
                msg.append("\n\n");
                for (int i = 0; i < failures.size(); i++) {
                    if (i > 0) msg.append("\n");
                    msg.append("• ").append(failures.get(i));
                }
                new AlertDialog.Builder(BrowserActivity.this)
                        .setTitle(R.string.delete_failed_title)
                        .setMessage(msg.toString())
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
            }
            @Override public void onNeedsSignIn() {
                dismissBatchDeleteProgress();
                pendingDeleteBatchNeedsSignIn = true;
                String host = "";
                if (pendingDeleteItems != null && !pendingDeleteItems.isEmpty()) {
                    host = SmbClient.hostOf(pendingDeleteItems.get(0).uri);
                }
                askCredentialsForServer(host);
            }
        };
    }

    private void showBatchDeleteProgress() {
        dismissBatchDeleteProgress();
        batchDeleteProgress = new android.app.ProgressDialog(this);
        batchDeleteProgress.setMessage(getString(R.string.delete_progress));
        batchDeleteProgress.setIndeterminate(true);
        batchDeleteProgress.setCancelable(false);
        batchDeleteProgress.show();
    }

    private void dismissBatchDeleteProgress() {
        if (batchDeleteProgress != null) {
            try { batchDeleteProgress.dismiss(); } catch (Exception ignored) {}
            batchDeleteProgress = null;
        }
    }

    // ---------------------------------------------------------------
    // v2.5-phone: MULTI-SELECT. Long-press enters selection mode
    // (files AND folders, mixed); taps toggle; the bar shows the
    // count + Select all / Deselect all + Delete + Copy. Back (or
    // the X) leaves selection mode. Selecting is not playing, not
    // favouriting, not resuming — it only marks items for Delete
    // or Copy. Selection lives in ONE folder's activity: opening a
    // subfolder is a new activity with no selection, and a reload
    // prunes it to the items still present (see load()).
    // ---------------------------------------------------------------

    /** v2.5-phone: can this row be selected at all? Server rows,
     *  share roots, the scan row and storage roots are never
     *  selectable (they are not deletable either). Everything else
     *  in a real folder — files and folders — can. */
    private boolean isSelectable(MediaItem item) {
        if (item == null || item.uri == null) return false;
        if (item.uri.startsWith("nexplayer://")) return false;
        if (mode == MODE_LOCAL) return false; // server list + shares list
        if (mode == MODE_SMB && SmbClient.isServerRoot(currentUri)) return false; // shares list
        return !FileDeleter.isStorageRoot(this, item);
    }

    private void enterSelectionMode() {
        if (selectionMode) return;
        selectionMode = true;
        updateSelectionBar();
    }

    /** v2.5-phone: leave selection mode — nothing stays selected.
     *  Safe to call when not selecting (a no-op then, except the
     *  adapter clear, which is also harmless). */
    private void exitSelectionMode() {
        selectionMode = false;
        selectedUris.clear();
        if (adapter != null) adapter.clearSelection();
        updateSelectionBar();
    }

    private void toggleSelection(MediaItem item) {
        if (item == null || item.uri == null) return;
        if (selectedUris.contains(item.uri)) {
            selectedUris.remove(item.uri);
            adapter.setItemSelected(item.uri, false);
        } else {
            selectedUris.add(item.uri);
            adapter.setItemSelected(item.uri, true);
        }
        if (selectedUris.isEmpty()) exitSelectionMode();
        else updateSelectionBar();
    }

    /** v2.5-phone: Select all / Deselect all — every selectable
     *  item in THIS folder (files + folders mixed). When everything
     *  selectable is already selected, it deselects all instead. */
    private void toggleSelectAll() {
        if (allEligibleSelected()) {
            selectedUris.clear();
        } else {
            for (MediaItem it : adapter.getItems()) {
                if (isSelectable(it)) selectedUris.add(it.uri);
            }
        }
        adapter.setSelectedUris(selectedUris);
        if (selectedUris.isEmpty()) exitSelectionMode();
        else updateSelectionBar();
    }

    private boolean allEligibleSelected() {
        boolean any = false;
        for (MediaItem it : adapter.getItems()) {
            if (!isSelectable(it)) continue;
            any = true;
            if (!selectedUris.contains(it.uri)) return false;
        }
        return any;
    }

    /** v2.5-phone: refresh the bar (count + Select-all label) for
     *  the current selection. */
    private void updateSelectionBar() {
        android.view.View bar = findViewById(R.id.selectionBar);
        if (bar == null) return;
        bar.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        if (!selectionMode) return;
        TextView count = findViewById(R.id.tvSelCount);
        if (count != null) count.setText(getString(R.string.sel_count, selectedUris.size()));
        android.widget.Button all = findViewById(R.id.btnSelAll);
        if (all != null) {
            all.setText(allEligibleSelected()
                    ? R.string.sel_deselect_all : R.string.sel_select_all);
        }
    }

    /** v2.5-phone: after a reload, drop selected URIs that are no
     *  longer in this folder (deleted elsewhere, or a filter
     *  change) and leave selection mode if nothing is left. */
    private void pruneSelection() {
        if (!selectionMode) return;
        java.util.Set<String> present = new java.util.HashSet<>();
        for (MediaItem it : adapter.getItems()) present.add(it.uri);
        selectedUris.retainAll(present);
        adapter.setSelectedUris(selectedUris);
        if (selectedUris.isEmpty()) exitSelectionMode();
        else updateSelectionBar();
    }

    /** v2.5-phone: the selected items, in folder order. */
    private java.util.List<MediaItem> selectedItems() {
        java.util.List<MediaItem> out = new java.util.ArrayList<>();
        for (MediaItem it : adapter.getItems()) {
            if (selectedUris.contains(it.uri)) out.add(it);
        }
        return out;
    }

    /** v2.5-phone: Delete the whole selection — one confirm naming
     *  the count (and, for folders, that their contents go too),
     *  then the batch delete. */
    private void deleteSelection() {
        java.util.List<MediaItem> items = selectedItems();
        if (items.isEmpty()) return;
        int files = 0, folders = 0;
        for (MediaItem it : items) {
            if (it.isDirectory) folders++; else files++;
        }
        String msg = getString(R.string.sel_delete_confirm_msg,
                items.size(), files, folders);
        if (folders > 0) msg += "\n" + getString(R.string.sel_delete_confirm_folders);
        final java.util.List<MediaItem> batch = items;
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.sel_delete_confirm_title, items.size()))
                .setMessage(msg)
                .setPositiveButton(R.string.delete_button,
                        new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        deleteItemsNow(batch, true);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** v2.5-phone: Copy the whole selection — the destination
     *  picker once, then the batch copy into it. */
    private void copySelection() {
        java.util.List<MediaItem> items = selectedItems();
        if (items.isEmpty()) return;
        startCopyFlow(items);
    }

    /** v2.4-phone: run the copy itself (after the destination was
     *  picked, the permission was granted, or a sign-in supplied
     *  the missing login), with the shared listener below. */
    private void copyFileNow(final MediaItem item, boolean allowSignInAsk) {
        FileCopier.startCopy(this, item, currentUri,
                pendingCopySrcUser, pendingCopySrcPass,
                pendingCopyDestUri, pendingCopyDestIsSmb,
                pendingCopyDestUser, pendingCopyDestPass,
                pendingCopyDestTitle, smb, allowSignInAsk, copyListener());
    }

    /** v2.4-phone: the copy callbacks. Success: toast naming the
     *  folder it landed in — the file appears there when the user
     *  browses it. Failure: the REAL reason, in a dialog, never a
     *  toast the user might miss. Sign-in needed: ask once for the
     *  side that needs it (openAfterSignIn retries with the login
     *  just typed). Cancelled: a plain toast, nothing copied. */
    private FileCopier.Listener copyListener() {
        return new FileCopier.Listener() {
            @Override public void onCopied(String destUri, String destTitle) {
                restoreSourceCreds();
                pendingCopyItem = null;
                pendingCopyNeedsSignIn = false;
                Toast.makeText(BrowserActivity.this,
                        getString(R.string.copy_done, destTitle),
                        Toast.LENGTH_SHORT).show();
            }
            @Override public void onFailed(String reason) {
                restoreSourceCreds();
                pendingCopyItem = null;
                pendingCopyNeedsSignIn = false;
                new AlertDialog.Builder(BrowserActivity.this)
                        .setTitle(R.string.copy_failed_title)
                        .setMessage(reason)
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
            }
            @Override public void onNeedsSignIn(String side) {
                pendingCopySide = side;
                pendingCopyNeedsSignIn = true;
                String host;
                if (FileCopier.SIDE_SOURCE.equals(side)) {
                    host = SmbClient.hostOf(pendingCopyItem.uri);
                } else {
                    host = SmbClient.hostOf(pendingCopyDestUri);
                }
                askCredentialsForServer(host);
            }
            @Override public void onCancelled() {
                restoreSourceCreds();
                pendingCopyItem = null;
                pendingCopyNeedsSignIn = false;
                Toast.makeText(BrowserActivity.this,
                        R.string.copy_cancelled, Toast.LENGTH_SHORT).show();
            }
        };
    }

    /** v2.4-phone: a copy that signed in for the DESTINATION host
     *  leaves this activity's smbUser/smbPass holding the
     *  destination login — but this activity browses the SOURCE
     *  folder. Put the source login back when the copy ends, so
     *  thumbnails and the next browse here keep working. */
    private void restoreSourceCreds() {
        smbUser = pendingCopySrcUser;
        smbPass = pendingCopySrcPass;
        syncAdapterCreds();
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
    private void onPickItemClick(MediaItem item) {
        if (item == null || item.uri == null) return;
        if ("nexplayer://root-internal".equals(item.uri)) {
            pushPickNav();
            pickRoot = false;
            pickUsbList = false;
            mode = MODE_INTERNAL;
            currentUri = Environment.getExternalStorageDirectory().getAbsolutePath();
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
            ((TextView) findViewById(R.id.tvTitle)).setText("Shares on " + sharesHost);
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
            ((TextView) findViewById(R.id.tvTitle))
                    .setText(R.string.copy_pick_title);
            load();
            return;
        }
        if (prev.showingShares) {
            ((TextView) findViewById(R.id.tvTitle))
                    .setText("Shares on " + prev.sharesHost);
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
     *  folder, and show the destination path plainly in the
     *  title so there is no doubt where the file is going. */
    private void updateCopyHereButton() {
        android.widget.Button btn = findViewById(R.id.btnCopyHere);
        if (btn == null) return;
        boolean ok = isPickFolder();
        btn.setEnabled(ok);
        btn.setAlpha(ok ? 1f : 0.4f);
        updatePickTitle();
    }

    /** v2.4-phone: the picker title IS the destination path
     *  ("Copy to: /Movies", "Copy to: smb://host/Media/Movies") —
     *  shown plainly before the user confirms. */
    private void updatePickTitle() {
        if (!pickMode) return;
        TextView tv = findViewById(R.id.tvTitle);
        if (tv == null) return;
        if (pickRoot) {
            tv.setText(R.string.copy_pick_title);
            return;
        }
        if (pickUsbList) {
            tv.setText(R.string.browse_usb);
            return;
        }
        if (mode == MODE_LOCAL) {
            if (showingShares) {
                tv.setText("Shares on " + sharesHost);
            } else {
                tv.setText(R.string.copy_pick_title);
            }
            return;
        }
        String path = currentUri == null ? "" : currentUri;
        if (mode == MODE_SMB) path = SmbClient.stripCredentials(path);
        tv.setText(getString(R.string.copy_to_prefix, path));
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
                File primary = Environment.getExternalStorageDirectory();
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

    private void onItemClick(MediaItem item) {
        // v2.4-phone: inside the destination picker a tap navigates
        // in-place (no new activities) — files are not openable
        // here, only folders can be entered or picked.
        if (pickMode) { onPickItemClick(item); return; }
        // v2.5-phone: in selection mode a tap TOGGLES the row — it
        // never opens, plays, installs or navigates. Rows that
        // cannot be selected ignore the tap.
        if (selectionMode) {
            if (isSelectable(item)) toggleSelection(item);
            return;
        }
        if (mode == MODE_LOCAL && showingShares) {
            // Tapped a share -> open it as an SMB folder.
            Intent i = new Intent(this, BrowserActivity.class);
            i.putExtra(EXTRA_MODE, MODE_SMB);
            i.putExtra(EXTRA_URI, item.uri);
            i.putExtra(EXTRA_TITLE, item.name);
            i.putExtra(EXTRA_SMB_USER, smbUser);
            i.putExtra(EXTRA_SMB_PASS, smbPass);
            startActivity(i);
            return;
        }
        if (mode == MODE_LOCAL && !showingShares) {
            // Tapped a server -> show its shares in this list.
            // v3: if no credentials are saved for this server, ASK for
            // them first. v2 silently tried guest here, the router
            // rejected it, and the share list came back empty with no
            // explanation — that is the "user/pass doesn't work" path
            // when opening Local Network from Home.
            sharesHost = SmbClient.hostOf(item.uri);
            String[] saved = new Prefs(this).credsFor(sharesHost);
            boolean haveSaved = saved != null;
            if (haveSaved) { smbUser = saved[0]; smbPass = saved[1]; }
            if (!haveSaved) {
                // v8 guest-first (like VLC): no saved login does NOT mean
                // "ask immediately". Try GUEST in the background first —
                // if the server allows it, its shares appear with no
                // sign-in dialog at all. Only a guest auth failure brings
                // up the dialog (in loadShares()).
                credPromptShown = false;
                guestFirstAttempt = true;
                smbUser = "";
                smbPass = "";
                showingShares = true;
                ((TextView) findViewById(R.id.tvTitle)).setText("Shares on " + sharesHost);
                loadShares(sharesHost);
                return;
            }
            credPromptShown = false;
            showingShares = true;
            ((TextView) findViewById(R.id.tvTitle)).setText("Shares on " + sharesHost);
            loadShares(sharesHost);
            return;
        }
        if (item.isDirectory) {
            Intent i = new Intent(this, BrowserActivity.class);
            i.putExtra(EXTRA_MODE, mode);
            i.putExtra(EXTRA_URI, item.uri);
            i.putExtra(EXTRA_TITLE, item.name);
            i.putExtra(EXTRA_SMB_USER, smbUser);
            i.putExtra(EXTRA_SMB_PASS, smbPass);
            startActivity(i);
            return;
        }
        if (item.isApk()) {
            // v1.2: an .apk row is NEVER played — it opens the
            // install flow (confirm dialog -> download -> system
            // installer).
            // v2.0: APKs now also appear in LOCAL folders (internal
            // storage and USB volumes) — for those there is no server
            // and no login at all, so the SMB credential dance below
            // is skipped entirely and ApkInstaller copies the local
            // file straight to Downloads instead of JCIFS.
            if (item.isSmb) {
                // v1.4: the login that makes BROWSING work is not always
                // in smbUser/smbPass — libVLC keeps a successful login in
                // its own keystore (VlcSmb postLogin store=true), so a
                // folder opened through it browses fine while these fields
                // are still empty, and the JCIFS download then fails as
                // guest ("Size: Unknown", then "Could not download").
                // Resolve the saved login for this host first; if there
                // is none on file at all, ASK to sign in BEFORE any
                // download is attempted — never fail with a generic toast.
                if (smbUser == null || smbUser.isEmpty()) {
                    String[] saved = new Prefs(this).credsFor(SmbClient.hostOf(item.uri));
                    if (saved != null) {
                        smbUser = saved[0];
                        smbPass = saved[1];
                        syncAdapterCreds();
                    }
                }
                if (smbUser == null || smbUser.isEmpty()) {
                    pendingApkItem = item;
                    askCredentialsForServer(SmbClient.hostOf(item.uri));
                    return;
                }
            }
            ApkInstaller.promptInstall(this, item, smbUser, smbPass, smb);
            return;
        }
        if (item.isAudio()) {
            // v2.2-phone: audio opens the DEDICATED audio player, never
            // the video player (black screen + landscape shift). The
            // queue is this folder's audio files in folder order.
            // Audio never sets returningFromPlayerUri — it never gets
            // the Up-next offer (that is video-only, as before).
            Intent i = new Intent(this, AudioPlayerActivity.class);
            i.putExtra(AudioPlayerActivity.EXTRA_URI,
                    item.isSmb ? SmbClient.playUri(item.uri, smbUser, smbPass) : item.uri);
            i.putExtra(AudioPlayerActivity.EXTRA_TITLE, item.name);
            i.putStringArrayListExtra(AudioPlayerActivity.EXTRA_QUEUE_URIS, collectAudioUris());
            i.putStringArrayListExtra(AudioPlayerActivity.EXTRA_QUEUE_TITLES, collectAudioTitles());
            i.putExtra(AudioPlayerActivity.EXTRA_FOLDER_URI, currentUri);
            i.putExtra(AudioPlayerActivity.EXTRA_SMB_USER, smbUser);
            i.putExtra(AudioPlayerActivity.EXTRA_SMB_PASS, smbPass);
            i.putExtra(AudioPlayerActivity.EXTRA_SMB_FORCE_V1, "smb1".equals(smb.lastEngine()));
            i.putExtra(AudioPlayerActivity.EXTRA_SMB_DOMAIN, smb.lastDomain());
            // v2.3-phone: the SERVICE plays, the activity only shows
            // it — start the foreground service first (so playback
            // survives screen-off / minimise), then open the screen.
            AudioPlaybackService.startQueue(this, AudioPlaybackService.newQueueIntent(
                    this,
                    item.isSmb ? SmbClient.playUri(item.uri, smbUser, smbPass) : item.uri,
                    item.name,
                    collectAudioUris(), collectAudioTitles(), currentUri,
                    smbUser, smbPass, "smb1".equals(smb.lastEngine()), smb.lastDomain()));
            startActivity(i);
            return;
        }
        if (item.isVideo()) {
            // v1.3: remember which video was opened, so the folder
            // can offer the NEXT episode when the player closes and
            // the user comes back here. Videos only — an APK never
            // reaches the player, and audio never gets the offer.
            returningFromPlayerUri = item.uri;
            String playUri = item.isSmb ? SmbClient.playUri(item.uri, smbUser, smbPass) : item.uri;
            Intent i = new Intent(this, PlayerActivity.class);
            i.putExtra(PlayerActivity.EXTRA_URI, playUri);
            i.putExtra(PlayerActivity.EXTRA_TITLE, item.name);
            // v7: the player used to do a full SMB folder listing on
            // the UI thread in onCreate to find external subtitles —
            // seconds of network I/O blocking the main thread at the
            // exact moment playback should start (black 0:00 screen).
            // This activity ALREADY listed this folder (adapter items),
            // so pass the matching subtitle files along and the player
            // attaches only those, with no network call of its own.
            i.putStringArrayListExtra(PlayerActivity.EXTRA_SUBTITLES, collectSubtitles(item));
            i.putExtra(PlayerActivity.EXTRA_SMB_USER, smbUser);
            i.putExtra(PlayerActivity.EXTRA_SMB_PASS, smbPass);
            // v8: playback must use the same engine that browsed
            // successfully — SMB1 (libdsm) if that is what listed the
            // folder, SMB2 (libsmb2) otherwise.
            i.putExtra(PlayerActivity.EXTRA_SMB_FORCE_V1, "smb1".equals(smb.lastEngine()));
            // v9: playback must use the SMB domain that browsed
            // successfully (WORKGROUP / server hostname), if any.
            i.putExtra(PlayerActivity.EXTRA_SMB_DOMAIN, smb.lastDomain());
            // v1.3: the folder this video was opened from —
            // the player keys its per-folder subtitle memory by it.
            // v2.5.8-phone: in All Videos mode currentUri is the
            // storage root, NOT the video's folder — the video's own
            // parent folder is the key, or every video would share
            // one folder's subtitle memory.
            String folderUri = currentUri;
            if (mode == MODE_ALL_VIDEOS && item.uri != null && !item.isSmb) {
                File parent = new File(item.uri).getParentFile();
                if (parent != null) folderUri = parent.getAbsolutePath();
            }
            i.putExtra(PlayerActivity.EXTRA_FOLDER_URI, folderUri);
            startActivity(i);
        }
    }

    /** v2.2-phone: this folder's AUDIO files, in folder order — the
     *  audio player's queue. Same shape as collectSubtitles: the list
     *  this activity already has, no network call. URIs are play URIs
     *  (credentials in for SMB), titles are the raw filenames. */
    private ArrayList<String> collectAudioUris() {
        ArrayList<String> out = new ArrayList<>();
        try {
            for (MediaItem it : adapter.getItems()) {
                if (it.isDirectory || !it.isAudio()) continue;
                out.add(it.isSmb ? SmbClient.playUri(it.uri, smbUser, smbPass) : it.uri);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private ArrayList<String> collectAudioTitles() {
        ArrayList<String> out = new ArrayList<>();
        try {
            for (MediaItem it : adapter.getItems()) {
                if (it.isDirectory || !it.isAudio()) continue;
                out.add(it.name);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** External subtitle files in the current folder whose name starts
     *  with the video's base name (e.g. "Monster E01.srt" for
     *  "Monster E01.mkv"). Uses the folder listing this activity
     *  already has — no network call. Returns URIs the player can
     *  attach as slaves (credentials stripped for SMB; the player
     *  passes them via --smb-user/--smb-pwd). */
    private ArrayList<String> collectSubtitles(MediaItem video) {
        ArrayList<String> out = new ArrayList<>();
        try {
            String base = video.name;
            int dot = base.lastIndexOf('.');
            if (dot > 0) base = base.substring(0, dot);
            for (MediaItem it : adapter.getItems()) {
                if (it.isDirectory || !isSubtitle(it.name)) continue;
                if (!it.name.startsWith(base)) continue;
                out.add(it.isSmb ? SmbClient.playUri(it.uri, smbUser, smbPass) : it.uri);
            }
            // v2.5.8-phone: All Videos mode has no folder listing in
            // the adapter (the list is flat, from many folders), so
            // the loop above finds nothing and external subtitles
            // would silently stop attaching. Scan the video's own
            // folder on disk instead — local videos only.
            if (mode == MODE_ALL_VIDEOS && !video.isSmb && video.uri != null) {
                File parent = new File(video.uri).getParentFile();
                if (parent != null) {
                    File[] sibs = parent.listFiles();
                    if (sibs != null) {
                        for (File s : sibs) {
                            if (s.isDirectory() || !isSubtitle(s.getName())) continue;
                            if (!s.getName().startsWith(base)) continue;
                            String u = s.getAbsolutePath();
                            if (!out.contains(u)) out.add(u);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static boolean isSubtitle(String name) {
        String n = name.toLowerCase(java.util.Locale.US);
        return n.endsWith(".srt") || n.endsWith(".ass") || n.endsWith(".ssa") || n.endsWith(".vtt");
    }

    private void load() {
        loading = true;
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
                    items = loadItems();
                    err = smb.lastError();
                    diag = smb.lastDiagnostics();
                } catch (Throwable t) {
                    items = new ArrayList<>();
                    err = "Something went wrong — please try again.";
                    diag = "unexpected error: " + String.valueOf(t.getMessage());
                }
                final List<MediaItem> fItems = items;
                final String fErr = err;
                final String fDiag = diag;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        loading = false;
                        // v2.5.8-phone: All Videos shows the live
                        // search filter, not the raw scan — the full
                        // list is kept for re-filtering on keystroke
                        // (applySearchFilter), and a reload must not
                        // wipe an active query.
                        final List<MediaItem> shownItems;
                        if (mode == MODE_ALL_VIDEOS) {
                            allVideosFull = new ArrayList<>(fItems);
                            shownItems = filterVideos(fItems, searchQuery);
                        } else {
                            shownItems = fItems;
                        }
                        adapter.setItems(shownItems);
                        // v2.5-phone: a reload drops selected URIs
                        // that are no longer in this folder, and
                        // leaves selection mode if nothing is left.
                        pruneSelection();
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
                                emptyView.setText("Sign in to see this folder — guests can list the server but not open its shares.");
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
                                if (mode == MODE_ALL_VIDEOS && searchQuery != null
                                        && !searchQuery.trim().isEmpty()) {
                                    emptyView.setText(getString(
                                            R.string.all_videos_no_match, searchQuery.trim()));
                                } else {
                                    emptyView.setText("Nothing here yet");
                                }
                            }
                        }
                        int next = adapter.getNextIndex();
                        if (next >= 0) {
                            // Badge in the list already marks it "Up next" —
                            // no toast: it used to overlap the player controls.
                            listView.scrollToPosition(next);
                        }
                        updateLastPlayedChip();
                        // v2.4-phone: in pick mode the list change
                        // is also a folder change — refresh the
                        // "Copy here" button + destination title.
                        if (pickMode) updateCopyHereButton();
                        // v1.3: offer the next episode after
                        // coming back from the player — once per return.
                        maybeShowUpNext();
                        // v1-tv3 (TV): after a (re)load the RecyclerView
                        // has no focused child — D-pad arrows do nothing
                        // and the user cannot tell where they are (the
                        // tv2 video opens on a list with NO focus
                        // indicator at all). Land focus on the Up-next
                        // row (or the first row) whenever nothing in
                        // this activity has focus — first open, and
                        // coming back from the player. Never yank focus
                        // away from a header button the user is using.
                        if (TvUtil.isTelevision(BrowserActivity.this)
                                && getCurrentFocus() == null) {
                            final int target = next >= 0 ? next : 0;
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

    /** v1.3: the next VIDEO in this folder's existing order
     *  after the given item — same folder only, never another folder.
     *  Used by the Up-next prompt and the Up-next chip. Returns null
     *  when there is no next video (last episode, or one-video folder).
     *  Generic: derived from the actual folder contents at runtime —
     *  no folder name, episode number or count is assumed. */
    private static MediaItem nextVideoAfter(List<MediaItem> items, MediaItem item) {
        if (items == null || item == null) return null;
        int at = -1;
        for (int i = 0; i < items.size(); i++) {
            MediaItem it = items.get(i);
            if (!it.isDirectory && it.isVideo() && item.uri.equals(it.uri)) {
                at = i;
                break;
            }
        }
        if (at < 0) return null;
        for (int i = at + 1; i < items.size(); i++) {
            MediaItem it = items.get(i);
            if (!it.isDirectory && it.isVideo()) return it;
        }
        return null;
    }

    /** v1-tv3: show the "Last played" chip when this folder
     *  has a last-played episode, hide it otherwise. v1.3: when the
     *  last-played episode is WATCHED, the chip points at the NEXT
     *  episode instead and says "Up next" — tapping it plays that
     *  next episode. When the last episode was only stopped part-way
     *  (not watched), the chip keeps saying "Last played" and resumes
     *  it. When the watched episode is the last one in the folder
     *  there is no next episode, so the chip stays "Last played" on
     *  it. v2.1-phone: the chip view now exists in the phone layout
     *  too (44dp, 14sp), so this works on phone as well as TV. */
    private void updateLastPlayedChip() {
        // v2.4-phone: the picker is not a media folder — never
        // show the Last-played chip there.
        if (pickMode) {
            if (lastPlayedChip != null) lastPlayedChip.setVisibility(View.GONE);
            return;
        }
        if (lastPlayedChip == null) return;
        MediaItem last = history.lastPlayed(adapter.getItems());
        if (last == null) {
            lastPlayedItem = null;
            lastPlayedChip.setVisibility(View.GONE);
            return;
        }
        MediaItem target = last;
        boolean upNext = false;
        if (history.isWatched(last.uri)) {
            MediaItem next = nextVideoAfter(adapter.getItems(), last);
            if (next != null) {
                target = next;
                upNext = true;
            }
        }
        lastPlayedItem = target;
        TextView prefix = findViewById(R.id.lastPlayedLabel);
        if (prefix != null) {
            prefix.setText(upNext ? R.string.up_next_title : R.string.chip_last_played);
        }
        lastPlayedChip.setContentDescription(upNext
                ? "Up next episode — tap to play"
                : "Last played episode — tap to resume");
        TextView label = findViewById(R.id.lastPlayedText);
        if (label != null) label.setText(lastPlayedLabel(target));
        lastPlayedChip.setVisibility(View.VISIBLE);
    }

    /** Chip label: short name + the episode token, so the episode
     *  number is always visible ("Example Show S01E06"). shortName()
     *  alone drops the episode token; displayName() keeps the whole
     *  release string. Movies (no episode token) show just the short
     *  name. */
    private static String lastPlayedLabel(MediaItem item) {
        String shortName = MediaItem.shortName(item.name);
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)\\bS\\d+E\\d+\\b|\\bE\\d+\\b")
                .matcher(item.displayName());
        if (m.find()) {
            String ep = m.group().toUpperCase(java.util.Locale.US);
            if (!shortName.toUpperCase(java.util.Locale.US).contains(ep)) {
                return shortName + " " + ep;
            }
        }
        return shortName;
    }

    /** v1.3: "Up next" offer after the player closes.
     *  Runs on the UI thread, once per return, after the folder list
     *  has reloaded (so the order is the folder's real order). The
     *  next episode is the next VIDEO in this folder's existing order
     *  after the one just played — same folder only, never another
     *  folder, and never an APK / audio / subfolder. No next video
     *  (last episode, or a one-video folder) -> no offer at all.
     *  The flag is cleared here whatever happens, so a second load
     *  (rotation, coming back from a subfolder) never re-shows it.
     *  v2.1-phone: the TV-only gate is gone — the phone shows the
     *  same offer (touch-friendly AlertDialog); the dialog's sizes
     *  are scaled down on phone in showUpNextDialog(). */
    private void maybeShowUpNext() {
        String playedUri = returningFromPlayerUri;
        returningFromPlayerUri = null;
        if (playedUri == null) return;
        List<MediaItem> items = adapter.getItems();
        MediaItem played = null;
        for (MediaItem it : items) {
            if (!it.isDirectory && it.isVideo() && playedUri.equals(it.uri)) {
                played = it;
                break;
            }
        }
        if (played == null) return;
        // v2.5.5: offer Up-next ONLY when the episode genuinely
        // ended — i.e. it counts as watched (position inside the
        // last 3 minutes, per HistoryStore), ported from TV 2.5.3.
        // An intentional Back mid-episode used to raise the prompt
        // too; now it just returns to the folder quietly (resume
        // still works from the saved position). The Last-played/
        // Up-next chip is untouched — it still says "Up next" for
        // a watched episode and "Last played" for a part-way one.
        if (!history.isWatched(playedUri)) return;
        MediaItem next = nextVideoAfter(items, played);
        if (next == null) return;
        showUpNextDialog(next);
    }

    /** v1.3: the "Up next" prompt itself. An offer, never
     *  auto-play: "Play next" opens the next episode in the player,
     *  "Stay here" (or Back) dismisses and leaves the user in the
     *  folder — never kicks them out to Home. Default focus is on
     *  "Play next"; Left/Right moves between the two choices.
     *  The buttons are real image assets, not XML shapes: "Play
     *  next" is the blue 18dp pill (btn_tv_primary), "Stay here"
     *  the rounded card (tv_card) — both with the tv5+ 3dp focus
     *  ring inside the same outline. The ring is swapped explicitly
     *  on focus change (tv6 lesson: the selector alone is not
     *  trusted to switch visibly at runtime), resolved by name so
     *  the phone flavor — where these TV-only drawables do not
     *  exist — still compiles (falls back to the shared assets).
     *  v2.1-phone: on the phone the same dialog is shown, with the
     *  sizes scaled down (title 18sp, buttons 16sp, 48dp tall) so
     *  it feels like a phone dialog, not a TV one. */
    private void showUpNextDialog(final MediaItem next) {
        final boolean tv = TvUtil.isTelevision(this);
        final float d = getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) ((tv ? 28 : 20) * d);
        root.setPadding(pad, (int) ((tv ? 24 : 16) * d), pad, (int) ((tv ? 20 : 16) * d));
        TextView title = new TextView(this);
        title.setText(R.string.up_next_title);
        title.setTextSize(tv ? 22 : 18);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(getResources().getColor(R.color.nex_text));
        root.addView(title);
        TextView ep = new TextView(this);
        ep.setText(lastPlayedLabel(next));
        ep.setTextSize(tv ? 18 : 15);
        ep.setTextColor(getResources().getColor(R.color.nex_text));
        LinearLayout.LayoutParams epLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        epLp.topMargin = (int) (10 * d);
        root.addView(ep, epLp);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = (int) ((tv ? 24 : 16) * d);
        root.addView(row, rowLp);
        final Button btnPlay = new Button(this);
        btnPlay.setText(R.string.up_next_play);
        btnPlay.setTextSize(tv ? 18 : 16);
        btnPlay.setTextColor(android.graphics.Color.WHITE);
        btnPlay.setMinHeight((int) ((tv ? 56 : 48) * d));
        btnPlay.setPadding((int) (28 * d), 0, (int) (28 * d), 0);
        wireUpNextButton(btnPlay, "btn_tv_primary_focused", "btn_tv_primary",
                R.drawable.btn_primary);
        final Button btnStay = new Button(this);
        btnStay.setText(R.string.up_next_stay);
        btnStay.setTextSize(tv ? 18 : 16);
        btnStay.setTextColor(getResources().getColor(R.color.nex_text));
        btnStay.setMinHeight((int) ((tv ? 56 : 48) * d));
        btnStay.setPadding((int) (28 * d), 0, (int) (28 * d), 0);
        wireUpNextButton(btnStay, "tv_card_focused", "tv_card",
                R.drawable.card_bg);
        // D-pad Left/Right between the two choices, deterministically
        // (geometric focus search alone is not trusted on TV).
        btnPlay.setId(View.generateViewId());
        btnStay.setId(View.generateViewId());
        btnPlay.setNextFocusRightId(btnStay.getId());
        btnStay.setNextFocusLeftId(btnPlay.getId());
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams stayLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        stayLp.leftMargin = (int) (12 * d);
        row.addView(btnPlay, playLp);
        row.addView(btnStay, stayLp);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(root)
                .setCancelable(true)
                .create();
        btnPlay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
                onItemClick(next);
            }
        });
        btnStay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
            }
        });
        // Back (or tapping outside) dismisses — the user stays in the
        // folder, exactly where they were. Nothing else to do.
        dialog.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface d) { }
        });
        dialog.show();
        // Default focus on "Play next".
        btnPlay.post(new Runnable() {
            @Override public void run() { btnPlay.requestFocus(); }
        });
    }

    /** Wire a v1.3 Up-next button to its TV image assets with an
     *  explicit focus swap (see showUpNextDialog). If the TV-only
     *  assets are absent (phone flavor), fall back to the shared
     *  drawable, which is a selector and handles focus itself. */
    private void wireUpNextButton(final Button b, String focusedName,
                                  String unfocusedName, int fallbackRes) {
        final int focusedId = getResources().getIdentifier(
                focusedName, "drawable", getPackageName());
        final int unfocusedId = getResources().getIdentifier(
                unfocusedName, "drawable", getPackageName());
        if (focusedId == 0 || unfocusedId == 0) {
            b.setBackgroundResource(fallbackRes);
            return;
        }
        b.setBackgroundResource(unfocusedId);
        b.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                v.setBackgroundResource(hasFocus ? focusedId : unfocusedId);
            }
        });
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
        etShare.setHint("Share name (e.g. Movies)");
        etShare.setSingleLine(true);
        etShare.setImeOptions(EditorInfo.IME_ACTION_DONE);
        String savedShare = new Prefs(this).shareFor(host);
        if (savedShare != null && !savedShare.isEmpty()) etShare.setText(savedShare);
        TextView hint = new TextView(this);
        hint.setText("This server does not list its shares. Type the share name to open it directly — it will be remembered for this server.");
        hint.setTextSize(13);
        layout.addView(etShare);
        layout.addView(hint);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Open a share on " + host)
                .setView(layout)
                .setPositiveButton("Open", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        String share = etShare.getText().toString().trim();
                        if (share.isEmpty()) return;
                        new Prefs(BrowserActivity.this).setShareName(host, share);
                        loadShares(host);
                    }
                })
                .setNegativeButton("Cancel", null)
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

    private void askCredentialsForServer(final String host) {
        sharesHost = host;
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(48, 24, 48, 24);
        final EditText etUser = new EditText(this);
        etUser.setHint("Username");
        // v1-tv4 (TV keyboard, photo 8334): Enter must act as NEXT, not
        // a newline. The fields were multi-line by default, so the TV
        // on-screen keyboard's return key inserted a new line instead
        // of moving on. Username Enter -> Password field.
        etUser.setSingleLine(true);
        etUser.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        final EditText etPass = new EditText(this);
        etPass.setHint("Password");
        etPass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        // Password Enter -> Connect (via the editor-action listener
        // below, which clicks the dialog's positive button).
        etPass.setSingleLine(true);
        etPass.setImeOptions(EditorInfo.IME_ACTION_DONE);
        // v9: "Show password" toggle + hint — the router password
        // contains : % ) characters that are easy to mistype blind, and
        // a single wrong character is an "Access denied" with no other
        // clue. The password is still read untrimmed (see below).
        final CheckBox cbShow = new CheckBox(this);
        cbShow.setText("Show password");
        cbShow.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                int sel = etPass.getSelectionEnd();
                etPass.setInputType(InputType.TYPE_CLASS_TEXT | (isChecked
                        ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                        : InputType.TYPE_TEXT_VARIATION_PASSWORD));
                etPass.setSelection(Math.max(0, Math.min(sel, etPass.getText().length())));
            }
        });
        TextView hint = new TextView(this);
        // v1-tv4: generic wording — the old hint named "your router's
        // USB Sharing panel", which is specific to the author's router and
        // means nothing for any other server.
        hint.setText("Type it exactly — passwords are case-sensitive.");
        hint.setTextSize(13);
        layout.addView(etUser);
        layout.addView(etPass);
        layout.addView(cbShow);
        layout.addView(hint);
        // v1-tv4: generic wording — "(your router has a fixed one)"
        // is specific to the author's router; other servers have no fixed
        // router username, so the dialog must not say that.
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Sign in to " + host)
                .setMessage("This server needs a username and password.")
                .setView(layout)
                .setPositiveButton("Connect", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        smbUser = etUser.getText().toString().trim();
                        smbPass = etPass.getText().toString(); // never trim a password
                        // v12: remember the login NOW (see SmbSetupActivity).
                        if (!smbUser.isEmpty()) {
                            new Prefs(BrowserActivity.this).saveServer(host, "", smbUser, smbPass);
                        }
                        openAfterSignIn(host);
                    }
                })
                .setNegativeButton("Guest", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        smbUser = "";
                        smbPass = "";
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
        if (pendingCopyItems != null && pendingCopyBatchNeedsSignIn) {
            pendingCopyBatchNeedsSignIn = false;
            if (FileCopier.SIDE_SOURCE.equals(pendingCopySide)) {
                pendingCopySrcUser = smbUser;
                pendingCopySrcPass = smbPass;
            } else {
                pendingCopyDestUser = smbUser;
                pendingCopyDestPass = smbPass;
            }
            copyItemsNow(false);
            return;
        }
        // v2.5-phone: a batch DELETE that waited on sign-in — retry
        // it now with the login just typed; a second failure reports
        // instead of asking again (allowSignInAsk=false). Only when
        // the flag says the pending items really came from the batch
        // delete flow.
        if (pendingDeleteItems != null && pendingDeleteBatchNeedsSignIn) {
            java.util.List<MediaItem> batch = pendingDeleteItems;
            pendingDeleteItems = null;
            pendingDeleteBatchNeedsSignIn = false;
            deleteItemsNow(batch, false);
            return;
        }
        // v2.4-phone: a copy that waited on sign-in — retry it now
        // with the login just typed, on the side that needed it
        // (source or destination); a second failure reports instead
        // of asking again (allowSignInAsk=false). Only when the
        // flag says the pending item really came from the copy flow.
        if (pendingCopyItem != null && pendingCopyNeedsSignIn) {
            MediaItem cp = pendingCopyItem;
            pendingCopyNeedsSignIn = false;
            if (FileCopier.SIDE_SOURCE.equals(pendingCopySide)) {
                pendingCopySrcUser = smbUser;
                pendingCopySrcPass = smbPass;
            } else {
                pendingCopyDestUser = smbUser;
                pendingCopyDestPass = smbPass;
            }
            copyFileNow(cp, false);
            return;
        }
        // v2.2-phone: a delete that waited on sign-in — retry it now
        // with the login just typed; a second failure reports instead
        // of asking again (allowSignInAsk=false). Only when the flag
        // says the pending item really came from the delete flow.
        if (pendingDeleteItem != null && pendingDeleteNeedsSignIn) {
            MediaItem del = pendingDeleteItem;
            pendingDeleteItem = null;
            pendingDeleteNeedsSignIn = false;
            deleteFileNow(del, false);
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
            ((TextView) findViewById(R.id.tvTitle)).setText("Shares on " + host);
            loadShares(host);
        } else {
            load();
        }
    }

    private void loadShares(final String host) {
        loading = true;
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
                    shares = smb.listShares(BrowserActivity.this, host, smbUser, smbPass);
                    err = smb.lastError();
                    diag = smb.lastDiagnostics();
                } catch (Throwable t) {
                    shares = new ArrayList<>();
                    err = "Something went wrong — please try again.";
                    diag = "unexpected error: " + String.valueOf(t.getMessage());
                }
                final List<String> fShares = shares;
                final String fErr = err;
                final String fDiag = diag;
                final List<MediaItem> items = new ArrayList<>();
                for (String s : fShares) {
                    items.add(new MediaItem(s, "smb://" + host + "/" + s + "/", true, true, 0));
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        loading = false;
                        adapter.setItems(items);
                        updateLastPlayedChip(); // shares are folders — hides the chip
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
                                    new Prefs(BrowserActivity.this).removeServer(host);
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
                            emptyView.setText("Nothing here yet");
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
        if (showSignInHint) text += "\nTap SIGN IN to retry.";
        emptyView.setText(text);
        if (btnDetails != null) {
            btnDetails.setVisibility(
                    details != null && !details.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    private List<MediaItem> loadItems() {
        List<MediaItem> out = new ArrayList<>();
        // v2.4-phone: pick-mode root — the three storages a copy
        // can go to (Internal / Local Network / USB, only when a
        // drive is attached). Shown instead of a real listing.
        if (pickMode && pickRoot) {
            out.add(new MediaItem("Internal storage", "nexplayer://root-internal", true, false, 0));
            out.add(new MediaItem("Local Network", "nexplayer://root-local", true, true, 0));
            List<UsbStorageMonitor.UsbVolume> vols = UsbStorageMonitor.listVolumes(this);
            if (vols != null && !vols.isEmpty()) {
                out.add(new MediaItem("USB storage", "nexplayer://root-usb", true, false, 0));
            }
            return out;
        }
        // v2.4-phone: pick-mode USB volume list — one row per
        // attached drive (tap one to enter it as a local folder).
        if (pickMode && pickUsbList) {
            List<UsbStorageMonitor.UsbVolume> vols = UsbStorageMonitor.listVolumes(this);
            if (vols != null) {
                for (UsbStorageMonitor.UsbVolume v : vols) {
                    out.add(new MediaItem(v.label, v.path, true, false, 0));
                }
            }
            return out;
        }
        if (mode == MODE_LOCAL && !showingShares) {
            // v3.3-phone: NO "Scan network for servers" row any more
            // — port of the TV 3.0.1 removal. The "Add a new server"
            // card on Home already opens SmbSetupActivity, which
            // scans and saves the server. This list is now just the
            // saved servers. Scan discovery itself is untouched.
            Set<String> servers = new Prefs(this).servers();
            for (String s : servers) {
                String[] p = s.split("\\|", -1);
                String host = p[0];
                // v3: show the hostname the server emits (a Windows PC /
                // the home router), not a bare IP, when one is known.
                String label = SmbClient.displayNameFor(host);
                if (!label.equals(host)) label = label + " (" + host + ")";
                out.add(new MediaItem(label, "smb://" + host + "/", true, true, 0));
            }
            return out;
        }
        if (mode == MODE_SMB) {
            // libVLC first (same engine as stock VLC), JCIFS fallback.
            // A server-root URI (smb://host/) returns its shares here.
            out.addAll(smb.listFiles(BrowserActivity.this, currentUri, smbUser, smbPass));
        } else if (mode == MODE_ALL_VIDEOS) {
            // v2.5.8-phone: the flat All Videos list (see
            // scanAllVideos) — one list, most recent first.
            out.addAll(scanAllVideos());
        } else {
            File dir = new File(currentUri == null ? "/" : currentUri);
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.getName().startsWith(".")) continue;
                    boolean isDir = f.isDirectory();
                    MediaItem m = new MediaItem(f.getName(), f.getAbsolutePath(), isDir, false, isDir ? 0 : f.length());
                    // v2.0: .apk files are listed in local folders too
                    // (internal storage AND USB volumes) so they can be
                    // installed with the v1.2 flow — tapping one never
                    // plays it (see onItemClick).
                    if (isDir || m.isMedia() || m.isApk()) out.add(m);
                }
            }
        }
        // v2.5.8-phone: All Videos keeps its own order (most
        // recent first) — the folder sort (folders first, then
        // natural name order) would destroy it.
        if (mode != MODE_ALL_VIDEOS) sortItems(out);
        return out;
    }

    /** v2.5.8-phone: All Videos — ONE flat list of every video
     *  under internal storage, most recent first. The walk is the
     *  SAME as HomeActivity's count (depth ≤ 4, cap 2000, dot-dirs
     *  skipped, same isVideo() predicate), so the home card's
     *  "229 videos" count and this list always agree. Scope is
     *  LOCAL internal storage only — the count never covered SMB,
     *  and neither does this list. Runs on the load() worker
     *  thread, never the UI thread. Sorted by last-modified, newest
     *  first (ties: natural name order). */
    private List<MediaItem> scanAllVideos() {
        List<File> found = new ArrayList<>();
        collectVideosRecursive(Environment.getExternalStorageDirectory(), found, 0);
        Collections.sort(found, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                int c = Long.compare(b.lastModified(), a.lastModified());
                if (c != 0) return c;
                return naturalCompare(a.getName(), b.getName());
            }
        });
        List<MediaItem> out = new ArrayList<>();
        for (File f : found) {
            out.add(new MediaItem(f.getName(), f.getAbsolutePath(), false, false, f.length()));
        }
        return out;
    }

    private void collectVideosRecursive(File dir, List<File> out, int depth) {
        if (dir == null || depth > 4 || out.size() > 2000) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (out.size() > 2000) return;
            if (f.isDirectory()) {
                if (!f.getName().startsWith(".")) collectVideosRecursive(f, out, depth + 1);
            } else {
                MediaItem m = new MediaItem(f.getName(), f.getAbsolutePath(), false, false, 0);
                if (m.isVideo()) out.add(f);
            }
        }
    }

    /** v2.5.8-phone: All Videos search — filter the full list by
     *  filename, live. Matches the raw name and the humanized
     *  display name (dots/underscores become spaces there), so
     *  "bleach s04" finds "Bleach.S04E10.mkv" too. Empty query
     *  returns the whole list. */
    private static List<MediaItem> filterVideos(List<MediaItem> src, String query) {
        if (src == null) return new ArrayList<>();
        if (query == null || query.trim().isEmpty()) return new ArrayList<>(src);
        String q = query.trim().toLowerCase(java.util.Locale.US);
        List<MediaItem> out = new ArrayList<>();
        for (MediaItem it : src) {
            String name = it.name == null ? "" : it.name.toLowerCase(java.util.Locale.US);
            if (name.contains(q) || it.displayName().toLowerCase(java.util.Locale.US).contains(q)) {
                out.add(it);
            }
        }
        return out;
    }

    /** v2.5.8-phone: re-apply the live search query to the full
     *  All Videos list (called on every keystroke and on every
     *  reload). Keeps badges/resume working — the adapter just
     *  gets a shorter list. */
    private void applySearchFilter() {
        if (mode != MODE_ALL_VIDEOS || allVideosFull == null || adapter == null) return;
        List<MediaItem> filtered = filterVideos(allVideosFull, searchQuery);
        adapter.setItems(filtered);
        pruneSelection();
        emptyView.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
        if (filtered.isEmpty()) {
            emptyView.setText(searchQuery == null || searchQuery.trim().isEmpty()
                    ? "Nothing here yet"
                    : getString(R.string.all_videos_no_match, searchQuery.trim()));
        }
        updateLastPlayedChip();
    }

    /** v2.5.8-phone: show/hide the search field. Hiding clears
     *  the query (TextWatcher re-shows the full list) and drops
     *  the keyboard. */
    private void toggleSearchRow() {
        View row = findViewById(R.id.searchRow);
        if (row == null) return;
        if (row.getVisibility() == View.VISIBLE) {
            row.setVisibility(View.GONE);
            android.widget.EditText et = findViewById(R.id.etSearch);
            if (et != null) et.setText("");
            hideKeyboard();
        } else {
            row.setVisibility(View.VISIBLE);
            android.widget.EditText et = findViewById(R.id.etSearch);
            if (et != null) {
                et.requestFocus();
                InputMethodManager imm = (InputMethodManager)
                        getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT);
            }
        }
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager)
                getSystemService(Context.INPUT_METHOD_SERVICE);
        View v = getCurrentFocus();
        if (imm != null && v != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    /** Folders first, then files — both in natural (episode-aware) order. */
    private static void sortItems(List<MediaItem> items) {
        Collections.sort(items, new Comparator<MediaItem>() {
            @Override public int compare(MediaItem a, MediaItem b) {
                if (a.isDirectory != b.isDirectory) return a.isDirectory ? -1 : 1;
                return naturalCompare(a.name, b.name);
            }
        });
    }

    /** Compare strings with digit runs compared numerically (E2 < E10). */
    static int naturalCompare(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char ca = a.charAt(i), cb = b.charAt(j);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int si = i, sj = j;
                while (i < a.length() && Character.isDigit(a.charAt(i))) i++;
                while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                long na = Long.parseLong(a.substring(si, i));
                long nb = Long.parseLong(b.substring(sj, j));
                if (na != nb) return Long.compare(na, nb);
            } else {
                if (ca != cb) return Character.toLowerCase(ca) - Character.toLowerCase(cb);
                i++;
                j++;
            }
        }
        return (a.length() - i) - (b.length() - j);
    }
}
