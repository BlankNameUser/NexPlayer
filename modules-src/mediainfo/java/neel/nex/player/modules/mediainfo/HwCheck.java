package neel.nex.player.modules.mediainfo;

import java.util.List;

/** Does this phone have a hardware decoder for the video? Pure rules
 *  over a decoder list ({@link PhoneDecoders} gives the real one). */
final class HwCheck {
    private HwCheck() {}

    interface Decoder {
        String mime();
        boolean hardware();
        boolean supportsSize(int w, int h);
        boolean hasProfile(int androidProfile);
    }

    enum Verdict { HARDWARE, HARDWARE_SIZE_ONLY, SOFTWARE, UNKNOWN }

    static final String HW_LINE = "\u2713 Hardware decoding on this phone";
    static final String SIZE_ONLY_LINE = "Hardware decoder for this codec and size";
    static final String SW_LINE = "Software decoding: high resolutions may stutter";

    /** UNKNOWN without a known video type or size, without a decoder
     *  list, or with a real profile the table doesn't know (never a
     *  guessed ✓). HARDWARE when a hardware decoder of that type takes
     *  the size and the profile; HARDWARE_SIZE_ONLY when the profile is
     *  not known; otherwise SOFTWARE (VLC still decodes it). */
    static Verdict verdict(List<Decoder> decoders, String code, int w, int h, int libvlcProfile) {
        String mime = MediaFacts.mime(code);
        if (mime == null || w <= 0 || h <= 0 || decoders == null || decoders.isEmpty()) {
            return Verdict.UNKNOWN;
        }
        boolean known = MediaFacts.profileKnown(code, libvlcProfile);
        int profile = MediaFacts.androidProfile(code, libvlcProfile);
        if (known && profile < 0) return Verdict.UNKNOWN;
        for (Decoder d : decoders) {
            try {
                if (!mime.equalsIgnoreCase(d.mime()) || !d.hardware()) continue;
                if (!d.supportsSize(w, h)) continue;
                if (known && !d.hasProfile(profile)) continue;
                return known ? Verdict.HARDWARE : Verdict.HARDWARE_SIZE_ONLY;
            } catch (RuntimeException ignored) {
                // a decoder that can't answer doesn't count
            }
        }
        return Verdict.SOFTWARE;
    }

    static String line(Verdict v) {
        switch (v) {
            case HARDWARE: return HW_LINE;
            case HARDWARE_SIZE_ONLY: return SIZE_ONLY_LINE;
            case SOFTWARE: return SW_LINE;
            default: return null;
        }
    }
}
