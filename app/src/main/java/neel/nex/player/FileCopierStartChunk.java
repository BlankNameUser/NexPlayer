package neel.nex.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.app.ActivityCompat;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

import jcifs.smb.SmbFile;

/**
 * v2.4-phone: copy ONE file to another folder — every direction:
 * Internal -> SMB / OTG / Internal, SMB -> Internal / OTG / SMB,
 * OTG -> Internal / SMB / OTG. Files only, one at a time, always
 * with the destination picked by the user (BrowserActivity in pick
 * mode) and a conflict ask when the name already exists.
 *
 * What VLC itself has (cloned vlc-android source, read before
 * writing this): VLC has NO file-copy flow — its browser only
 * deletes (ConfirmDeleteDialog, then medialibrary / FileUtils),
 * and its FilePickerActivity only PICKS a path. So there is
 * nothing to port here; the engines are the ones this app already
 * owns, the same two as delete (v2.2):
 *   - local / OTG sides: plain buffered streams on the mounted
 *     filesystem paths (FileInputStream -> FileOutputStream).
 *   - SMB sides: JCIFS-ng streams — SmbFile.getInputStream() to
 *     read, SmbFile.getOutputStream() to write — with the SAME
 *     saved-login resolution as delete/APK install (passed-in
 *     login first, then the saved login in Prefs — never guest).
 * Every direction is just a stream copy between those two engines;
 * the bytes always flow through the phone (no server-side copy).
 *
 * Purely additive: nothing in the browser, player or history is
 * changed except through the callbacks below. A copy never
 * overwrites silently, never leaves a partial file behind, and
 * never touches the app's own files.
 */
/** Chunk of FileCopier — split for size only; behavior identical to the
 *  original single file. See FileCopier for the assembled class. */
abstract class FileCopierStartChunk {

    /** Runtime storage-permission request for a copy on Android 8
     *  and below (WRITE_EXTERNAL_STORAGE). Android 10+ uses the
     *  all-files settings screen instead — no runtime request
     *  exists for it. */
    public static final int REQ_COPY_STORAGE = 2102;

    /** v2.5.3: stream buffer for the sequential copy, 64 KB (the
     *  v2.5.1 512 KB is reverted with the JCIFS uncap — see
     *  SmbClient: a Java buffer larger than the transport ceiling
     *  is pointless, the SMB layer chunks every request to ~64 KB
     *  anyway. The parallel engine below uses its own chunk
     *  buffers. One bounded 64 KB array per copy thread; a whole
     *  file is never loaded into RAM. */
    protected static final int COPY_BUFFER_SIZE = 64 * 1024;

    /** Which side of the copy needs a login. */
    public static final String SIDE_SOURCE = "source";
    public static final String SIDE_DESTINATION = "destination";

    public interface Listener {
        /** The file is copied. destTitle is the friendly name of
         *  the folder it landed in (for the toast). */
        void onCopied(String destUri, String destTitle);
        /** The file was NOT copied; reason is a real one, in plain
         *  words. No partial file is left behind. */
        void onFailed(String reason);
        /** No login on file for one SMB side — the caller should
         *  ask the user to sign in first (BrowserActivity does
         *  this through its pendingCopy flow, the same shape as
         *  pendingDeleteItem), then retry with allowSignInAsk=false. */
        void onNeedsSignIn(String side);
        /** The user cancelled (progress dialog or conflict
         *  dialog) — nothing was copied, no partial file left. */
        void onCancelled();
    }

    /** One resolved login for an SMB side. */
    protected static final class Creds {
        final String user, pass;
        Creds(String u, String p) { user = u; pass = p; }
    }

    /** True when a LOCAL side of the copy would fail for permission
     *  reasons — the caller must ask first (see askStoragePermission),
     *  never attempt the copy and report a generic failure. SMB-only
     *  copies need no storage permission. */
    public static boolean storagePermissionMissing(Activity activity) {
        return FileDeleter.storagePermissionMissing(activity);
    }

