package neel.nex.player;

import java.util.Locale;

/** One file or folder shown in the browser (local or SMB). */
public class MediaItem {
    public final String name;        // file/folder name
    public final String uri;         // file:// path or smb:// URI (playable)
    public final boolean isDirectory;
    public final boolean isSmb;
    public final long size;
    /** 5.1: short badge from a NexModuleBrowser module, or null. */
    public String moduleBadge;
    /** 5.3: from a NexModuleNetworkSource: "folder", "video", "audio" or
     *  "other". When set it decides isVideo / isAudio (DLNA titles often
     *  have no extension); null for local and SMB items. */
    public String kind;
    /** 5.3: the network-source module this item came from, else null. */
    public String sourceModuleId;
    /** 5.3: the Network row id, for a module's Network row. */
    public String sourceRowId;
    /** 5.3: small line under a module's Network row, e.g. "DLNA". */
    public String subLine;

    public MediaItem(String name, String uri, boolean isDirectory, boolean isSmb, long size) {
        this.name = name;
        this.uri = uri;
        this.isDirectory = isDirectory;
        this.isSmb = isSmb;
        this.size = size;
    }

    static final String[] VIDEO_EXT = {
            "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "m4v", "3gp", "ts", "m2ts", "vob"
    };
    static final String[] AUDIO_EXT = {
            "mp3", "flac", "wav", "ogg", "m4a", "aac", "opus", "wma"
    };

    private String nameLowerCache;
    private String humanizedLowerCache;

    /** Lowercase name, computed once (search + type checks run
     *  this per item per keystroke/bind). "" for a null name. */
    public String nameLower() {
        if (nameLowerCache == null) {
            nameLowerCache = name == null ? "" : name.toLowerCase(Locale.US);
        }
        return nameLowerCache;
    }

    /** Lowercase humanizedName(), computed once for search. */
    public String humanizedLower() {
        if (humanizedLowerCache == null) {
            humanizedLowerCache = humanizedName().toLowerCase(Locale.US);
        }
        return humanizedLowerCache;
    }

    public boolean isVideo() {
        if (isDirectory) return false;
        if (kind != null) return "video".equals(kind);
        String n = nameLower();
        for (String e : VIDEO_EXT) if (n.endsWith("." + e)) return true;
        return false;
    }

    public boolean isAudio() {
        if (isDirectory) return false;
        if (kind != null) return "audio".equals(kind);
        String n = nameLower();
        for (String e : AUDIO_EXT) if (n.endsWith("." + e)) return true;
        return false;
    }

    public boolean isMedia() { return isVideo() || isAudio(); }

    /** v1.2: an Android package file. Shown in SMB folders as an
     *  installable file — never a video, never parsed for a
     *  resolution, never played. */
    public boolean isApk() {
        if (isDirectory) return false;
        return nameLower().endsWith(".apk");
    }

    /** v1.2: human file size for APK rows ("48.2 MB", "312 KB"). */
    public static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
        }
        return String.format(Locale.US, "%.2f GB", bytes / 1073741824.0);
    }

    /** The name as it really is — dots, dashes and underscores intact
     *  (4.1 bug 9). The old displayName() humanized every name, so a
     *  server "TR3000 (192.168.10.1)" read "192 168 10 1" and folder
     *  names lost their dots. Every list/header now shows the true
     *  name; the humanized form survives only for search matching
     *  (humanizedName) and inside shortName(). */
    public String displayName() {
        return name == null ? "" : SecUtil.sanitizeDisplay(name);
    }

    private String humanizedCache;

    /** Search-only form: '.' and '_' in the base name become spaces,
     *  so "bleach s04" matches "Bleach.S04E10.mkv". Cached — search
     *  re-runs this per item per keystroke, and the old code ran a
     *  regex replaceAll every time. Never shown as a name. */
    public String humanizedName() {
        if (humanizedCache != null) return humanizedCache;
        String base = name == null ? "" : name;
        String ext = "";
        int dot = base.lastIndexOf('.');
        if (dot > 0 && !isDirectory) {
            ext = base.substring(dot); // includes the dot
            base = base.substring(0, dot);
        }
        StringBuilder sb = new StringBuilder(base.length());
        boolean lastSpace = true; // also trims the front
        for (int i = 0; i < base.length(); i++) {
            char c = base.charAt(i);
            if (c == '.' || c == '_' || Character.isWhitespace(c)) {
                if (!lastSpace) { sb.append(' '); lastSpace = true; }
            } else {
                sb.append(c);
                lastSpace = false;
            }
        }
        String human = sb.toString().trim();
        if (human.isEmpty()) human = base;
        humanizedCache = human + ext;
        return humanizedCache;
    }

    /** v16: SHORT name for tight places (the Home Favorite card
     *  subtitle): the humanized name with release tags stripped —
     *  "Fool.Night.S01.1080p.NF.WEB-DL.Multi.DDP5.1.HDR-D..." becomes
     *  "Example Show S01". Words are kept until the first release-tag
     *  token (resolution, source, codec, audio, group tags) or an
     *  SxxExx / Exx episode token; a bare Sxx season token is kept,
     *  and years are kept ("Monster 2004"). The stored favourite
     *  label is never changed — this only shortens it for display. */
    public static String shortName(String rawName) {
        if (rawName == null) return "";
        String human = new MediaItem(SecUtil.sanitizeDisplay(rawName), "", true, false, 0).humanizedName();
        String[] words = human.split(" ");
        StringBuilder sb = new StringBuilder();
        for (String w : words) {
            String u = w.toUpperCase(Locale.US);
            if (u.matches("S\\d+E\\d+") || u.matches("E\\d+")) break;
            if (u.matches("\\d{3,4}P") || u.equals("WEB-DL") || u.equals("WEBDL")
                    || u.equals("WEB") || u.equals("BLURAY") || u.equals("BRRIP")
                    || u.equals("HDR") || u.equals("HDR10") || u.equals("DV")
                    || u.equals("DOLBY") || u.equals("DDP") || u.equals("DTS")
                    || u.equals("AC3") || u.equals("AAC") || u.equals("X264")
                    || u.equals("X265") || u.equals("HEVC") || u.equals("H264")
                    || u.equals("H265") || u.equals("MULTI") || u.equals("NF")
                    || u.equals("AMZN") || u.equals("PROPER") || u.equals("REPACK")
                    || u.equals("REMUX") || u.equals("UHD") || u.equals("10BIT")
                    || u.equals("8BIT") || u.equals("EXTENDED") || u.equals("COMPLETE")
                    || u.equals("DL") || u.equals("DD") || u.equals("TRUEHD")
                    || u.equals("ATMOS") || u.equals("HDTV") || u.equals("SDTV")
                    || u.startsWith("DDP") || u.startsWith("DTS")
                    || u.startsWith("X264") || u.startsWith("X265")
                    || u.startsWith("HEVC")) {
                break;
            }
            if (sb.length() > 0) sb.append(' ');
            sb.append(w);
        }
        String out = sb.toString().trim();
        return out.isEmpty() ? human : out;
    }
}
