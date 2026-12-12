package neel.nex.player;

import android.app.Activity;


import java.io.File;

import jcifs.smb.SmbException;
import jcifs.smb.SmbFile;

/**
 * v2.2-phone: delete ONE file — SMB, internal storage or OTG/USB.
 *
 * What VLC itself does (cloned vlc-android source, read before writing
 * this): VLC confirms first (ConfirmDeleteDialog — "Delete <title>?",
 * Delete / Cancel, never silent), then deletes through its medialibrary
 * (which handles local files AND network shares through libVLC's own
 * access modules) and through FileUtils.deleteFile() for plain files
 * (MediaStore row first, then File.delete()). NexPlayer has no
 * medialibrary and no libVLC delete path for SMB, so the two engines
 * here are the ones this app already owns:
 *   - local / OTG: File.delete() on the mounted path (VLC's FileUtils
 *     approach, minus the MediaStore row — NexPlayer keeps no media
 *     index of its own, so there is nothing to keep consistent).
 *   - SMB: JCIFS-ng SmbFile.delete() with the SAME saved login the
 *     browser already uses for that server/share (resolveCreds mirrors
 *     ApkInstaller.resolveCreds: passed-in login first, then the saved
 *     login in Prefs — never guest, never a new auth path).
 *
 * Purely additive: nothing in the browser, player or history is changed
 * except through the callbacks below. Always confirmed, never silent.
 * v2.5-phone: folders are deleted too (recursive — everything inside
 * goes with them), and several items at once through deleteItems().
 * Storage roots (internal root, USB volume roots, SMB share roots,
 * server rows) are never deletable — see isStorageRoot().
 */
public class FileDeleter  extends FileDeleteRunChunk {
    protected static DeleteOutcome deleteFolderSync(Activity activity, MediaItem item,
                                                  SmbClient smb, String user, String pass,
                                                  boolean allowSignInAsk) {
        DeleteOutcome out = new DeleteOutcome();
        java.util.List<FolderTree.Entry> entries;
        Creds creds = null;
        try {
            if (item.isSmb) {
                creds = resolveCreds(activity, item.uri, user, pass);
                if (creds == null) {
                    out.needsSignIn = allowSignInAsk;
                    if (!allowSignInAsk) {
                        out.failure = "Sign-in rejected — NexPlayer could not delete this folder.";
                    }
                    return out;
                }
                entries = FolderTree.walkSmb(smb, item.uri, creds.user, creds.pass);
            } else {
                entries = FolderTree.walkLocal(new File(item.uri));
            }
        } catch (Exception e) {
            out.failure = item.isSmb ? classifySmbError(e) : classifyLocalError(e);
            return out;
        }
        out.total = entries.size() + 1;
        // Deepest first — children before their parent folders.
        java.util.Collections.sort(entries, new java.util.Comparator<FolderTree.Entry>() {
            @Override public int compare(FolderTree.Entry a, FolderTree.Entry b) {
                return FolderTree.depth(b.rel) - FolderTree.depth(a.rel);
            }
        });
        String firstFailure = null;
        String failedName = null;
        for (FolderTree.Entry en : entries) {
            try {
                boolean ok;
                if (item.isSmb) {
                    smb.openFile(en.uri, creds.user, creds.pass).delete();
                    ok = true;
                } else {
                    ok = new File(en.uri).delete();
                }
                if (ok) {
                    out.deleted++;
                    out.deletedUris.add(keyFor(en.uri, item.isSmb));
                } else if (firstFailure == null) {
                    firstFailure = "Could not delete it — it may be in use by another app.";
                    failedName = en.name;
                }
            } catch (Exception e) {
                if (firstFailure == null) {
                    firstFailure = item.isSmb ? classifySmbError(e) : classifyLocalError(e);
                    failedName = en.name;
                }
            }
        }
        // The folder itself, last — empty now, unless a child failed.
        try {
            boolean ok;
            if (item.isSmb) {
                smb.openFile(item.uri, creds.user, creds.pass).delete();
                ok = true;
            } else {
                ok = new File(item.uri).delete();
            }
            if (ok) {
                out.deleted++;
                out.deletedUris.add(keyFor(item.uri, item.isSmb));
            } else if (firstFailure == null) {
                firstFailure = "Could not delete this folder — it may be in use by another app.";
                failedName = item.name;
            }
        } catch (Exception e) {
            if (firstFailure == null) {
                firstFailure = item.isSmb ? classifySmbError(e) : classifyLocalError(e);
                failedName = item.name;
            }
        }
        if (firstFailure != null) {
            out.failure = "Deleted " + out.deleted + " of " + out.total
                    + " items — could not delete “" + failedName + "”: " + firstFailure;
        }
        return out;
    }

