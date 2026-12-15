package neel.nex.player.modules.host;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** .nx package format + verification (pure Java, unit-tested).
 *  A .nx is a zip with: manifest.json, classes.dex,
 *  publickey.der (author RSA key, X.509), signature.bin
 *  (SHA256withRSA over manifest+dex+icon+banner bytes), plus
 *  optional icon.png / banner.png module artwork. Packages
 *  without artwork keep the legacy manifest+dex signature so
 *  already-installed modules still verify; artwork present
 *  means the extended signature is required, so the header
 *  image a user sees is exactly what the author signed.
 *  Tampering with manifest or dex breaks the signature; the
 *  author fingerprint (SHA-256 of the public key) is pinned on
 *  first install so updates must come from the same author.
 *
 *  v1 signs the entries joined end to end, without names or
 *  lengths, so on its own it cannot stop bytes moving from one
 *  entry to the next. Every package is therefore also checked
 *  for shape (VAPT, Dec 2026): the manifest is one JSON object,
 *  the dex header's size and Adler-32 checksum match, and each
 *  PNG ends exactly at its IEND chunk (JPEG at EOI), which pins
 *  each entry's boundaries.
 *
 *  v2 (signature-v2.bin) signs a list of every entry's name,
 *  length and SHA-256, so names and boundaries are signed
 *  directly. A package carrying signature-v2.bin must verify
 *  under v2; a manifest declaring "signing": 2 refuses a
 *  package without it, so a v2 module cannot be downgraded by
 *  stripping that entry. */
public final class NxPackage {
    public static final int MAX_BYTES = 64 * 1024 * 1024;
    public static final int MAX_ICON_BYTES = 512 * 1024;
    public static final int MAX_BANNER_BYTES = 2 * 1024 * 1024;
    public static final int MAX_ASSET_BYTES = 4 * 1024 * 1024;
    public static final int MAX_ASSETS_TOTAL = 8 * 1024 * 1024;
    public static final String SIG_V1 = "signature.bin";
    public static final String SIG_V2 = "signature-v2.bin";
    /** First line of the v2 signed text. */
    static final String V2_HEADER = "NXSIG2\n";

    public static final class Manifest {
        public String id = "", name = "", version = "", author = "";
        public String entry = "", description = "";
        /** Optional "#RRGGBB" accent for card/avatar tint. */
        public String accent = "";
        public int versionCode = 0, contract = 0;
        /** Signature the author requires: 0 or 1 = v1 or v2, 2 = v2 only. */
        public int signing = 0;
        /** Oldest NexPlayer versionCode the module needs; 0 = any. */
        public int minHost = 0;
        public final List<String> permissions = new ArrayList<>();
        /** Switchable features, shown by the host as one switch each. */
        public final List<Feature> features = new ArrayList<>();
    }

    /** One entry of the manifest's "features" list. */
    public static final class Feature {
        public final String id, name;
        public final boolean enabledByDefault;
        public Feature(String id, String name, boolean enabledByDefault) {
            this.id = id; this.name = name; this.enabledByDefault = enabledByDefault;
        }
    }

    /** Refuses a module that declares a newer "minHost" than this app. */
    public static void checkHost(Manifest m, int hostVersionCode) throws IOException {
        if (m.minHost > hostVersionCode)
            throw new IOException("This module needs a newer NexPlayer (version code "
                    + m.minHost + " or later). Update NexPlayer, then install it again.");
    }

    static final int MAX_FEATURES = 16;

    public static final class Parsed {
        public Manifest manifest;
        public byte[] dex;
        public byte[] icon;   // optional PNG, validated
        public byte[] banner; // optional PNG, validated
        /** Optional signed assets/<name> entries (theme wallpaper
         *  etc.), keyed by bare name, sorted for verification. */
        public final Map<String, byte[]> assets = new TreeMap<>();
        public String fingerprint; // author key SHA-256 hex
    }

    private NxPackage() {}

