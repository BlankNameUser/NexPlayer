package neel.nex.player.modules.smbserver;

import java.io.File;
import java.io.IOException;
import java.text.Normalizer;
import java.util.Locale;

/** Share path safety: traversal, alternate data streams, reserved
 *  names, case-insensitive + NFC-insensitive lookup, and the
 *  canonical containment check that also defeats symlink escape.
 *  Every client-supplied name goes through here before it ever
 *  touches the filesystem. Pure Java (unit-tested). */
final class SmbPaths {
    private SmbPaths() {}

    static String nfc(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFC);
    }
    static String fold(String s) {
        return nfc(s).toLowerCase(Locale.US);
    }

    /** Validate + normalize a client path (backslash separated,
     *  relative to share root). Returns the normalized relative
     *  path with '/' separators ("" = share root) or null when
     *  the name is invalid/unsafe. "." components are dropped;
     *  "..", ADS (colon), drive/absolute forms, NUL/control
     *  characters and trailing dot/space components are refused. */
    static String normalizeRel(String clientPath) {
        if (clientPath == null) return null;
        String p = clientPath.replace('/', '\\');
        while (p.startsWith("\\")) p = p.substring(1);
        while (p.endsWith("\\") && p.length() > 0) p = p.substring(0, p.length() - 1);
        if (p.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for (String part : p.split("\\\\", -1)) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) return null;
            if (!validComponent(part)) return null;
            if (out.length() > 0) out.append('/');
            out.append(nfc(part));
        }
        return out.toString();
    }

    static boolean validComponent(String part) {
        if (part == null || part.isEmpty() || part.length() > 255) return false;
        // ADS ("file.txt:hidden") and Windows-illegal characters.
        for (int i = 0; i < part.length(); i++) {
            char c = part.charAt(i);
            if (c < 0x20 || c == ':' || c == '*' || c == '?' || c == '"'
                    || c == '<' || c == '>' || c == '|' || c == '/'
                    || c == '\\') return false;
        }
        char last = part.charAt(part.length() - 1);
        if (last == '.' || last == ' ') return false;
        return !isReserved(part);
    }

    static boolean isReserved(String part) {
        String base = part;
        int dot = base.indexOf('.');
        if (dot >= 0) base = base.substring(0, dot);
        String u = base.toUpperCase(Locale.US);
        if (u.equals("CON") || u.equals("PRN") || u.equals("AUX")
                || u.equals("NUL") || u.equals("CONIN$")
                || u.equals("CONOUT$")) return true;
        if (u.length() == 4 && (u.startsWith("COM") || u.startsWith("LPT"))) {
            char d = u.charAt(3);
            return d >= '1' && d <= '9';
        }
        return false;
    }

    /** Resolve a normalized relative path under root with
     *  case-insensitive/NFC-insensitive component matching.
     *  Existing components resolve to their real on-disk names;
     *  a non-existing final component keeps the requested name
     *  (for create). Returns null when an intermediate component
     *  is missing/not a directory (exists=false via holder) or
     *  when the canonical result escapes the root (symlink). */
    static final class Resolved {
        File file;
        boolean exists;
        boolean parentExists;
    }

    static Resolved resolve(File root, String rel) {
        Resolved r = new Resolved();
        try {
            File canonRoot = root.getCanonicalFile();
            if (rel == null || rel.isEmpty()) {
                r.file = canonRoot;
                r.exists = canonRoot.isDirectory();
                r.parentExists = true;
                return r;
            }
            String[] parts = rel.split("/");
            File cur = canonRoot;
            r.parentExists = true;
            for (int i = 0; i < parts.length; i++) {
                boolean last = i == parts.length - 1;
                File exact = new File(cur, parts[i]);
                File found = null;
                if (exact.exists()) {
                    found = exact;
                } else if (cur.isDirectory()) {
                    String want = fold(parts[i]);
                    File[] kids = cur.listFiles();
                    if (kids != null) {
                        for (File k : kids) {
                            if (fold(k.getName()).equals(want)) { found = k; break; }
                        }
                    }
                }
                if (found == null) {
                    if (!last) { r.parentExists = false; r.file = exact; return r; }
                    r.file = exact;
                    r.exists = false;
                    return contained(canonRoot, r);
                }
                if (!last && !found.isDirectory()) {
                    r.parentExists = false;
                    r.file = found;
                    r.exists = true;
                    return r;
                }
                cur = found;
                if (last) {
                    r.file = found;
                    r.exists = true;
                    return contained(canonRoot, r);
                }
            }
            r.file = cur;
            r.exists = cur.exists();
            return contained(canonRoot, r);
        } catch (IOException e) {
            return null;
        }
    }

    /** Symlink-escape guard: the canonical target (or its nearest
     *  existing ancestor for a not-yet-created file) must stay
     *  inside the canonical share root. */
    private static Resolved contained(File canonRoot, Resolved r)
            throws IOException {
        File probe = r.file;
        while (probe != null && !probe.exists()) probe = probe.getParentFile();
        if (probe == null) return null;
        String rootPath = canonRoot.getCanonicalPath();
        String probePath = probe.getCanonicalPath();
        if (!probePath.equals(rootPath)
                && !probePath.startsWith(rootPath + File.separator)) {
            return null; // escapes the share — refuse entirely
        }
        return r;
    }

    /** Wildcard match for QUERY_DIRECTORY patterns (* and ?,
     *  case/NFC-insensitive). "*.*" also matches extensionless
     *  names, per Windows convention. */
    static boolean wildcardMatch(String pattern, String name) {
        String p = fold(pattern), n = fold(name);
        if (p.equals("*") || p.equals("*.*")) return true;
        int pi = 0, ni = 0, star = -1, mark = 0;
        while (ni < n.length()) {
            if (pi < p.length() && (p.charAt(pi) == '?' || p.charAt(pi) == n.charAt(ni))) {
                pi++; ni++;
            } else if (pi < p.length() && p.charAt(pi) == '*') {
                star = pi++; mark = ni;
            } else if (star >= 0) {
                pi = star + 1; ni = ++mark;
            } else {
                return false;
            }
        }
        while (pi < p.length() && p.charAt(pi) == '*') pi++;
        return pi == p.length();
    }

    static boolean hasWildcard(String pattern) {
        return pattern.indexOf('*') >= 0 || pattern.indexOf('?') >= 0;
    }
}
