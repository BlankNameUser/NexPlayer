package neel.nex.player;

import android.app.Dialog;
import android.content.Intent;
import android.net.Uri;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.widget.ImageViewCompat;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 4.1: the ⋮ menu on every video, folder and audio row (design §4.6)
 * and the actions behind it: Play / Resume / Play from start, Play all,
 * Mark as watched / unwatched, Favorites, Copy to, Move to, Rename,
 * Share, Details, Delete.
 *
 * Copy, Move and Delete reuse SelectionManager's flows (the same
 * picker, sign-in, permission and conflict handling as multi-select).
 * Share is for files on this phone only — on a network file it is
 * shown, greyed, with the reason.
 */
final class ItemMenu {
    /** Most files one folder share hands to the share sheet. */
    private static final int MAX_SHARE_FILES = 100;

    private final BrowserActivity a;

    ItemMenu(BrowserActivity activity) { a = activity; }

    /** Should this row show a ⋮ button at all? */
    boolean hasMenu(MediaItem item) {
        if (a.pickMode || item == null || item.uri == null) return false;
        if (!(item.isDirectory || item.isVideo() || item.isAudio())) return false;
        return a.selection.isSelectable(item);
    }

    // ------------------------------------------------------------ sheet

    void show(final MediaItem item) {
        final Dialog d = new Dialog(a, R.style.NexSheet);
        View root = LayoutInflater.from(d.getContext()).inflate(R.layout.sheet_item_menu, null);
        d.setContentView(root);
        Window w = d.getWindow();
        if (w != null) {
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
        }
        bindHeader(root, item);
        LinearLayout list = root.findViewById(R.id.sheetActions);
        // 5.3: a module's Network row (DLNA server): Forget only.
        if (item.sourceRowId != null) {
            add(d, list, R.drawable.ic_delete, a.getString(R.string.menu_forget), false, () -> {
                neel.nex.player.modules.host.NexModuleNetworkSource src =
                        NetworkSourceSlots.byId(a, item.sourceModuleId);
                if (src != null) {
                    try { src.onForgetRow(a, item.sourceRowId); }
                    catch (Throwable t) { NetworkSourceSlots.warn(item.sourceModuleId + ": onForgetRow failed", t); }
                }
                a.load();
            });
            d.show();
            return;
        }
        // 5.3: a module's folder (DLNA) is read-only: Details only.
        if (a.mode == BrowserActivity.MODE_MODULE) {
            add(d, list, R.drawable.ic_info, a.getString(R.string.menu_details), false, () -> details(item));
            d.show();
            return;
        }
        boolean video = !item.isDirectory && item.isVideo();
        if (item.isDirectory) {
            add(d, list, R.drawable.ic_folder, a.getString(R.string.menu_open), false, () -> a.playback.onItemClick(item));
            add(d, list, R.drawable.ic_play, a.getString(R.string.menu_play_all), false, () -> a.playback.playAll(item));
            final boolean fav = new Prefs(a).isFavoriteUri(item.uri);
            add(d, list, fav ? R.drawable.ic_star : R.drawable.ic_star_outline,
                    a.getString(fav ? R.string.menu_fav_remove : R.string.menu_fav_add), false,
                    () -> toggleFavorite(item));
        } else {
            long resume = video ? a.history.resumePosition(item.uri) : -1;
            add(d, list, R.drawable.ic_play, resume > 0
                    ? a.getString(R.string.menu_resume_from, clock(resume))
                    : a.getString(R.string.menu_play), false, () -> a.playback.onItemClick(item));
            // 5.4.17: Send to TV (Cast module installed+on
            // only). Connected: this file casts at once via
            // normal play routing. Not connected: Displays
            // first, then this file casts. Resume position
            // and .vtt sidecar travel as in normal play.
            if (video && CastHostState.isEnabled(a)) {
                boolean connected = CastHeader.connected();
                add(d, list, R.drawable.ic_cast_outline,
                        connected
                                ? "Send to TV · "
                                        + CastHostState.get()
                                                .deviceName()
                                : "Send to TV",
                        false, () -> sendToTv(item));
            }
            if (video) {
                add(d, list, R.drawable.ic_replay, a.getString(R.string.menu_play_start), false,
                        () -> a.playback.playFromStart(item));
                final boolean watched = a.history.isWatched(item.uri);
                add(d, list, R.drawable.ic_done, a.getString(watched
                        ? R.string.menu_mark_unwatched : R.string.menu_mark_watched), false,
                        () -> markWatched(Collections.singletonList(item), !watched));
            }
        }
        // R10: an item mid-copy/move (sheet hidden or not) cannot be
        // copied, moved, renamed, shared or deleted until the
        // transfer finishes — the rows say why instead of acting.
        boolean busy = TransferService.isInFlight(item.uri);
        View copy = add(d, list, R.drawable.ic_copy, a.getString(R.string.menu_copy), true,
                () -> a.selection.startCopyFlow(Collections.singletonList(item)));
        View move = add(d, list, R.drawable.ic_move, a.getString(R.string.menu_move), false,
                () -> a.selection.startMoveFlow(Collections.singletonList(item)));
        View ren = add(d, list, R.drawable.ic_edit, a.getString(R.string.menu_rename), false, () -> rename(item));
        View share = add(d, list, R.drawable.ic_share, a.getString(R.string.menu_share), false, () -> share(item));
        if (item.isSmb) disable(share, a.getString(R.string.menu_share_smb_note));
        if (new Prefs(a).modulesTabShown()) addModuleRows(d, list, item);
        add(d, list, R.drawable.ic_info, a.getString(R.string.menu_details), false, () -> details(item));
        View del = add(d, list, R.drawable.ic_delete, a.getString(R.string.menu_delete), true, () -> confirmDelete(item));
        if (busy) {
            String note = a.getString(R.string.fileops_in_transfer_note);
            disable(copy, note);
            disable(move, note);
            disable(ren, note);
            if (!item.isSmb) disable(share, note);
            disable(del, note);
        }
        int red = ContextCompat.getColor(a, R.color.nex_red);
        ((TextView) del.findViewById(R.id.actionLabel)).setTextColor(red);
        ImageViewCompat.setImageTintList(del.findViewById(R.id.actionIcon),
                android.content.res.ColorStateList.valueOf(red));
        d.show();
    }

