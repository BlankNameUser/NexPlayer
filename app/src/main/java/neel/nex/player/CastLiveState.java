package neel.nex.player;

/** Live Cast state renderer (6.0.2): the ONE place that
 *  turns an engine snapshot stage into what every surface
 *  shows — portrait controller icon/label and media
 *  notification icon/label/session state all derive from
 *  here, so they can never disagree about playing vs
 *  paused. The engine snapshot is the single source of
 *  truth; surfaces render it, they never keep their own
 *  optimistic truth that can swallow a later snapshot
 *  (6.0.1 bug: the controller's optimistic-confirm skip
 *  plus a lastPlaying==null first-render suppression left
 *  icons static when the change came from the
 *  notification, and skipped the first animation).
 *
 *  Renderer tracks the icon actually displayed. EVERY
 *  displayed->target change animates, including the very
 *  first render after the screen is built and changes
 *  that arrive from another surface (notification /
 *  media session / TV). A render whose target already
 *  matches the displayed icon is a true no-op: it must
 *  not cancel or restart an animation already running
 *  toward that icon (the 500 ms tick re-renders often). */
final class CastLiveState {
    private CastLiveState() {}

    /** Playing for icon purposes: buffering counts, so the
     *  pause button shows while sout rebuffers instead of
     *  a spinner/play icon (5.4.20 notification rule, now
     *  shared by the controller too). */
    static boolean playing(String stage) {
        return "playing".equals(stage)
                || "buffering".equals(stage);
    }

    /** Controller content description for the stage. */
    static String label(String stage) {
        if (playing(stage)) return "Pause";
        if ("ended".equals(stage)) return "Replay";
        if ("error".equals(stage)) return "Retry";
        return "Play";
    }

    /** Notification action label for the stage. */
    static String notificationLabel(String stage) {
        return playing(stage) ? "Pause" : "Play";
    }

    /** Controller state-line wording for a snapshot. */
    static String controllerLine(String stage, String device,
                                 String errorFirstLine) {
        switch (stage == null ? "" : stage) {
            case "loading":
                return "Connecting to " + device + "…";
            case "buffering":
                return "Buffering on " + device + "…";
            case "playing": return "Playing on " + device;
            case "paused": return "Paused on " + device;
            case "ended": return "Finished on " + device;
            case "error":
                return errorFirstLine == null
                        || errorFirstLine.isEmpty()
                        ? "Playback failed on " + device
                        : errorFirstLine;
            case "device-lost": return "TV disconnected";
            case "idle": case "discovering":
                return "Disconnected";
            default:
                return "Connected to renderer '"
                        + device + "'";
        }
    }

    /** Stages that wake the idle-black overlay. */
    static boolean wakes(String stage) {
        return "paused".equals(stage) || "ended".equals(stage)
                || "error".equals(stage)
                || "device-lost".equals(stage)
                || "idle".equals(stage)
                || "discovering".equals(stage);
    }

    /** One render decision: target playing state, whether
     *  the displayed icon changes, and whether that change
     *  animates (always, when it changes). */
    static final class Decision {
        final boolean playing;
        final boolean changed;
        final boolean animate;
        Decision(boolean playing, boolean changed) {
            this.playing = playing;
            this.changed = changed;
            this.animate = changed;
        }
    }

    /** Per-surface displayed-icon tracker. Seed it with
     *  the icon the surface is built with (controller is
     *  built showing the pause icon), then feed every
     *  engine snapshot stage — and, for instant touch
     *  feedback, the tap target, which the following
     *  engine snapshot then confirms as a no-op or
     *  corrects with its own animated change. */
    static final class Renderer {
        private boolean displayedPlaying;

        Renderer(boolean displayedPlaying) {
            this.displayedPlaying = displayedPlaying;
        }

        /** The surface was rebuilt showing this icon. */
        void reset(boolean displayedPlaying) {
            this.displayedPlaying = displayedPlaying;
        }

        boolean displayedPlaying() { return displayedPlaying; }

        /** Render an engine snapshot stage. */
        Decision render(String stage) {
            return renderTarget(playing(stage));
        }

        /** Render a target playing state (snapshot or the
         *  instant tap target the snapshot will confirm). */
        Decision renderTarget(boolean targetPlaying) {
            boolean changed =
                    targetPlaying != displayedPlaying;
            displayedPlaying = targetPlaying;
            return new Decision(targetPlaying, changed);
        }
    }
}
