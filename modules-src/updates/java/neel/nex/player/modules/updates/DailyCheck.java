package neel.nex.player.modules.updates;

/** First-launch-of-the-day logic, pure. Returns the attention value
 *  to set (TRUE/FALSE) or null to leave it as it is. */
final class DailyCheck {
    private DailyCheck() {}

    interface Fetcher { UpdateCheck.Result fetch(String installed); }

    static Boolean run(UpdateState s, String today, String installed, Fetcher f) {
        return run(s, today, installed, f, null);
    }

    /** onCaughtUp runs when the installed app caught up with the stored
     *  release, so the module can delete the downloaded APK. */
    static Boolean run(UpdateState s, String today, String installed, Fetcher f,
                       Runnable onCaughtUp) {
        // The installed app caught up (user updated): the stored release,
        // the dot and the downloaded file go, even on a day already checked.
        boolean caughtUp = !s.tag().isEmpty() && !s.waiting(installed);
        if (caughtUp) {
            s.clearRelease();
            if (onCaughtUp != null) onCaughtUp.run();
        }
        if (today.equals(s.checkDay())) return caughtUp ? Boolean.FALSE : null;
        UpdateCheck.Result r;
        try { r = f.fetch(installed); } catch (RuntimeException e) { r = null; }
        if (r == null || !r.ok) return caughtUp ? Boolean.FALSE : null; // retry later
        s.setCheckDay(today);
        if (UpdateCheck.compareVersions(r.tag, installed) > 0) {
            s.saveRelease(r);
            return Boolean.TRUE;
        }
        s.clearRelease();
        return Boolean.FALSE;
    }
}
