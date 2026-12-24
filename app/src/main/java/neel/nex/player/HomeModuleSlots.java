package neel.nex.player;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.View;
import android.widget.ImageButton;

import java.util.ArrayList;
import java.util.List;

import neel.nex.player.modules.host.NexModuleHomeActions;

/** 5.4.9: the generic Home header module slot (one icon beside
 *  Refresh). Routes to modules implementing
 *  NexModuleHomeActions with the "home-actions" permission and
 *  the action's feature switched on. The host knows no module
 *  by name; at most one action shows, so Home stays uncluttered
 *  however many modules are installed. Pure routing is in
 *  pick(); the view wiring is refresh().
 *
 *  5.4.13 exception, by design: Cast is host code now and
 *  its .nx is a thin enabler, so an action from a module
 *  holding the "cast" permission is dispatched to the host
 *  Displays dialog (CastHostState.openDisplays, itself
 *  gated on installed+enabled) instead of into module code.
 *  Every other module's action still goes to the module. */
final class HomeModuleSlots {
    static final String PERMISSION = "home-actions";

    interface FeatureCheck {
        boolean enabled(String moduleId, String featureId);
    }

    static final class Entry {
        final String moduleId;
        final NexModuleHomeActions actions;
        final java.util.List<String> permissions;
        Entry(String moduleId, NexModuleHomeActions actions) {
            this(moduleId, actions,
                    java.util.Collections.emptyList());
        }
        Entry(String moduleId, NexModuleHomeActions actions,
              java.util.List<String> permissions) {
            this.moduleId = moduleId; this.actions = actions;
            this.permissions = permissions == null
                    ? java.util.Collections.emptyList()
                    : permissions;
        }
        /** The Cast enabler's action: host-dispatched. */
        boolean isCastEnabler(String actionId) {
            return CastHostState.ACTION_ID.equals(actionId)
                    && permissions.contains(
                            CastBridge.PERMISSION);
        }
    }

    static final class Pick {
        final Entry entry;
        final NexModuleHomeActions.HomeAction action;
        Pick(Entry entry, NexModuleHomeActions.HomeAction action) {
            this.entry = entry; this.action = action;
        }
    }

    private HomeModuleSlots() {}

    /** First valid, switched-on action across entries, or null.
     *  A module that throws is skipped, never crashes Home. */
    static Pick pick(List<Entry> entries, FeatureCheck check) {
        if (entries == null) return null;
        for (Entry e : entries) {
            List<NexModuleHomeActions.HomeAction> list;
            try { list = e.actions.homeActions(); }
            catch (Throwable t) { warn(e, t); continue; }
            if (list == null) continue;
            for (NexModuleHomeActions.HomeAction a : list) {
                if (a == null || a.id == null
                        || !a.id.matches("[a-z0-9][a-z0-9_-]{0,31}")
                        || a.iconAsset == null
                        || a.iconAsset.isEmpty()
                        || a.featureId == null
                        || !check.enabled(e.moduleId, a.featureId))
                    continue;
                return new Pick(e, a);
            }
        }
        return null;
    }

    static void dispatch(Pick pick, Activity activity) {
        if (pick == null) return;
        try {
            if (pick.entry.isCastEnabler(pick.action.id)) {
                CastHostState.openDisplays(activity);
                return;
            }
            pick.entry.actions.onHomeAction(activity, pick.action.id);
        } catch (Throwable t) { warn(pick.entry, t); }
    }

    /** Installed modules offering the slot (permission-gated). */
    static List<Entry> entries(Context c) {
        List<Entry> out = new ArrayList<>();
        for (ModuleLoader.Loaded l : ModuleLoader.installed(c)) {
            if (!l.manifest.permissions.contains(PERMISSION))
                continue;
            if (l.module instanceof NexModuleHomeActions)
                out.add(new Entry(l.manifest.id,
                        (NexModuleHomeActions) l.module,
                        l.manifest.permissions));
        }
        return out;
    }

    /** Show/hide the Home header slot icon for the current
     *  installed+enabled state. Call on create and resume so
     *  installing/removing/toggling a module applies at once.
     *  Icon bytes come from the module's signed assets; a
     *  missing/undecodable icon hides the slot (never a
     *  broken glyph). */
    static void refresh(Activity activity, ImageButton button) {
        if (button == null) return;
        Pick pick = pick(entries(activity),
                (moduleId, featureId) -> ModuleFeatureStore
                        .enabled(activity, moduleId, featureId));
        if (pick == null) {
            button.setVisibility(View.GONE);
            button.setOnClickListener(null);
            return;
        }
        // 5.4.17: the Cast enabler's slot is the header cast
        // icon — outline/filled by connection state, tap
        // opens Displays (CastHeader owns both).
        if (pick.entry.isCastEnabler(pick.action.id)) {
            CastHeader.attach(activity, button, false);
            return;
        }
        byte[] bytes = ModuleLoader.asset(pick.entry.moduleId,
                pick.action.iconAsset);
        Bitmap bmp = bytes == null ? null
                : BitmapFactory.decodeByteArray(bytes, 0,
                        bytes.length);
        if (bmp == null) {
            button.setVisibility(View.GONE);
            button.setOnClickListener(null);
            return;
        }
        button.setImageBitmap(bmp);
        button.setColorFilter(
                Themes.color(activity, R.attr.nexText2));
        button.setContentDescription(pick.action.label);
        button.setVisibility(View.VISIBLE);
        button.setOnClickListener(
                v -> dispatch(pick, activity));
    }

    private static void warn(Entry e, Throwable t) {
        try {
            android.util.Log.w("NexModules",
                    "home slot failed in " + e.moduleId, t);
        } catch (Throwable ignored) {
            // JVM unit tests: android.util.Log is a stub.
        }
    }
}
