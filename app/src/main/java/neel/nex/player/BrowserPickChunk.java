package neel.nex.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;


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
/** Chunk of BrowserActivity — split for size only; behavior identical to the
 *  original single file. See BrowserActivity for the assembled class. */
abstract class BrowserPickChunk extends BrowserMiscChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void load();
    protected abstract void loadShares(final String host);
    protected abstract void syncAdapterCreds();
    protected void pushPickNav() {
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
    protected void onPickBack() {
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
    protected void onPickConfirm() {
        if (!isPickFolder()) return;
        Intent data = new Intent();
        data.putExtra(EXTRA_DEST_URI, ensureTrailingSlash(currentUri));
        data.putExtra(EXTRA_DEST_IS_SMB, mode == MODE_SMB);
        // Local-only module picker never leaks SMB credentials.
        data.putExtra(EXTRA_DEST_USER, pickLocalOnly ? "" : smbUser);
        data.putExtra(EXTRA_DEST_PASS, pickLocalOnly ? "" : smbPass);
        data.putExtra(EXTRA_DEST_TITLE, pickFolderTitle());
        if (pickLocalOnly) {
            String path = currentUri;
            while (path.length() > 1 && path.endsWith("/"))
                path = path.substring(0, path.length() - 1);
            data.putExtra(neel.nex.player.modules.host.ModuleHost
                    .EXTRA_PICKED_FOLDER, path);
            data.putExtra(neel.nex.player.modules.host.ModuleHost
                    .EXTRA_PICKED_FOLDER_TITLE, pickFolderTitle());
        }
        setResult(Activity.RESULT_OK, data);
        finish();
    }

    /** v2.4-phone: is the current pick level a real folder that a
     *  file can be copied into? */
    protected boolean isPickFolder() {
        if (pickRoot || pickUsbList) return false;
        if (mode == MODE_LOCAL) return false; // server / shares list
        if (pickLocalOnly && mode != MODE_INTERNAL) return false;
        return currentUri != null && !currentUri.isEmpty()
                && (!pickLocalOnly || currentUri.startsWith("/"));
    }

    /** v2.4-phone: enable the "Copy here" button only on a real
     *  folder. 4.1 Phase 4: the same test shows "New folder" and the
     *  free space of the folder on screen. */
    protected void updateCopyHereButton() {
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
    protected void updatePickTitle() {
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
    protected String pickCrumbFor(String uri) {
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
    protected void updateFreeSpace() {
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
    protected void setupPickMode(Intent intent) {
        pickMove = intent.getBooleanExtra(EXTRA_PICK_MOVE, false);
        pickLocalOnly = intent.getBooleanExtra(EXTRA_PICK_LOCAL_ONLY, false);
        pickSummary = intent.getStringExtra(EXTRA_PICK_SUMMARY);
        findViewById(R.id.btnViewMode).setVisibility(View.GONE);
        findViewById(R.id.btnPin).setVisibility(View.GONE);
        findViewById(R.id.btnSearch).setVisibility(View.GONE);
        findViewById(R.id.toolbarRow).setVisibility(View.GONE);
        playback.hideLastPlayedChip();
        android.widget.ImageButton x = findViewById(R.id.btnBack);
        x.setImageResource(R.drawable.ic_close);
        x.setContentDescription(getString(android.R.string.cancel));
        // Local-only: no storage tabs at all (internal only).
        findViewById(R.id.pickTabsScroll).setVisibility(
                pickLocalOnly ? View.GONE : View.VISIBLE);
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
        if (pickLocalOnly) here.setText("Use this folder");
        else here.setText(pickMove ? R.string.move_here : R.string.copy_here);
        here.setOnClickListener(v -> onPickConfirm());
        selectPickTab("internal", false);
    }

    /** 4.1 Phase 4: the storage tabs — Internal, one per saved SMB
     *  server, USB (dimmed when no drive is connected). */
    protected void buildPickTabs() {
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
    protected void selectPickTab(String key, boolean reload) {
        if (pickLocalOnly) key = "internal"; // never SMB/USB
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
    protected void showNewFolderDialog() {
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
    protected String pickFolderTitle() {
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

    protected static String ensureTrailingSlash(String u) {
        return u.endsWith("/") ? u : u + "/";
    }

    /** 4.1: Play all — the video in progress if there is one, else
     *  the Up-next episode, else the first video. */
}
