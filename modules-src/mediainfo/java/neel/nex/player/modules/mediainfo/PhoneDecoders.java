package neel.nex.player.modules.mediainfo;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Build;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** This phone's video decoders, from MediaCodecList, as HwCheck sees
 *  them. Any failure gives an empty list (the verdict is then
 *  SOFTWARE, never a crash). */
final class PhoneDecoders {
    private PhoneDecoders() {}

    static List<HwCheck.Decoder> list() {
        List<HwCheck.Decoder> out = new ArrayList<>();
        try {
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS)
                    .getCodecInfos()) {
                if (info.isEncoder()) continue;
                for (String type : info.getSupportedTypes()) {
                    if (type.toLowerCase(Locale.ROOT).startsWith("video/")) {
                        out.add(wrap(info, type));
                    }
                }
            }
        } catch (Throwable t) {
            return Collections.emptyList();
        }
        return out;
    }

    static boolean isHardware(MediaCodecInfo info) {
        if (Build.VERSION.SDK_INT >= 29) return info.isHardwareAccelerated();
        String n = info.getName().toLowerCase(Locale.ROOT);
        return !n.startsWith("omx.google.") && !n.startsWith("c2.android.");
    }

    private static HwCheck.Decoder wrap(final MediaCodecInfo info, final String type) {
        final boolean hw = isHardware(info);
        return new HwCheck.Decoder() {
            @Override public String mime() { return type; }
            @Override public boolean hardware() { return hw; }

            @Override public boolean supportsSize(int w, int h) {
                MediaCodecInfo.VideoCapabilities v =
                        info.getCapabilitiesForType(type).getVideoCapabilities();
                return v != null && (v.isSizeSupported(w, h) || v.isSizeSupported(h, w));
            }

            @Override public boolean hasProfile(int androidProfile) {
                for (MediaCodecInfo.CodecProfileLevel pl
                        : info.getCapabilitiesForType(type).profileLevels) {
                    if (pl.profile == androidProfile) return true;
                }
                return false;
            }
        };
    }
}