    private void bindHeader(View root, MediaItem item) {
        ((TextView) root.findViewById(R.id.sheetName)).setText(item.displayName());
        ((TextView) root.findViewById(R.id.sheetMeta)).setText(metaFor(item));
        ImageView thumb = root.findViewById(R.id.sheetThumb);
        if (!item.isDirectory && item.isVideo()) {
            // 4.1.4: 🎬 emoji placeholder on the accent-soft tile,
            // same as the rows — a real frame replaces it (the
            // loader hides the emoji), badges/meta untouched.
            thumb.setBackgroundColor(Themes.color(a, R.attr.nexAccentSoft));
            TextView emoji = addEmojiOverlay(thumb, "\uD83C\uDFAC"); // 🎬
            a.thumbs.load(item, thumb, a.smbUser, a.smbPass, null, emoji);
        } else if (!item.isDirectory && item.isAudio()) {
            // 4.1.3: 🎵 emoji as text, same as the rows — no vector
            // notes. The sheet layout is not ours to edit, so the
            // emoji is an overlay TextView in the thumb's frame.
            thumb.setBackgroundColor(Themes.color(a, R.attr.nexAccentSoft));
            thumb.setImageDrawable(null);
            thumb.setPadding(0, 0, 0, 0);
            ImageViewCompat.setImageTintList(thumb, null);
            addEmojiOverlay(thumb, "\uD83C\uDFB5"); // 🎵
        } else if (!item.isDirectory && item.isApk()) {
            // 4.1.4: real launcher icon over the generic fallback
            // (APKs have no ⋮ menu today; this keeps the header
            // correct if that ever changes).
            thumb.setBackgroundColor(Themes.color(a, R.attr.nexAccentSoft));
            thumb.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            int pad = Math.round(6 * a.getResources().getDisplayMetrics().density);
            thumb.setPadding(pad, pad, pad, pad);
            thumb.setImageResource(R.drawable.ic_apk);
            ImageViewCompat.setImageTintList(thumb,
                    android.content.res.ColorStateList.valueOf(Themes.color(a, R.attr.nexAccentFg)));
            ApkIconLoader.load(a, item, thumb, a.smbUser, a.smbPass,
                    Math.round(4 * a.getResources().getDisplayMetrics().density));
        } else {
            thumb.setBackgroundColor(Themes.color(a, R.attr.nexAccentSoft));
            thumb.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            int pad = Math.round(6 * a.getResources().getDisplayMetrics().density);
            thumb.setPadding(pad, pad, pad, pad);
            thumb.setImageResource(R.drawable.ic_folder);
            ImageViewCompat.setImageTintList(thumb,
                    android.content.res.ColorStateList.valueOf(Themes.color(a, R.attr.nexAccentFg)));
        }
    }

