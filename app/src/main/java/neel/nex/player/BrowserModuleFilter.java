package neel.nex.player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import neel.nex.player.modules.host.NexModuleBrowser;

/** 5.1: applies NexModuleBrowser modules to a folder listing. */
final class BrowserModuleFilter {
    static final class Entry {
        final String moduleId;
        final NexModuleBrowser browser;
        Entry(String moduleId, NexModuleBrowser browser) {
            this.moduleId = moduleId; this.browser = browser;
        }
    }

    private BrowserModuleFilter() {}

    static final int MAX_BADGE_CHARS = 12;

    /** Runs each switched-on module over the listing. Modules see
     *  sanitized URIs (no SMB login); they can only remove entries or
     *  label existing ones, never add any. A module that throws is
     *  skipped whole. Returns {@code items} itself when no module is
     *  active. */
    static List<MediaItem> apply(List<MediaItem> items, List<Entry> entries,
                                 PlayerModuleSlots.FeatureCheck check) {
        if (items == null || items.isEmpty() || entries == null || entries.isEmpty()) return items;
        List<String> clean = new ArrayList<>(items.size());
        for (MediaItem it : items) clean.add(PlayerEventHub.sanitize(it.uri));
        List<String> view = Collections.unmodifiableList(clean);
        Set<String> hidden = new HashSet<>();
        Map<String, String> badges = new HashMap<>();
        boolean any = false;
        for (Entry e : entries) {
            Set<String> hide;
            Map<String, String> labels;
            try {
                String feature = e.browser.browserFeature();
                if (feature == null || !check.enabled(e.moduleId, feature)) continue;
                hide = e.browser.hideFromListing(view);
                labels = e.browser.listingBadges(view);
            } catch (Throwable t) {
                warn(e, t);
                continue;
            }
            any = true;
            if (hide != null) hidden.addAll(hide);
            if (labels == null) continue;
            for (Map.Entry<String, String> l : labels.entrySet()) {
                String text = l.getValue() == null ? "" : l.getValue().trim();
                if (text.isEmpty() || badges.containsKey(l.getKey())) continue;
                badges.put(l.getKey(), text.length() > MAX_BADGE_CHARS
                        ? text.substring(0, MAX_BADGE_CHARS) : text);
            }
        }
        if (!any) return items;
        List<MediaItem> out = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            String key = clean.get(i);
            if (hidden.contains(key)) continue;
            MediaItem it = items.get(i);
            it.moduleBadge = badges.get(key);
            out.add(it);
        }
        return out;
    }

    private static void warn(Entry e, Throwable t) {
        try { android.util.Log.w("NexModules", "listing hook failed in " + e.moduleId, t); }
        catch (Throwable ignored) { /* JVM unit tests: android.util.Log is a stub */ }
    }
}
