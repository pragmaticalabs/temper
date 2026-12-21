package org.pragmatica.temper.v2.agent.adapter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;

import static org.pragmatica.lang.Unit.unit;


/// The per-ticket failures this process has met (C-POLL-ISOLATE-A), listed under `localAlarms` of every poll as their journal text, which names
/// the step, the ticket and the cause: the agent's failure text reaches the controller without a wire field of its own. BOUNDED at the source
/// (the #228 follow-up bounds `localAlarms` at poll intake, and the agent never sends more than that): at most `LIMIT` entries, the most recent
/// failure of a (step, ticket) replacing its earlier one and the oldest entry leaving first, each cut to `WIDTH` characters. MARKED GUESS: the two
/// numbers, and that an entry stays until it is evicted or the process restarts (nothing here knows a later success of the same step).
public final class Failures {
    /// The most entries sent in one poll.
    public static final int LIMIT = 16;
    /// The most characters of one entry.
    public static final int WIDTH = 200;

    private final Map<String, String> byStep = new LinkedHashMap<>();

    private Failures() {}

    public static Failures failures() {
        return new Failures();
    }

    public synchronized Unit record(TicketAlarm alarm) {
        var key = alarm.step() + " " + alarm.ticket().map(id -> id.value()).or("(sweep)");

        byStep.remove(key);
        byStep.put(key, cut(alarm.line()));
        byStep.keySet().stream().limit(Math.max(0, byStep.size() - LIMIT)).toList().forEach(byStep::remove);

        return unit();
    }

    /// The host-level entry of `step` (a failure with no ticket) leaves the list: its cause is gone (`ImagePuller`).
    public synchronized Unit clear(String step) {
        byStep.remove(step + " (sweep)");

        return unit();
    }

    public synchronized Unit retireAbsent(java.util.Set<String> present) {
        return unit();
    }

    public synchronized List<String> listed() {
        return new ArrayList<>(byStep.values());
    }

    private static String cut(String text) {
        return text.length() <= WIDTH
               ? text
               : String.valueOf(text.toCharArray(), 0, WIDTH);
    }
}
