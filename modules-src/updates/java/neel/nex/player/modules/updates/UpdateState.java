package neel.nex.player.modules.updates;

import android.content.Context;
import android.content.SharedPreferences;

/** The module's own update state (prefs file "nexplayer_updates"):
 *  the last day a check succeeded and the waiting release. Not
 *  secret, so not sealed; excluded from backups. */
final class UpdateState {
    static final String PREFS = "nexplayer_updates";
    private static final String DAY = "check_day", TAG = "tag", URL = "release_url",
            LOG = "changelog", APK_NAME = "apk_name", APK_URL = "apk_url", APK_SIZE = "apk_size";

    interface Store {
        String get(String k);
        long getLong(String k);
        void put(String k, String v);
        void putLong(String k, long v);
        void remove(String... k);
    }

    static Store prefs(Context c) {
        final SharedPreferences sp = c.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return new Store() {
            @Override public String get(String k) {
                try { String v = sp.getString(k, ""); return v == null ? "" : v; }
                catch (ClassCastException e) { return ""; }
            }
            @Override public long getLong(String k) {
                try { return sp.getLong(k, 0L); } catch (ClassCastException e) { return 0L; }
            }
            @Override public void put(String k, String v) { sp.edit().putString(k, v == null ? "" : v).apply(); }
            @Override public void putLong(String k, long v) { sp.edit().putLong(k, v).apply(); }
            @Override public void remove(String... ks) {
                SharedPreferences.Editor e = sp.edit();
                for (String k : ks) e.remove(k);
                e.apply();
            }
        };
    }

    private final Store s;
    UpdateState(Store s) { this.s = s; }

    String checkDay() { return s.get(DAY); }
    String tag() { return s.get(TAG); }
    String releaseUrl() { return s.get(URL); }
    String changelog() { return s.get(LOG); }
    String apkName() { return s.get(APK_NAME); }
    String apkUrl() { return s.get(APK_URL); }
    long apkSize() { return s.getLong(APK_SIZE); }

    void setCheckDay(String day) { s.put(DAY, day); }

    void saveRelease(UpdateCheck.Result r) {
        s.put(TAG, r.tag);
        s.put(URL, r.releaseUrl);
        s.put(LOG, r.changelog);
        s.put(APK_NAME, r.apkName);
        s.put(APK_URL, r.apkUrl);
        s.putLong(APK_SIZE, r.apkSize);
    }

    void clearRelease() { s.remove(TAG, URL, LOG, APK_NAME, APK_URL, APK_SIZE); }

    /** A stored release newer than what is installed. */
    boolean waiting(String installed) {
        return !tag().isEmpty() && UpdateCheck.compareVersions(tag(), installed) > 0;
    }
}