    /** Centred emoji overlay filling the sheet thumb's frame. */
    private TextView addEmojiOverlay(ImageView thumb, String emojiText) {
        android.widget.FrameLayout frame =
                (android.widget.FrameLayout) thumb.getParent();
        TextView emoji = new TextView(a);
        emoji.setText(emojiText);
        emoji.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 22f);
        emoji.setGravity(android.view.Gravity.CENTER);
        emoji.setIncludeFontPadding(false);
        emoji.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        frame.addView(emoji, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        return emoji;
    }

    /** "1080p · 17 min left · 1.8 GB" (video), "Folder", "Audio · 8 MB". */
    private String metaFor(MediaItem item) {
        List<String> parts = new ArrayList<>();
        if (item.isDirectory) {
            parts.add(a.getString(R.string.fileops_folder));
        } else if (item.isVideo()) {
            String res = a.thumbs.resolutionFor(item.uri);
            if (res != null) parts.add(res);
            long dur = a.history.durationMs(item.uri), pos = a.history.resumePosition(item.uri);
            if (dur > 0 && pos > 0) parts.add(a.getString(R.string.fileops_left, minutes(dur - pos)));
            else if (dur > 0) parts.add(minutes(dur));
        } else if (item.isApk()) {
            parts.add(a.getString(R.string.row_apk));
        } else {
            parts.add(a.getString(R.string.fileops_audio));
        }
        if (item.size > 0) parts.add(MediaItem.formatSize(item.size));
        return android.text.TextUtils.join(" · ", parts);
    }

    /** Module rows: legacy itemMenuLabel rows (local items only, lock
     *  icon, a File), then 5.2 item actions (local and SMB, own icon,
     *  "item-actions" permission, login-free URI). */
    private void addModuleRows(Dialog d, LinearLayout list, MediaItem item) {
        if (!item.isSmb) {
            for (ModuleLoader.Loaded mod
                    : neel.nex.player.modules.host.ModuleRegistry.itemMenuModules(a)) {
                add(d, list, R.drawable.ic_lock, mod.module.itemMenuLabel(), false,
                        () -> mod.module.onItemMenu(a, new File(item.uri),
                                item.isDirectory, item.name, () -> a.load()));
            }
        }
        List<ItemActionSlots.Entry> entries = new ArrayList<>();
        for (ModuleLoader.Loaded l : ModuleLoader.installed(a)) {
            if (l.module instanceof neel.nex.player.modules.host.NexModuleItemActions
                    && l.manifest.permissions.contains(ItemActionSlots.PERMISSION))
                entries.add(new ItemActionSlots.Entry(l.manifest.id,
                        (neel.nex.player.modules.host.NexModuleItemActions) l.module));
        }
        if (entries.isEmpty()) return;
        PlayerModuleSlots.FeatureCheck check = (moduleId, featureId) ->
                ModuleFeatureStore.enabled(a, moduleId, featureId);
        String uri = ItemActionSlots.moduleUri(item.uri, item.isSmb);
        for (ItemActionSlots.Row r : ItemActionSlots.rows(entries, check, item.isDirectory)) {
            View row = add(d, list, R.drawable.ic_grid, r.action.label, false,
                    () -> ItemActionSlots.run(r, a, uri, item.isDirectory, item.name, () -> a.load()));
            android.graphics.drawable.Drawable icon = moduleIcon(r.entry.moduleId, r.action.iconAsset);
            if (icon != null) ((ImageView) row.findViewById(R.id.actionIcon)).setImageDrawable(icon);
        }
    }

    /** A module's signed PNG asset as a drawable, or null (bad/missing:
     *  the row keeps the generic module icon). Tinted by the row's
     *  existing icon tint, like the host's own icons. */
    private android.graphics.drawable.Drawable moduleIcon(String moduleId, String asset) {
        if (asset == null) return null;
        byte[] png = ModuleLoader.asset(moduleId, asset);
        if (png == null) return null;
        try {
            android.graphics.Bitmap bm =
                    android.graphics.BitmapFactory.decodeByteArray(png, 0, png.length);
            return bm == null ? null : new android.graphics.drawable.BitmapDrawable(a.getResources(), bm);
        } catch (Throwable t) {
            return null;
        }
    }

