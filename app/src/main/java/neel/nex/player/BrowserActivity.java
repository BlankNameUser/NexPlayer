package neel.nex.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Toast;
import android.widget.EditText;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Folder browser — internal storage, Local Network (SMB servers/shares) and
 * SMB shares. List + grid views, local thumbnails, next-episode
 * auto-highlight, pin-to-home favourites. v8: the blurred glimpse header
 * is DELETED (it was a 140dp band that showed a black cached frame —
 * "why does it exist?" — it served no purpose the list itself does not).
 */
public class BrowserActivity extends BrowserSignInChunk {
    @Override protected BrowserActivity selfBrowserActivity() { return this; }
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        smb = new SmbClient(this);
        setContentView(R.layout.activity_browser);
        Intent intent = getIntent();
        mode = intent.getIntExtra(EXTRA_MODE, MODE_INTERNAL);
        autoplayPending = savedInstanceState == null && intent.getBooleanExtra(EXTRA_AUTOPLAY, false);
        playUriPending = savedInstanceState == null ? intent.getStringExtra(EXTRA_PLAY_URI) : null;
        currentUri = intent.getStringExtra(EXTRA_URI);
        sourceModuleId = intent.getStringExtra(EXTRA_SOURCE_MODULE);
        moduleCrumb = intent.getStringExtra(EXTRA_MODULE_CRUMB);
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
        CastHeader.attach(this, findViewById(R.id.btnCast),
                false);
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
            if (mode == MODE_MODULE) btnSignIn.setText(R.string.browser_try_again);
            btnSignIn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    // 5.3: in a module's folder this button is Try again.
                    if (mode == MODE_MODULE) { load(); return; }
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
                                            SecUtil.sensitiveClip(getString(R.string.browser_diagnostics_label),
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
        CastHeader.refresh(this, findViewById(R.id.btnCast),
                false);
        if (pickMode && findViewById(R.id.btnCast) != null)
            findViewById(R.id.btnCast)
                    .setVisibility(android.view.View.GONE);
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
        // 5.3: network-source modules search only while this shows.
        syncNetworkVisible(isNetworkRoot());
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
        syncNetworkVisible(false);
        UsbStorageMonitor.unregister(this, usbReceiver);
        usbReceiver = null;
    }

    private boolean networkVisibleSent;
    private final Runnable networkReload = () -> {
        if (!isFinishing() && !isDestroyed() && isNetworkRoot()) load();
    };

    @Override protected boolean isNetworkRoot() {
        return mode == MODE_LOCAL && !showingShares && !pickMode;
    }

    /** 5.3: tells network-source modules (once per change) whether the
     *  Network list is on screen, and registers this screen for their
     *  refresh requests while it is. */
    @Override protected void syncNetworkVisible(boolean on) {
        if (on) NetworkSourceSlots.setRefreshTarget(networkReload);
        else NetworkSourceSlots.clearRefreshTarget(networkReload);
        if (on == networkVisibleSent) return;
        networkVisibleSent = on;
        NetworkSourceSlots.visible(NetworkSourceSlots.active(this), this, on);
    }

    /** v2.0: if this folder lives on a USB volume that was just
     *  unplugged, go back Home safely — no crash, no stuck screen.
     *  Internal storage (the primary shared storage dir) never
     *  triggers this, and SMB folders are untouched (mode check). */
    protected void onUsbVolumesChanged() {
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
    protected void syncAdapterCreds() {
        if (adapter != null) adapter.setSmbCreds(smbUser, smbPass);
    }

    /** 4.1: the 12sp line under the folder title (design §3), e.g.
     *  "NAS-Home › TV › Severance". Built from the current URI: SMB
     *  host/share/path, or the path under internal storage. Hidden
     *  where there is no folder (Local Network root, picker root). */
    protected void updateBreadcrumb() {
        if (pickMode) { updatePickTitle(); return; }
        TextView sub = findViewById(R.id.tvSubtitle);
        if (sub == null) return;
        // 5.3: a module folder (DLNA) shows its trail of names; its
        // link is a server address, never something to read.
        String crumb = mode == MODE_MODULE ? (moduleCrumb == null ? "" : moduleCrumb)
                : breadcrumbFor(currentUri, getString(R.string.browser_phone));
        if (mode == MODE_ALL_VIDEOS || pickRoot || crumb.isEmpty()) {
            sub.setVisibility(View.GONE);
        } else {
            sub.setText(crumb);
            sub.setVisibility(View.VISIBLE);
        }
    }
}
