package neel.nex.player;

import android.app.Activity;

import java.io.File;

import jcifs.smb.SmbFile;

/**
 * 4.1: Rename (⋮ menu, design §4.11) for local and SMB files/folders,
 * plus the small URI helpers Rename and Move share.
 *
 * Rename runs on a background thread; the result comes back on the UI
 * thread. On success the caller moves everything remembered about the
 * item (KeyMigrator) from the old URI to the new one. Nothing is ever
 * overwritten: an existing name is refused before the rename.
 */
final class FileOps {
    private FileOps() {}

    interface RenameListener {
        void onRenamed(String newUri);
        void onFailed(String reason);
        void onNeedsSignIn();
    }

    /** Characters no file name may contain on Android or an SMB share. */
    private static final String FORBIDDEN = "/\\:*?\"<>|";

    /** Null when the name is fine, else the reason it is not. */
    static String validateName(String name) {
        if (name == null || name.trim().isEmpty()) return "Type a name.";
        if (name.equals(".") || name.equals("..")) return "That name isn’t allowed.";
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 32 || FORBIDDEN.indexOf(c) >= 0) {
                return "A name can’t contain " + (c < 32 ? "control characters" : "“" + c + "”") + ".";
            }
        }
        if (name.endsWith(".") || name.endsWith(" ")) return "A name can’t end with a dot or a space.";
        if (name.length() > 200) return "That name is too long.";
        return null;
    }

    /** The item's own name split into the editable part and the fixed
     *  extension (".mkv"). Folders and names without a dot have no
     *  extension; a leading dot (".hidden") is part of the name. */
    static String[] splitExtension(MediaItem item) {
        String n = item.name;
        int dot = n.lastIndexOf('.');
        if (item.isDirectory || dot <= 0 || n.length() - dot > 6) return new String[]{n, ""};
        return new String[]{n.substring(0, dot), n.substring(dot)};
    }

    /** Parent folder URI of an item (trailing slash for SMB). */
    static String parentOf(MediaItem item) {
        if (item.isSmb) {
            String u = KeyMigrator.norm(item.uri);
            int i = u.lastIndexOf('/');
            return i > 0 ? u.substring(0, i + 1) : u + "/";
        }
        File p = new File(item.uri).getParentFile();
        return p == null ? "/" : p.getAbsolutePath();
    }

    /** URI of a child named `name` inside folder `parent`, in the same
     *  form the listings use: a plain path locally; for SMB the
     *  libVLC-browse form — every byte outside RFC 3986's unreserved
     *  set percent-encoded (uppercase hex), folders ending in '/' —
     *  so history keys line up with the next listing exactly. */
    static String childUri(String parent, String name, boolean isSmb, boolean isDir) {
        if (!isSmb) return new File(parent, name).getAbsolutePath();
        String base = parent.endsWith("/") ? parent : parent + "/";
        return base + encodeSegment(name) + (isDir ? "/" : "");
    }

    static String encodeSegment(String s) {
        StringBuilder b = new StringBuilder();
        for (byte by : s.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            int c = by & 0xFF;
            boolean safe = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '.' || c == '_' || c == '~';
            if (safe) b.append((char) c);
            else b.append('%').append(String.format(java.util.Locale.US, "%02X", c));
        }
        return b.toString();
    }

    /** SMB login for a URI: the one this screen is using, else the one
     *  saved for the host. Null when there is none (ask to sign in). */
    static String[] credsFor(Activity a, String uri, String user, String pass) {
        if (user != null && !user.isEmpty()) return new String[]{user, pass == null ? "" : pass};
        try {
            String[] saved = new Prefs(a).credsFor(SmbClient.hostOf(uri));
            if (saved != null) return saved;
        } catch (Exception ignored) {}
        return null;
    }

    static void rename(final Activity a, final MediaItem item, final String newName,
                       final SmbClient smb, final String user, final String pass,
                       final RenameListener l) {
        final String newUri = childUri(parentOf(item), newName, item.isSmb, item.isDirectory);
        final String[] creds = item.isSmb ? credsFor(a, item.uri, user, pass) : null;
        if (item.isSmb && creds == null) { l.onNeedsSignIn(); return; }
        if (!item.isSmb && FileDeleter.storagePermissionMissing(a)) {
            FileDeleter.askStoragePermission(a);
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                String fail = null;
                try {
                    if (item.isSmb) {
                        SmbFile src = smb.openFile(item.uri, creds[0], creds[1]);
                        SmbFile dst = smb.openFile(newUri, creds[0], creds[1]);
                        if (!src.exists()) fail = "It isn’t there any more — it may have been moved or deleted.";
                        else if (dst.exists()) fail = "Something named “" + newName + "” is already in this folder.";
                        else src.renameTo(dst);
                    } else {
                        File src = new File(item.uri), dst = new File(newUri);
                        if (!src.exists()) fail = "It isn’t there any more — it may have been moved or deleted.";
                        else if (dst.exists()) fail = "Something named “" + newName + "” is already in this folder.";
                        else if (!src.renameTo(dst)) fail = "Android didn’t allow the rename. The storage may be read-only.";
                    }
                } catch (Exception e) {
                    String m = e.getMessage() == null ? "" : e.getMessage();
                    if (m.contains("ACCESS_DENIED") || m.contains("Access is denied")) {
                        fail = "The server didn’t allow the rename (no permission to change this folder).";
                    } else if (m.contains("SHARING_VIOLATION")) {
                        fail = "The file is in use on the server. Close it there and try again.";
                    } else if (m.contains("LOGON_FAILURE")) {
                        fail = "Sign-in rejected — NexPlayer could not rename this.";
                    } else {
                        fail = "The rename didn’t work: " + (m.isEmpty() ? e.getClass().getSimpleName() : m);
                    }
                    NexLog.survived("rename", e);
                }
                final String fFail = fail;
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (a.isFinishing() || a.isDestroyed()) return;
                        if (fFail != null) { l.onFailed(fFail); return; }
                        KeyMigrator.move(a, item.uri, newUri, item.isDirectory);
                        l.onRenamed(newUri);
                    }
                });
            }
        }, "nex-rename").start();
    }
}
