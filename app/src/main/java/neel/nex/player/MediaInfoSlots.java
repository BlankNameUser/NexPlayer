package neel.nex.player;

import android.app.Activity;
import android.content.Context;
import android.util.Log;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

import neel.nex.player.modules.host.NexModule;
import neel.nex.player.modules.host.NexModuleMediaInfo;

/** 5.2 slot for NexModuleMediaInfo: the module part in Details and the
 *  player's Video information takeover. The first installed module that
 *  implements it, holds "media-info" and has that place's feature on
 *  serves it; any failure falls back to the host's own screen. */
final class MediaInfoSlots {
    static final String PERMISSION = "media-info";
    private static final String TAG = "NexModules";

    enum Kind { DETAILS, VIDEO_INFO }

    static final class Entry {
        final String moduleId;
        final List<String> permissions;
        final NexModule module;
        Entry(String moduleId, List<String> permissions, NexModule module) {
            this.moduleId = moduleId;
            this.permissions = permissions == null ? new ArrayList<>() : permissions;
            this.module = module;
        }
    }

    private MediaInfoSlots() {}

    static NexModuleMediaInfo pick(List<Entry> entries, PlayerModuleSlots.FeatureCheck check,
                                   Kind kind) {
        for (Entry e : entries) {
            if (!(e.module instanceof NexModuleMediaInfo)) continue;
            if (!e.permissions.contains(PERMISSION)) continue;
            NexModuleMediaInfo m = (NexModuleMediaInfo) e.module;
            String feature;
            try {
                feature = kind == Kind.DETAILS ? m.detailsFeature() : m.videoInfoFeature();
            } catch (Throwable t) {
                Log.w(TAG, e.moduleId + ": media info feature failed", t);
                continue;
            }
            if (feature == null || !check.enabled(e.moduleId, feature)) continue;
            return m;
        }
        return null;
    }

    private static NexModuleMediaInfo pick(Context c, Kind kind) {
        List<Entry> entries = new ArrayList<>();
        for (ModuleLoader.Loaded l : ModuleLoader.installed(c)) {
            entries.add(new Entry(l.manifest.id, l.manifest.permissions, l.module));
        }
        if (entries.isEmpty()) return null;
        return pick(entries, (id, f) -> ModuleFeatureStore.enabled(c, id, f), kind);
    }

    /** The module's part for Details, or null for none. */
    static View detailsView(Activity a, String uri, boolean isSmb, String name) {
        try {
            NexModuleMediaInfo m = pick(a, Kind.DETAILS);
            if (m == null) return null;
            return m.createDetailsView(a, ItemActionSlots.moduleUri(uri, isSmb), name);
        } catch (Throwable t) {
            Log.w(TAG, "media info details part failed", t);
            return null;
        }
    }

    /** True when a module handled the player's Video information. */
    static boolean videoInfo(Activity player) {
        try {
            NexModuleMediaInfo m = pick(player, Kind.VIDEO_INFO);
            return m != null && m.onVideoInfo(player);
        } catch (Throwable t) {
            Log.w(TAG, "media info video information failed", t);
            return false;
        }
    }
}
