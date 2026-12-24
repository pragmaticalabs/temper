package org.pragmatica.temper.v2.agent.adapter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;

import static org.pragmatica.lang.Unit.unit;


/// The per-ticket failures this process has met (C-POLL-ISOLATE-A), listed under `localAlarms` of every poll as their journal text, which names
/// the step, the ticket and the cause: the agent's failure text reaches the controller without a wire field of its own. BOUNDED at the source
/// (the #228 follow-up bounds `localAlarms` at poll intake, and the agent never sends more than that): at most `LIMIT` entries, the most recent
/// failure of a (step, ticket) replacing its earlier one and the oldest entry leaving first, each cut to `WIDTH` characters. MARKED GUESS: the two
/// numbers.
///
/// An entry leaves when its cause is gone (#505), by two mechanisms: [#retireAbsent] drops the entries of a ticket whose directory is gone (the ticket
/// was collected, so nothing of it can be retried or acted on), and an entry of a step in `ONCE` is listed by one poll and retired by the next unless the step
/// raised it again meanwhile (`upload-overdue`: a fact the controller holds once the poll carried it; `adopt`, `mirror-start`: raised by the agent's start only;
/// `upload-refused`, `seal`, `gc`: raised again by every
/// poll that still holds the cause (`upload-refused`: by the collection while the record is quarantined), so a cause that is gone stops being listed). MARKED GUESS: a poll that
/// failed after `listed()` loses that one report; the controller's own record of the ticket (sealed LOST) is the durable fact.
public final class Failures {
    /// The most entries sent in one poll.
    public static final int LIMIT = 16;
    /// The most characters of one entry.
    public static final int WIDTH = 200;

    /// The steps whose entry is reported once, then retired.
    private static final Set<String> ONCE = Set.of("upload-refused",
                                                   "upload-overdue",
                                                   "seal",
                                                   "gc",
                                                   "adopt",
                                                   "mirror-start");

    private record Entry(String step, Option<String> ticket, String text, boolean reported) {
        Entry asReported() {
            return new Entry(step, ticket, text, true);
        }
    }

    private final Map<String, Entry> byStep = new LinkedHashMap<>();

    private Failures() {}

    public static Failures failures() {
        return new Failures();
    }

    public synchronized Unit record(TicketAlarm alarm) {
        var key = alarm.step() + " " + alarm.ticket().map(id -> id.value()).or("(sweep)");

        byStep.remove(key);
        byStep.put(key,
                   new Entry(alarm.step(),
                             alarm.ticket().map(id -> id.value()),
                             cut(alarm.line()),
                             false));
        byStep.keySet().stream().limit(Math.max(0, byStep.size() - LIMIT)).toList().forEach(byStep::remove);

        return unit();
    }

    /// A host-level entry of `step` whose text is `text` itself, without the step before it (a damaged mirror's alarm), cut like any other.
    public synchronized Unit recordHost(String step, String text) {
        var key = step + " (sweep)";

        byStep.remove(key);
        byStep.put(key, new Entry(step, Option.none(), cut(text), false));
        byStep.keySet().stream().limit(Math.max(0, byStep.size() - LIMIT)).toList().forEach(byStep::remove);

        return unit();
    }

    /// The host-level entry of `step` (a failure with no ticket) leaves the list: its cause is gone (`ImagePuller`).
    public synchronized Unit clear(String step) {
        byStep.remove(step + " (sweep)");

        return unit();
    }

    /// The entries of a ticket that is not among `present` (the ticket directories on disk) leave the list; host-level entries stay.
    public synchronized Unit retireAbsent(Set<String> present) {
        byStep.values().removeIf(entry -> entry.ticket()
                                               .map(id -> !present.contains(id))
                                               .or(false));

        return unit();
    }

    public synchronized List<String> listed() {
        byStep.values().removeIf(entry -> entry.reported() && ONCE.contains(entry.step()));
        var texts = byStep.values().stream().map(Entry::text).toList();

        byStep.entrySet().forEach(held -> held.setValue(held.getValue().asReported()));

        return texts;
    }

    private static String cut(String text) {
        return text.length() <= WIDTH
               ? text
               : String.valueOf(text.toCharArray(), 0, WIDTH);
    }
}