    /** Safety: only ever delete a file that lives inside the folder the
     *  user is browsing — never the folder itself, never the share root,
     *  never anything outside it. Local: canonical-path prefix (so
     *  ".." tricks cannot escape). SMB: URI prefix (both are smb://
     *  URIs and the folder URI ends with '/'). */
    protected static boolean isInsideFolder(MediaItem item, String folderUri) {
        if (item == null || item.uri == null || folderUri == null || folderUri.isEmpty()) {
            return false;
        }
        if (item.uri.equals(folderUri)) return false;
        try {
            if (item.isSmb) {
                String folder = folderUri.endsWith("/") ? folderUri : folderUri + "/";
                return item.uri.startsWith(folder);
            }
            File folder = new File(folderUri);
            File file = new File(item.uri);
            String folderPath = folder.getCanonicalPath();
            String filePath = file.getCanonicalPath();
            return filePath.startsWith(folderPath + File.separator);
        } catch (Exception e) {
            return false;
        }
    }

    /** Real reasons for a local delete failure, in plain words. */
    protected static String classifyLocalError(Exception e) {
        String m = e == null ? "" : String.valueOf(e.getMessage());
        String low = m.toLowerCase(java.util.Locale.US);
        if (low.contains("permission") || low.contains("eacces") || low.contains("denied")) {
            return "Permission denied — NexPlayer cannot delete this file.";
        }
        if (low.contains("no such file") || low.contains("enoent")) {
            return "File not found — it may already be gone.";
        }
        if (low.contains("busy") || low.contains("in use") || low.contains("ebusy")) {
            return "File is in use — close it in any other app and try again.";
        }
        if (low.contains("read-only") || low.contains("erofs")) {
            return "This storage is read-only — files cannot be deleted from it.";
        }
        return m.isEmpty() ? "Could not delete this file."
                : "Could not delete this file — " + m;
    }

    /** Real reasons for an SMB delete failure, in plain words. JCIFS
     *  reports NT status codes (NT_STATUS_ACCESS_DENIED,
     *  NT_STATUS_OBJECT_NAME_NOT_FOUND, NT_STATUS_SHARING_VIOLATION,
     *  NT_STATUS_LOGON_FAILURE) — those are what the message is
     *  classified from, never a generic "could not delete". */
    protected static String classifySmbError(Exception e) {
        String m = e == null ? "" : String.valueOf(e.getMessage());
        String up = m.toUpperCase(java.util.Locale.US);
        if (e instanceof SmbException) {
            int status = ((SmbException) e).getNtStatus();
            if (status == 0xC0000022) return "Permission denied — this user cannot delete files on this server.";
            if (status == 0xC0000034) return "File not found — it may already be gone.";
            // v2.5.7: OBJECT_PATH_NOT_FOUND (0xC000003A) — a folder
            // in the path does not exist. Same honest wording.
            if (status == 0xC000003A) return "File not found — it may already be gone.";
            if (status == 0xC0000043) return "File is in use — close it in any other app and try again.";
            if (status == 0xC000006D) return "Sign-in rejected — the username or password was rejected by this server.";
        }
        // v2.5.7: the status is LOST when jcifs wraps the real
        // exception (SmbException.wrap(e) keeps only the message) —
        // match the message text too, so the raw NT text is never
        // shown to the user.
        if (up.contains("CANNOT FIND THE PATH") || up.contains("CANNOT FIND THE FILE")) {
            return "File not found — it may already be gone.";
        }
        if (up.contains("ACCESS_DENIED") || up.contains("ACCESS IS DENIED")) {
            return "Permission denied — this user cannot delete files on this server.";
        }
        if (up.contains("OBJECT_NAME_NOT_FOUND") || up.contains("NOT_FOUND")) {
            return "File not found — it may already be gone.";
        }
        if (up.contains("SHARING_VIOLATION") || up.contains("IN USE")) {
            return "File is in use — close it in any other app and try again.";
        }
        if (up.contains("LOGON_FAILURE") || up.contains("ACCESS DENIED")) {
            return "Sign-in rejected — the username or password was rejected by this server.";
        }
        if (up.contains("CONNECTION") || up.contains("TIMEOUT") || up.contains("UNREACHABLE")) {
            return "Could not reach the server — check the connection and try again.";
        }
        return m.isEmpty() ? "Could not delete this file."
                : "Could not delete this file — " + m;
    }

    protected static void runOnUi(Activity activity, Runnable r) {
        if (activity == null) return;
        try {
            activity.runOnUiThread(r);
        } catch (Exception ignored) {}
    }
}