    /** Ask for the storage permission a local copy needs, in plain
     *  words. Android 10+: the all-files-access system screen (the
     *  same screen PermissionsActivity uses). Android 8 and below:
     *  a normal runtime permission request, whose result lands in
     *  onRequestPermissionsResult(REQ_COPY_STORAGE). */
    public static void askStoragePermission(final Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        new AlertDialog.Builder(activity)
                .setTitle(R.string.copy_no_permission_title)
                .setMessage(R.string.copy_no_permission_msg)
                .setPositiveButton(R.string.copy_open_settings,
                        new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            try {
                                Intent i = new Intent(
                                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                                i.setData(Uri.parse("package:" + activity.getPackageName()));
                                activity.startActivity(i);
                            } catch (Exception e) {
                                activity.startActivity(new Intent(
                                        Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                            }
                        } else {
                            ActivityCompat.requestPermissions(activity,
                                    new String[]{android.Manifest.permission
                                            .WRITE_EXTERNAL_STORAGE},
                                    REQ_COPY_STORAGE);
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * Entry point, called on the UI thread after the user picked a
     * destination folder in the picker. srcUser/srcPass are the
     * login the SOURCE folder was opened with; destUser/destPass
     * are the login the DESTINATION folder was opened with (both
     * may be empty — saved logins in Prefs are tried next, exactly
     * like delete). allowSignInAsk=false means: do NOT bounce back
     * to onNeedsSignIn (the user already signed in once and it
     * still failed) — report "Sign-in rejected" instead, so it can
     * never loop dialogs.
     */
    public static void startCopy(final Activity activity, final MediaItem src,
                                 final String srcFolderUri,
                                 final String srcUser, final String srcPass,
                                 final String destFolderUri, final boolean destIsSmb,
                                 final String destUser, final String destPass,
                                 final String destTitle,
                                 final SmbClient smb,
                                 final boolean allowSignInAsk,
                                 final Listener listener) {
        if (activity == null || activity.isFinishing() || src == null
                || listener == null || destFolderUri == null
                || destFolderUri.isEmpty()) {
            return;
        }
        if (src.isDirectory) return; // files only, one at a time
        // A local side needs the storage permission — ask FIRST,
        // never attempt a copy that is guaranteed to fail.
        if ((!src.isSmb || !destIsSmb) && storagePermissionMissing(activity)) {
            askStoragePermission(activity);
            return;
        }
        // Resolve the logins for the SMB sides now, on the UI
        // thread (Prefs reads are cheap). A missing login bounces
        // to onNeedsSignIn before any I/O is attempted.
        final Creds srcCreds = src.isSmb ? FileCopierBatchStartChunk.resolveCreds(activity, src.uri, srcUser, srcPass) : null;
        final Creds destCreds = destIsSmb ? FileCopierBatchStartChunk.resolveCreds(activity, destFolderUri, destUser, destPass) : null;
        if (src.isSmb && srcCreds == null) {
            if (allowSignInAsk) listener.onNeedsSignIn(SIDE_SOURCE);
            else listener.onFailed("Sign-in rejected — NexPlayer could not copy this file.");
            return;
        }
        if (destIsSmb && destCreds == null) {
            if (allowSignInAsk) listener.onNeedsSignIn(SIDE_DESTINATION);
            else listener.onFailed("Sign-in rejected — NexPlayer could not copy this file.");
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                prepareAndCopy(activity, src, srcFolderUri, srcCreds,
                        destFolderUri, destIsSmb, destCreds, destTitle,
                        smb, listener);
            }
        }).start();
    }

    /** Prep on a background thread (stat + free space + conflict
     *  check are all I/O): size the source, refuse a same-file
     *  copy, check free space on the destination, and find whether
     *  the name already exists there. A conflict is asked on the
     *  UI thread; the actual copy runs after the answer. */
    protected static void prepareAndCopy(final Activity activity, final MediaItem src,
                                       final String srcFolderUri, final Creds srcCreds,
                                       final String destFolderUri, final boolean destIsSmb,
                                       final Creds destCreds, final String destTitle,
                                       final SmbClient smb, final Listener listener) {
        // Safety: only copy a file that lives inside the folder the
        // user was browsing — never anything outside it.
        if (!FileCopierBatchStartChunk.isInsideFolder(src, srcFolderUri)) {
            FileCopier.failOnUi(activity, listener, "That file is not in this folder.");
            return;
        }
        // v3.4: the name comes from the server — refuse one that
        // could climb out of the destination ("../x", "a/b").
        if (!FolderTree.isSafeName(src.name)) {
            FileCopier.failOnUi(activity, listener, "This file's name could write outside the "
                    + "destination folder, so it was not copied.");
            return;
        }
        final String destFileUri = FileCopierBatchStartChunk.joinName(destFolderUri, src.name);
        if (!FileCopierBatchStartChunk.destContained(destFolderUri, destFileUri)
                || (!destIsSmb && !FileCopierBatchStartChunk
                        .localDestSymlinkSafe(destFolderUri, destFileUri))) {
            FileCopier.failOnUi(activity, listener, "This file's name could write outside the "
                    + "destination folder, so it was not copied.");
            return;
        }
        // Same-file guard: copying a file onto itself must never
        // truncate it to zero bytes.
        if (FileCopierBatchStartChunk.sameFile(src, destFileUri)) {
            FileCopier.failOnUi(activity, listener, "Source and destination are the same file.");
            return;
        }
        // Stat the source (for progress + the free-space check).
        long size = -1;
        try {
            if (src.isSmb) {
                SmbFile sf = smb.openFile(src.uri, srcCreds.user, srcCreds.pass);
                size = sf.length();
            } else {
                size = new File(src.uri).length();
            }
        } catch (Exception e) {
            FileCopier.failOnUi(activity, listener, FileCopierBatchStartChunk.classifyError(e, true));
            return;
        }
        // Free space on the destination — refuse before copying a
        // single byte when it cannot fit. A failed check (some
        // servers do not report it) is skipped, never fatal.
        if (size > 0) {
            try {
                long free = -1;
                if (destIsSmb) {
                    SmbFile df = smb.openFile(FileCopierBatchStartChunk.ensureTrailingSlash(destFolderUri),
                            destCreds.user, destCreds.pass);
                    try { free = df.getDiskFreeSpace(); } catch (Exception ignored) {}
                } else {
                    free = new File(destFolderUri).getUsableSpace();
                }
                if (free >= 0 && free < size) {
                    FileCopier.failOnUi(activity, listener,
                            "Not enough space on the destination — this file needs "
                            + MediaItem.formatSize(size) + ".");
                    return;
                }
            } catch (Exception ignored) { /* check skipped */ }
        }
        // Does the name already exist at the destination?
        boolean exists = false;
        try {
            if (destIsSmb) {
                exists = smb.openFile(destFileUri, destCreds.user, destCreds.pass).exists();
            } else {
                exists = new File(destFileUri).exists();
            }
        } catch (Exception e) {
            FileCopier.failOnUi(activity, listener, FileCopierBatchStartChunk.classifyError(e, false));
            return;
        }
        final long fSize = size;
        final boolean fExists = exists;
        FileCopier.runOnUi(activity, new Runnable() {
            @Override public void run() {
                if (activity.isFinishing()) return;
                if (fExists) {
                    // Conflict — ask, never silently overwrite or
                    // silently skip. "Keep both" is pre-computed on
                    // the background thread below (first free name),
                    // so the dialog itself never does I/O.
                    new Thread(new Runnable() {
                        @Override public void run() {
                            final String keepBoth = FileCopierTransferChunk.firstFreeName(activity, smb,
                                    destFolderUri, destIsSmb, destCreds, src.name);
                            FileCopier.runOnUi(activity, new Runnable() {
                                @Override public void run() {
                                    if (activity.isFinishing()) return;
                                    showConflictDialog(activity, src, srcCreds,
                                            destFolderUri,
                                            destIsSmb, destCreds, destTitle, smb,
                                            fSize, keepBoth, listener);
                                }
                            });
                        }
                    }).start();
                } else {
                    FileCopierRunChunk.runCopy(activity, src, srcCreds, destFileUri, destIsSmb,
                            destCreds, destTitle, smb, fSize, listener);
                }            }
        });
    }

    /** The conflict ask: Overwrite / Keep both ("name (1).ext") /
     *  Cancel. The destination path is shown plainly so there is
     *  no doubt where the file is going. srcCreds is carried
     *  through (the source login may be passed-in, not saved — it
     *  must not be re-resolved from Prefs only). */
    protected static void showConflictDialog(final Activity activity, final MediaItem src,
                                           final Creds srcCreds,
                                           final String destFolderUri, final boolean destIsSmb,
                                           final Creds destCreds, final String destTitle,
                                           final SmbClient smb, final long size,
                                           final String keepBothName,
                                           final Listener listener) {
        // 4.1 Phase 4: the design's conflict dialog (§4.14) — Keep
        // both, Overwrite, Cancel (one file: nothing else to skip to).
        CopySheet.askConflict(activity, src.name, destFolderUri, keepBothName, 0, false,
                (choice, applyAll) -> {
                    if (choice == 0) {
                        FileCopierRunChunk.runCopy(activity, src, srcCreds, FileCopierBatchStartChunk.joinName(destFolderUri, src.name),
                                destIsSmb, destCreds, destTitle, smb, size, listener);
                    } else if (choice == 1) {
                        FileCopierRunChunk.runCopy(activity, src, srcCreds, FileCopierBatchStartChunk.joinName(destFolderUri, keepBothName),
                                destIsSmb, destCreds, destTitle, smb, size, listener);
                    } else {
                        listener.onCancelled();
                    }
                });
    }

    /** The actual copy, on a background thread, with a progress
     *  dialog (percent + Cancel). srcCreds may be null here only
     *  when it comes from the conflict dialog — re-resolve it from
     *  Prefs the same way startCopy did (the source login never
     *  changes mid-copy). Cancelling stops the copy and removes
     *  the partial destination file. Any failure removes the
     *  partial destination file too. */
}
