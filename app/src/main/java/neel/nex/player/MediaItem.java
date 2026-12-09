package neel.nex.player;

import java.util.Locale;

/** One file or folder shown in the browser (local or SMB). */
public class MediaItem {
    public final String name;        // file/folder name
    public final String uri;         // file:// path or smb:// URI (playable)
    public final boolean isDirectory;
    public final boolean isSmb;
    public final long size;

    public MediaItem(String name, String uri, boolean isDirectory, boolean isSmb, long size) {
        this.name = name;
        this.uri = uri;
        this.isDirectory = isDirectory;
        this.isSmb = isSmb;
        this.size = size;
    }

    private static final String[] VIDEO_EXT = {
            "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "m4v", "3gp", "ts", "m2ts", "vob"
    };
    private static final String[] AUDIO_EXT = {
            "mp3", "flac", "wav", "ogg", "m4a", "aac", "opus", "wma"
    };

    public boolean isVideo() {
        if (isDirectory) return false;
        String n = name.toLowerCase(Locale.US);
        for (String e : VIDEO_EXT) if (n.endsWith("." + e)) return true;
        return false;
    }

    public boolean isAudio() {
        if (isDirectory) return false;
        String n = name.toLowerCase(Locale.US);
        for (String e : AUDIO_EXT) if (n.endsWith("." + e)) return true;
        return false;
    }

    public boolean isMedia() { return isVideo() || isAudio(); }

    /** v1.2: an Android package file. Shown in SMB folders as an
     *  installable file — never a video, never parsed for a
     *  resolution, never played. */
    public boolean isApk() {
        if (isDirectory) return false;
        return name.toLowerCase(Locale.US).endsWith(".apk");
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

    /** Short, human-friendly name for the LIST only: replace '.' and
     *  '_' in the base name with spaces, collapse multiple spaces and
     *  trim — keeping the extension. With spaces instead of dots the
     *  TextView wraps at word boundaries and ellipsizes cleanly, instead
     *  of splitting mid-word ("Monster.2004.S01E48.The.Scariest.T /
     *  hing.1080p…"). The player title keeps the raw filename. */
    public String displayName() {
        String base = name;
        String ext = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0 && !isDirectory) {
            base = name.substring(0, dot);
            ext = name.substring(dot); // includes the dot
        }
        String human = base.replace('.', ' ').replace('_', ' ');
        human = human.replaceAll("\\s+", " ").trim();
        if (human.isEmpty()) human = base;
        return human + ext;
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
        String human = new MediaItem(rawName, "", true, false, 0).displayName();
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