    public static Parsed parseAndVerify(byte[] nxBytes) throws Exception {
        if (nxBytes == null || nxBytes.length == 0 || nxBytes.length > MAX_BYTES)
            throw new IOException("Module file is empty or too large");
        byte[] manifestBytes = null, dex = null, pub = null, sig = null, sig2 = null;
        Map<String, byte[]> signedEntries = new TreeMap<>();
        byte[] icon = null, banner = null;
        Map<String, byte[]> assets = new TreeMap<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        int assetsTotal = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(nxBytes))) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                String n = e.getName();
                if (!seen.add(n))
                    throw new IOException("Duplicate entry in module: " + n);
                byte[] data = readAll(zip);
                if (!n.equals(SIG_V1) && !n.equals(SIG_V2)) signedEntries.put(n, data);
                if (n.startsWith("assets/")) {
                    String bare = n.substring("assets/".length());
                    if (!bare.matches("[a-z0-9][a-z0-9._-]{0,63}"))
                        throw new IOException("Module asset name is invalid: " + n);
                    if (data.length == 0 || data.length > MAX_ASSET_BYTES)
                        throw new IOException("Module asset is too large: " + n);
                    assetsTotal += data.length;
                    if (assetsTotal > MAX_ASSETS_TOTAL)
                        throw new IOException("Module assets are too large in total");
                    assets.put(bare, data);
                    continue;
                }
                switch (n) {
                    case "manifest.json": manifestBytes = data; break;
                    case "classes.dex": dex = data; break;
                    case "publickey.der": pub = data; break;
                    case SIG_V1: sig = data; break;
                    case SIG_V2: sig2 = data; break;
                    case "icon.png": icon = data; break;
                    case "banner.png": banner = data; break;
                    default: throw new IOException("Unexpected entry in module: " + n);
                }
            }
        }
        if (manifestBytes == null) throw new IOException("Module has no manifest.json");
        if (dex == null || dex.length < 112) throw new IOException("Module has no classes.dex");
        if (pub == null) throw new IOException("Module has no author public key");
        if (sig == null && sig2 == null) throw new IOException("Module is not signed");

        checkManifestShape(manifestBytes);
        checkDexShape(dex);
        if (icon != null) validatePng(icon, MAX_ICON_BYTES, 1024, 1024, "icon.png");
        if (banner != null) validatePng(banner, MAX_BANNER_BYTES, 2048, 1024, "banner.png");
        for (Map.Entry<String, byte[]> a : assets.entrySet())
            checkAssetShape(a.getValue(), "assets/" + a.getKey());

        PublicKey key = KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(pub));
        boolean ok = sig2 != null
                ? verifyV2(key, sig2, signedEntries)
                : verify(key, sig, manifestBytes, dex, icon, banner, assets);
        if (!ok)
            throw new IOException("Module signature does not match — file was tampered with");

        Parsed p = new Parsed();
        p.manifest = parseManifest(new String(manifestBytes, StandardCharsets.UTF_8));
        validateManifest(p.manifest);
        if (p.manifest.signing >= 2 && sig2 == null)
            throw new IOException("Module requires signature v2 but has none — file was tampered with");
        p.dex = dex;
        p.icon = icon;
        p.banner = banner;
        p.assets.putAll(assets);
        p.fingerprint = hex(MessageDigest.getInstance("SHA-256").digest(pub));
        return p;
    }

    private static boolean verify(PublicKey key, byte[] sig, byte[] manifest,
            byte[] dex, byte[] icon, byte[] banner,
            Map<String, byte[]> assets) throws Exception {
        Signature v = Signature.getInstance("SHA256withRSA");
        v.initVerify(key);
        v.update(manifest);
        v.update(dex);
        if (icon != null) v.update(icon);
        if (banner != null) v.update(banner);
        // Assets sign in sorted bare-name order (TreeMap), so a
        // theme wallpaper a user sees is author-signed too.
        for (byte[] asset : assets.values()) v.update(asset);
        try { return v.verify(sig); }
        catch (java.security.SignatureException e) { return false; }
    }

    /** v2 signed text: "NXSIG2\n", then one line per entry
     *  (signature files excluded), sorted by full entry name:
     *  "name length sha256hex\n". Entry names are fixed or match
     *  [a-z0-9._-], so they hold no spaces or newlines. */
    public static byte[] v2SignedText(Map<String, byte[]> entries) throws Exception {
        StringBuilder sb = new StringBuilder(V2_HEADER);
        for (Map.Entry<String, byte[]> e : new TreeMap<>(entries).entrySet()) {
            sb.append(e.getKey()).append(' ').append(e.getValue().length).append(' ')
              .append(hex(MessageDigest.getInstance("SHA-256").digest(e.getValue())))
              .append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static boolean verifyV2(PublicKey key, byte[] sig,
            Map<String, byte[]> entries) throws Exception {
        Signature v = Signature.getInstance("SHA256withRSA");
        v.initVerify(key);
        v.update(v2SignedText(entries));
        try { return v.verify(sig); }
        catch (java.security.SignatureException e) { return false; }
    }

    /** One JSON object, nothing before or after it. */
    static void checkManifestShape(byte[] manifest) throws IOException {
        String t = new String(manifest, StandardCharsets.UTF_8).trim();
        if (!t.startsWith("{") || !t.endsWith("}"))
            throw new IOException("Module manifest.json is malformed");
    }

    /** Dex header: magic, file_size equal to the entry length, and
     *  the Adler-32 checksum of everything after the checksum. */
    static void checkDexShape(byte[] dex) throws IOException {
        if (dex[0] != 'd' || dex[1] != 'e' || dex[2] != 'x' || dex[3] != '\n' || dex[7] != 0)
            throw new IOException("Module classes.dex is not a dex file");
        if (le32(dex, 32) != dex.length)
            throw new IOException("Module classes.dex size does not match its header");
        java.util.zip.Adler32 a = new java.util.zip.Adler32();
        a.update(dex, 12, dex.length - 12);
        if ((int) a.getValue() != le32(dex, 8))
            throw new IOException("Module classes.dex checksum does not match");
    }

    /** Assets: a PNG must end at IEND, a JPEG at EOI. Other types
     *  have no reliable end marker and rely on the signature. */
    static void checkAssetShape(byte[] b, String name) throws IOException {
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            checkPngChunks(b, name);
        } else if (b.length >= 2 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8) {
            if (b.length < 4 || (b[2] & 0xFF) != 0xFF || (b[b.length - 2] & 0xFF) != 0xFF
                    || (b[b.length - 1] & 0xFF) != 0xD9)
                throw new IOException("Module " + name + " is not a complete JPEG");
        }
    }

    /** Walks the chunks after the PNG signature; IEND must end
     *  exactly at the last byte, so no data hides after the image
     *  and two images cannot share one entry. */
    static void checkPngChunks(byte[] png, String name) throws IOException {
        long p = 8;
        while (p + 12 <= png.length) {
            long len = be32(png, (int) p) & 0xFFFFFFFFL;
            boolean iend = png[(int) p + 4] == 'I' && png[(int) p + 5] == 'E'
                    && png[(int) p + 6] == 'N' && png[(int) p + 7] == 'D';
            p += 12 + len;
            if (iend) {
                if (p != png.length)
                    throw new IOException("Module " + name + " has data after the image end");
                return;
            }
        }
        throw new IOException("Module " + name + " is truncated (no IEND)");
    }

    private static int le32(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16) | ((b[off + 3] & 0xFF) << 24);
    }

    /** PNG artwork guard: magic, IHDR dimensions, byte cap.
     *  Fails closed — a module cannot smuggle a huge or non-PNG
     *  image into the Modules page. */
    static void validatePng(byte[] png, int maxBytes, int maxW, int maxH,
            String name) throws IOException {
        if (png.length > maxBytes)
            throw new IOException("Module " + name + " is too large");
        int[] magic = {0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        if (png.length < 24) throw new IOException("Module " + name + " is not a PNG");
        for (int i = 0; i < magic.length; i++)
            if ((png[i] & 0xFF) != magic[i])
                throw new IOException("Module " + name + " is not a PNG");
        if (png[12] != 'I' || png[13] != 'H' || png[14] != 'D' || png[15] != 'R')
            throw new IOException("Module " + name + " has no IHDR");
        int w = be32(png, 16), h = be32(png, 20);
        if (w <= 0 || h <= 0 || w > maxW || h > maxH)
            throw new IOException("Module " + name + " dimensions " + w + "x" + h
                    + " exceed " + maxW + "x" + maxH);
        checkPngChunks(png, name);
    }

    private static int be32(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24) | ((b[off + 1] & 0xFF) << 16)
                | ((b[off + 2] & 0xFF) << 8) | (b[off + 3] & 0xFF);
    }

    public static void checkContract(Manifest m) throws IOException {
        if (m.contract != ModuleHost.CONTRACT_VERSION)
            throw new IOException("Module needs contract v" + m.contract
                    + ", this NexPlayer speaks v" + ModuleHost.CONTRACT_VERSION);
    }

    static void validateManifest(Manifest m) throws IOException {
        if (!m.id.matches("[a-z0-9][a-z0-9._-]{1,63}"))
            throw new IOException("Module id is invalid: " + m.id);
        if (m.name.isEmpty() || m.version.isEmpty() || m.author.isEmpty())
            throw new IOException("Module manifest is incomplete");
        if (!m.entry.matches("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)+"))
            throw new IOException("Module entry class is invalid: " + m.entry);
        if (!m.accent.isEmpty() && !m.accent.matches("#[0-9A-Fa-f]{6}"))
            throw new IOException("Module accent colour is invalid: " + m.accent);
        if (m.features.size() > MAX_FEATURES)
            throw new IOException("Module declares more than " + MAX_FEATURES + " features");
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (Feature f : m.features) {
            if (!f.id.matches("[a-z0-9][a-z0-9_-]{0,31}"))
                throw new IOException("Module feature id is invalid: " + f.id);
            if (f.name.trim().isEmpty() || f.name.length() > 64)
                throw new IOException("Module feature needs a name: " + f.id);
            if (!ids.add(f.id))
                throw new IOException("Module feature id is repeated: " + f.id);
        }
    }

    /** Cuts the top-level "features" array out of the manifest so the
     *  flat field reader can't pick up a feature's "id" or "name", and
     *  parses its objects. Fails closed on an unterminated array. */
    private static String takeFeatures(String json, List<Feature> out) throws IOException {
        java.util.regex.Matcher k = java.util.regex.Pattern
                .compile("\"features\"\\s*:\\s*\\[").matcher(json);
        if (!k.find()) return json;
        int open = k.end() - 1;
        int close = matching(json, open, '[', ']');
        String body = json.substring(open + 1, close);
        int i = 0;
        while (true) {
            int start = body.indexOf('{', i);
            if (start < 0) break;
            int end = matching(body, start, '{', '}');
            String obj = body.substring(start, end + 1);
            out.add(new Feature(str(obj, "id"), str(obj, "name"), bool(obj, "default", true)));
            i = end + 1;
        }
        return json.substring(0, k.start()) + json.substring(close + 1);
    }

    /** Index of the bracket closing the one at {@code open}, skipping
     *  quoted strings. */
    private static int matching(String s, int open, char o, char c) throws IOException {
        int depth = 0;
        boolean inStr = false;
        for (int i = open; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (inStr) {
                if (ch == '\\') i++;
                else if (ch == '"') inStr = false;
            } else if (ch == '"') inStr = true;
            else if (ch == o) depth++;
            else if (ch == c && --depth == 0) return i;
        }
        throw new IOException("Module manifest.json is malformed");
    }

    private static boolean bool(String json, String key, boolean dflt) {
        java.util.regex.Matcher v = java.util.regex.Pattern
                .compile("\"" + key + "\"\\s*:\\s*(true|false)").matcher(json);
        return v.find() ? Boolean.parseBoolean(v.group(1)) : dflt;
    }

    // Minimal manifest reader: flat string/int fields + one string
    // array. Deliberately no org.json so this stays pure-Java and
    // unit-testable, and a malformed manifest fails closed.
    static Manifest parseManifest(String json) throws IOException {
        Manifest m = new Manifest();
        json = takeFeatures(json, m.features);
        m.minHost = num(json, "minHost");
        m.id = str(json, "id"); m.name = str(json, "name");
        m.version = str(json, "version"); m.author = str(json, "author");
        m.entry = str(json, "entry"); m.description = str(json, "description");
        m.accent = str(json, "accent");
        m.versionCode = num(json, "versionCode");
        m.contract = num(json, "contract");
        m.signing = num(json, "signing");
        int p = json.indexOf("\"permissions\"");
        if (p >= 0) {
            int open = json.indexOf('[', p), close = json.indexOf(']', open);
            if (open >= 0 && close > open) {
                String body = json.substring(open + 1, close);
                for (String part : body.split(",")) {
                    String v = unquote(part.trim());
                    if (!v.isEmpty()) m.permissions.add(v);
                }
            }
        }
        return m;
    }

    private static String str(String json, String key) {
        int p = json.indexOf("\"" + key + "\"");
        if (p < 0) return "";
        int colon = json.indexOf(':', p);
        if (colon < 0) return "";
        int i = colon + 1;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        if (i >= json.length() || json.charAt(i) != '"') return "";
        StringBuilder out = new StringBuilder();
        for (i++; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '\\' && i + 1 < json.length()) { out.append(json.charAt(++i)); continue; }
            if (c == '"') break;
            out.append(c);
        }
        return out.toString();
    }

    private static int num(String json, String key) {
        int p = json.indexOf("\"" + key + "\"");
        if (p < 0) return 0;
        int colon = json.indexOf(':', p);
        if (colon < 0) return 0;
        int i = colon + 1;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        int start = i;
        while (i < json.length() && Character.isDigit(json.charAt(i))) i++;
        if (start == i) return 0;
        try { return Integer.parseInt(json.substring(start, i)); }
        catch (NumberFormatException e) { return 0; }
    }

    private static String unquote(String s) {
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\""))
            return s.substring(1, s.length() - 1).replace("\\\"", "\"");
        return "";
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > MAX_BYTES) throw new IOException("Module entry too large");
        }
        return out.toByteArray();
    }

    static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
