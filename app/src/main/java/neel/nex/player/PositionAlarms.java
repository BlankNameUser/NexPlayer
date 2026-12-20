package neel.nex.player;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import neel.nex.player.modules.host.ModuleHost;

/** 5.2: module position alarms of one player. Pure rules, main thread
 *  only. An alarm fires (and is removed) when two ticks in a row step
 *  over its target going forward by at most MAX_NATURAL_STEP_MS — a
 *  bigger step is a seek and never fires it. Each alarm keeps its own
 *  last position, so arming one never delays another. */
final class PositionAlarms {
    static final long TICK_MS = 20;
    static final long MAX_NATURAL_STEP_MS = 1000;

    static final class Fired {
        final String moduleId;
        final ModuleHost.PositionAlarm cb;
        final long targetMs;
        Fired(String moduleId, ModuleHost.PositionAlarm cb, long targetMs) {
            this.moduleId = moduleId; this.cb = cb; this.targetMs = targetMs;
        }
    }

    private static final class Alarm {
        final long target;
        final ModuleHost.PositionAlarm cb;
        long last = -1;
        Alarm(long target, ModuleHost.PositionAlarm cb) { this.target = target; this.cb = cb; }
    }

    private final Map<String, Alarm> alarms = new LinkedHashMap<>();

    /** Sets (replaces) a module's alarm; a null cb clears it. */
    void arm(String moduleId, long targetMs, ModuleHost.PositionAlarm cb) {
        alarms.remove(moduleId);
        if (cb != null) alarms.put(moduleId, new Alarm(targetMs, cb));
    }

    void clearAll() { alarms.clear(); }

    boolean armed() { return !alarms.isEmpty(); }

    List<Fired> tick(long posMs) {
        List<Fired> out = new ArrayList<>();
        for (Iterator<Map.Entry<String, Alarm>> it = alarms.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Alarm> e = it.next();
            Alarm a = e.getValue();
            if (a.last >= 0 && a.last < a.target && a.target <= posMs
                    && posMs - a.last <= MAX_NATURAL_STEP_MS) {
                out.add(new Fired(e.getKey(), a.cb, a.target));
                it.remove();
            } else {
                a.last = posMs;
            }
        }
        return out;
    }
}