    private View add(final Dialog d, LinearLayout list, int icon, String label, boolean ruleBefore,
                     final Runnable action) {
        if (ruleBefore && list.getChildCount() > 0) {
            View rule = new View(a);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
            lp.setMargins(dp(20), dp(6), dp(20), dp(6));
            rule.setBackgroundColor(Themes.color(a, R.attr.nexDivider));
            list.addView(rule, lp);
        }
        View row = LayoutInflater.from(d.getContext()).inflate(R.layout.item_sheet_action, list, false);
        ((ImageView) row.findViewById(R.id.actionIcon)).setImageResource(icon);
        ((TextView) row.findViewById(R.id.actionLabel)).setText(label);
        row.setOnClickListener(v -> {
            d.dismiss();
            action.run();
        });
        list.addView(row);
        return row;
    }

    private void disable(View row, String note) {
        row.setEnabled(false);
        row.setClickable(false);
        row.setAlpha(0.45f);
        TextView n = row.findViewById(R.id.actionNote);
        n.setText(note);
        n.setVisibility(View.VISIBLE);
        row.setContentDescription(a.getString(R.string.fileops_unavailable,
                ((TextView) row.findViewById(R.id.actionLabel)).getText(), note));
    }

    /** Send to TV: cast this file, picking a TV first when
     *  none is selected. Normal play routing does the cast
     *  (portrait cast screen + notification), so subtitles,
     *  resume and SMB login behave exactly as Play. */
    private void sendToTv(MediaItem item) {
        if (CastHeader.connected()) {
            a.playback.onItemClick(item);
            return;
        }
        CastHostState.openDisplays(a,
                () -> a.playback.onItemClick(item), null);
    }

    // ---------------------------------------------------------- actions

    /** Mark videos watched / unwatched (the selection bar uses it too). */
    void markWatched(List<MediaItem> items, boolean watched) {
        List<String> uris = new ArrayList<>();
        for (MediaItem it : items) if (!it.isDirectory && it.isVideo()) uris.add(it.uri);
        if (uris.isEmpty()) {
            Toast.makeText(a, R.string.menu_watched_none, Toast.LENGTH_SHORT).show();
            return;
        }
        a.history.setWatched(uris, watched);
        String msg = uris.size() == 1
                ? a.getString(watched ? R.string.menu_marked_watched : R.string.menu_marked_unwatched)
                : a.getString(watched ? R.string.menu_marked_n_watched : R.string.menu_marked_n_unwatched, uris.size());
        Toast.makeText(a, msg, Toast.LENGTH_SHORT).show();
        a.load();
    }

    private void toggleFavorite(MediaItem item) {
        Prefs p = new Prefs(a);
        if (p.isFavoriteUri(item.uri)) {
            p.removeFavoriteUri(item.uri);
            Toast.makeText(a, R.string.fileops_fav_removed, Toast.LENGTH_SHORT).show();
        } else {
            p.addFavorite(item.name + "|" + item.uri);
            Toast.makeText(a, R.string.fileops_fav_added, Toast.LENGTH_SHORT).show();
        }
    }

    private void details(MediaItem item) {
        Intent i = new Intent(a, DetailsActivity.class);
        i.putExtra(DetailsActivity.EXTRA_NAME, item.name);
        i.putExtra(DetailsActivity.EXTRA_URI, item.uri);
        i.putExtra(DetailsActivity.EXTRA_IS_DIR, item.isDirectory);
        i.putExtra(DetailsActivity.EXTRA_IS_SMB, item.isSmb);
        i.putExtra(DetailsActivity.EXTRA_SIZE, item.size);
        i.putExtra(DetailsActivity.EXTRA_RES, a.thumbs.resolutionFor(item.uri));
        i.putExtra(DetailsActivity.EXTRA_SMB_USER, a.smbUser);
        i.putExtra(DetailsActivity.EXTRA_SMB_PASS, a.smbPass);
        i.putExtra(DetailsActivity.EXTRA_KIND, item.kind);
        i.putExtra(DetailsActivity.EXTRA_SOURCE_MODULE, item.sourceModuleId);
        a.startActivityForResult(i, DetailsActivity.REQ_DETAILS);
    }

    // ----------------------------------------------------------- rename

    void rename(final MediaItem item) {
        if (TransferService.isInFlight(item.uri)) {
            Toast.makeText(a, R.string.fileops_in_transfer, Toast.LENGTH_LONG).show();
            return;
        }
        final String[] parts = FileOps.splitExtension(item);
        View v = LayoutInflater.from(a).inflate(R.layout.dialog_rename, null);
        ((TextView) v.findViewById(R.id.renameLabel)).setText(
                item.isDirectory ? R.string.rename_label_folder : R.string.rename_label_file);
        ((TextView) v.findViewById(R.id.renameHelp)).setText(
                item.isDirectory ? R.string.rename_help_folder : R.string.rename_help_file);
        TextView suffix = v.findViewById(R.id.renameSuffix);
        suffix.setText(parts[1]);
        suffix.setVisibility(parts[1].isEmpty() ? View.GONE : View.VISIBLE);
        final EditText et = v.findViewById(R.id.renameInput);
        final TextView err = v.findViewById(R.id.renameError);
        et.setText(parts[0]);
        et.setSelection(parts[0].length());
        final AlertDialog dlg = new AlertDialog.Builder(a).setView(v).create();
        final View ok = v.findViewById(R.id.renameOk);
        v.findViewById(R.id.renameCancel).setOnClickListener(x -> dlg.dismiss());
        // The typed name is used exactly as typed — never trimmed
        // behind the user's back (leading spaces are legal; see
        // FileOps.validateName for the honest SMB trailing rule).
        // Own interface, written when minSdk was 23 (java.util.function needs 24).
        final String[][] attemptCreds = new String[1][];
        // Holder so the attempt can re-run itself after sign-in
        // (a lambda cannot reference its own variable).
        final Runnable[] attemptRef = new Runnable[1];
        final Runnable attempt = () -> {
            String user = attemptCreds[0] == null ? null : attemptCreds[0][0];
            String pass = attemptCreds[0] == null ? null : attemptCreds[0][1];
            String base = et.getText().toString();
            String name = base + parts[1];
            String bad = FileOps.validateName(base.isEmpty() ? "" : name, item.isSmb);
            if (bad != null) { err.setText(bad); err.setVisibility(View.VISIBLE); return; }
            if (name.equals(item.name)) { dlg.dismiss(); return; }
            ok.setEnabled(false);
            boolean allowSignIn = user == null;
            FileOps.rename(a, item, name, a.smb,
                    user == null ? a.smbUser : user, pass == null ? a.smbPass : pass,
                    allowSignIn, new FileOps.RenameListener() {
                @Override public void onRenamed(String newUri) {
                    dlg.dismiss();
                    Toast.makeText(a, R.string.rename_done, Toast.LENGTH_SHORT).show();
                    a.load();
                }
                @Override public void onFailed(String reason) {
                    ok.setEnabled(true);
                    err.setText(reason);
                    err.setVisibility(View.VISIBLE);
                }
                @Override public void onNeedsSignIn() {
                    // Own sign-in dialog, then THIS rename resumes
                    // with the login just typed (the browser's
                    // sign-in has no rename pending to resume).
                    // The rename dialog stays open underneath; a
                    // cancelled sign-in re-enables it with a reason.
                    FileOps.showSignIn(a, SmbClient.hostOf(item.uri),
                            new FileOps.SignInListener() {
                        @Override public void onSignIn(String u, String p) {
                            a.smbUser = u;
                            a.smbPass = p;
                            a.syncAdapterCreds();
                            attemptCreds[0] = new String[]{u, p};
                            attemptRef[0].run();
                        }
                        @Override public void onCancelled() {
                            ok.setEnabled(true);
                            err.setText(R.string.rename_signin_cancelled);
                            err.setVisibility(View.VISIBLE);
                        }
                    });
                }
            });
        };
        attemptRef[0] = attempt;
        final Runnable submit = () -> { attemptCreds[0] = null; attempt.run(); };
        ok.setOnClickListener(x -> submit.run());
        et.setOnEditorActionListener((tv, id, e) -> {
            if (id == EditorInfo.IME_ACTION_DONE) { submit.run(); return true; }
            return false;
        });
        et.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                err.setVisibility(View.GONE);
                ok.setEnabled(s.length() > 0);
            }
        });
        dlg.setOnShowListener(x -> {
            et.requestFocus();
            if (dlg.getWindow() != null) {
                dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            }
        });
        dlg.show();
    }

    // ------------------------------------------------------------ share

    /** Files on this phone only: a video/audio file, or a folder's
     *  videos (that folder only, not subfolders), through Android's
     *  share sheet. Read access is granted per file for that share. */
    private void share(MediaItem item) {
        if (item.isSmb) return;
        if (TransferService.isInFlight(item.uri)) {
            Toast.makeText(a, R.string.fileops_in_transfer, Toast.LENGTH_LONG).show();
            return;
        }
        try {
            ArrayList<Uri> uris = new ArrayList<>();
            String mime;
            if (item.isDirectory) {
                File[] kids = new File(item.uri).listFiles();
                boolean truncated = false;
                if (kids != null) {
                    java.util.Arrays.sort(kids);
                    for (File f : kids) {
                        if (f.isFile() && new MediaItem(f.getName(), f.getAbsolutePath(), false, false, 0).isVideo()) {
                            // Bounded: an unbounded folder share can
                            // hand hundreds of grants to the share
                            // sheet and fail or hang there. Cap it
                            // and tell the user it was capped.
                            if (uris.size() >= MAX_SHARE_FILES) { truncated = true; break; }
                            uris.add(provide(f));
                        }
                    }
                }
                if (truncated) {
                    Toast.makeText(a, a.getString(R.string.fileops_share_truncated,
                            MAX_SHARE_FILES), Toast.LENGTH_LONG).show();
                }
                if (uris.isEmpty()) {
                    Toast.makeText(a, R.string.share_no_videos, Toast.LENGTH_SHORT).show();
                    return;
                }
                mime = "video/*";
            } else {
                uris.add(provide(new File(item.uri)));
                mime = item.isAudio() ? "audio/*" : "video/*";
            }
            Intent send;
            if (uris.size() == 1) {
                send = new Intent(Intent.ACTION_SEND);
                send.putExtra(Intent.EXTRA_STREAM, uris.get(0));
            } else {
                send = new Intent(Intent.ACTION_SEND_MULTIPLE);
                send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
            }
            send.setType(mime);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(Intent.createChooser(send, a.getString(R.string.share_title)));
        } catch (Exception e) {
            NexLog.survived("share", e);
            Toast.makeText(a, R.string.share_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private Uri provide(File f) {
        return FileProvider.getUriForFile(a, ApkInstaller.PROVIDER_AUTHORITY, f);
    }

    // ----------------------------------------------------------- delete

    /** The design's delete confirm (§4.12). Folders take the same
     *  recursive delete as multi-select. */
    void confirmDelete(final MediaItem item) {
        if (TransferService.isInFlight(item.uri)) {
            Toast.makeText(a, R.string.fileops_in_transfer, Toast.LENGTH_LONG).show();
            return;
        }
        String size = item.size > 0 ? " (" + MediaItem.formatSize(item.size) + ")" : "";
        String where = item.isSmb ? SmbClient.hostOf(item.uri)
                : a.getString(R.string.fileops_this_phone);
        String body = a.getString(item.isDirectory ? R.string.delete_body_folder : R.string.delete_body_file,
                item.name, size, where);
        showDeleteConfirm(a, a.getString(item.isDirectory ? R.string.delete_this_folder
                : R.string.delete_this_file), body,
                // Same path as multi-select: asks for storage access or
                // a sign-in first when needed, and resumes after.
                () -> a.selection.deleteItemsNow(Collections.singletonList(item), true));
    }

    /** Shared delete-confirm dialog: red icon circle, title, body,
     *  stacked Delete (red) and Cancel buttons. */
    static void showDeleteConfirm(android.app.Activity act, String title, String body, final Runnable onDelete) {
        View v = LayoutInflater.from(act).inflate(R.layout.dialog_delete, null);
        ((TextView) v.findViewById(R.id.deleteTitle)).setText(title);
        ((TextView) v.findViewById(R.id.deleteBody)).setText(body);
        final AlertDialog dlg = new AlertDialog.Builder(act).setView(v).create();
        v.findViewById(R.id.deleteCancel).setOnClickListener(x -> dlg.dismiss());
        v.findViewById(R.id.deleteOk).setOnClickListener(x -> {
            dlg.dismiss();
            onDelete.run();
        });
        dlg.show();
    }

    // ---------------------------------------------------------- helpers

    private int dp(int v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }

    static String clock(long ms) {
        long s = ms / 1000;
        long h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        return h > 0 ? String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, sec)
                : String.format(java.util.Locale.US, "%d:%02d", m, sec);
    }

    static String minutes(long ms) {
        long min = Math.max(1, Math.round(ms / 60000.0));
        return min >= 60 ? (min / 60) + " h " + (min % 60) + " min" : min + " min";
    }
}
