package org.pragmatica.temper.v2.controller;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// What the controller keeps of a host's latest poll for its own functions: `h` and `free` (AD3; the book is `h - free`, so an
/// empty book is `free == h`; an overbooked host's free can pass `h`, see `Host.bookEmpty`), the agent's `local_alarms[]` and the ids the answer to that poll revoked from `held[]`
/// (`revoked-held`). Both alarm lists are open while the latest poll keeps them (§9: computed on read).
/// `releasedAt` is the controller's time of the latest poll whose `free` was above the report before it (a slot was released), or of the host's first
/// poll: the stored time from which a free slot is counted (`slot-unfilled`, C-QUEUE-CONVOY v2). It is absent in a report stored before it existed.
/// `reservedAt` is the controller's time of the latest poll of the host in which a reservation held it (the head of the queue waits for the host's slot,
/// so no ticket behind it is eligible there) or, once it lifted, of the first poll that found it lifted: tickets behind a reservation are eligible from the
/// poll that OBSERVES the lift, so a `slot-unfilled` alarm may open up to one poll period late, never early (C-V277-R2). `reserving` (stored as `reservingStored`, absent in a report stored before it existed: the codec reads an absent `Option` as none, an absent
/// primitive as an error) is set while the
/// latest poll was held by a reservation; the next poll that is not clears it and takes its own time as `reservedAt`.
/// `kinds` (#550) are the job kinds the latest poll said its agent runs, only those this controller knows, each once, so a poll cannot grow the row; absent when the
/// poll named none and in a report stored before it existed.
/// `idleSince` is the controller's time of the first of the unbroken polls, up to the latest, in which the host held no job, neither accepted nor running,
/// in the state it is in (`Host.reported`, `host-idle`, `host-closed`). `releasedAt` cannot say it: a job that ends while the host reports `H=0` raises no `free`. Absent while the latest poll holds
/// a job and in a report stored before it existed (the next poll then starts it).
/// `mirrors` (#565) are the repositories the latest poll said its agent holds a mirror of, as it spelled them; absent when the poll named no list and in a report
/// stored before it existed, which is not the same as an empty list (`Host.holds`).
public record Report(long h,
                     long free,
                     List<String> localAlarms,
                     List<TicketId> revokedHeld,
                     Option<UtcInstant> releasedAt,
                     Option<UtcInstant> reservedAt,
                     Option<Boolean> reservingStored,
                     Option<String> agentVersion,
                     Option<List<String>> kinds,
                     Option<UtcInstant> idleSince,
                     Option<List<String>> mirrors,
                     Option<Long> slotFree) {
    public static Report report(long h, long free, List<String> localAlarms, List<TicketId> revokedHeld) {
        return new Report(h,
                          free,
                          List.copyOf(localAlarms),
                          List.copyOf(revokedHeld),
                          Option.none(),
                          Option.none(),
                          Option.none(),
                          Option.none(),
                          Option.none(),
                          Option.none(),
                          Option.none(),
                          Option.none());
    }

    /// The report of a poll at `at` that follows `previous`: a `free` above the previous one (or no previous report) is a release at `at`.
    public static Report report(long h,
                                long free,
                                List<String> localAlarms,
                                List<TicketId> revokedHeld,
                                Option<Report> previous,
                                UtcInstant at,
                                String agentVersion) {
        return new Report(h,
                          free,
                          List.copyOf(localAlarms),
                          List.copyOf(revokedHeld),
                          released(free, previous, at),
                          previous.flatMap(Report::reservedAt),
                          previous.flatMap(Report::reservingStored),
                          Option.some(agentVersion),
                          Option.none(),
                          Option.none(),
                          Option.none(),
                          Option.none());
    }

    private static Option<UtcInstant> released(long free, Option<Report> previous, UtcInstant at) {
        return previous.map(last -> free > last.free()
                                    ? Option.some(at)
                                    : last.releasedAt())
                       .or(Option.some(at));
    }

    /// This report with the release time `previous` had, when it had one: for a host whose `free` rises without a release (an overbooked one, O-1224).
    Report keepingRelease(Option<Report> previous) {
        return new Report(h,
                          free,
                          localAlarms,
                          revokedHeld,
                          previous.flatMap(Report::releasedAt).orElse(releasedAt),
                          reservedAt,
                          reservingStored,
                          agentVersion,
                          kinds,
                          idleSince,
                          mirrors,
                          slotFree);
    }

    public Report reservedAt(UtcInstant at) {
        return new Report(h,
                          free,
                          localAlarms,
                          revokedHeld,
                          releasedAt,
                          Option.some(at),
                          Option.some(true),
                          agentVersion,
                          kinds,
                          idleSince,
                          mirrors,
                          slotFree);
    }

    /// The poll at `at` found no reservation holding the host: if the poll before was held, this poll observes the lift.
    public Report unreserved(UtcInstant at) {
        return reserving()
               ? new Report(h,
                            free,
                            localAlarms,
                            revokedHeld,
                            releasedAt,
                            Option.some(at),
                            Option.none(),
                            agentVersion,
                            kinds,
                            idleSince,
                            mirrors,
                            slotFree)
               : this;
    }

    /// Whether the latest poll was held by a reservation. A report stored before the flag existed has none, which reads as false.
    public boolean reserving() {
        return reservingStored.or(false);
    }

    /// This report with `version` as the agent version the host's latest poll named.
    public Report withAgentVersion(String version) {
        return new Report(h,
                          free,
                          localAlarms,
                          revokedHeld,
                          releasedAt,
                          reservedAt,
                          reservingStored,
                          Option.some(version),
                          kinds,
                          idleSince,
                          mirrors,
                          slotFree);
    }

    /// This report with the kinds a poll named.
    public Report withKinds(Option<List<String>> named) {
        return new Report(h,
                          free,
                          localAlarms,
                          revokedHeld,
                          releasedAt,
                          reservedAt,
                          reservingStored,
                          agentVersion,
                          named.map(Report::known),
                          idleSince,
                          mirrors,
                          slotFree);
    }

    /// This report with the time since which the host's polls have held no job; none while one is held.
    public Report withIdleSince(Option<UtcInstant> since) {
        return new Report(h,
                          free,
                          localAlarms,
                          revokedHeld,
                          releasedAt,
                          reservedAt,
                          reservingStored,
                          agentVersion,
                          kinds,
                          since,
                          mirrors,
                          slotFree);
    }

    /// This report with the mirrors a poll named (#565).
    public Report withMirrors(Option<List<String>> named) {
        return new Report(h,
                          free,
                          localAlarms,
                          revokedHeld,
                          releasedAt,
                          reservedAt,
                          reservingStored,
                          agentVersion,
                          kinds,
                          idleSince,
                          named,
                          slotFree);
    }

    /// temper#624: the room of the small slot as the latest poll stated it.
    public Report withSlotFree(Option<Long> room) {
        return new Report(h,
                          free,
                          localAlarms,
                          revokedHeld,
                          releasedAt,
                          reservedAt,
                          reservingStored,
                          agentVersion,
                          kinds,
                          idleSince,
                          mirrors,
                          room);
    }

    private static List<String> known(List<String> named) {
        return Stream.of(JobKind.values())
                     .map(JobKind::text)
                     .filter(named::contains)
                     .toList();
    }

    /// Whether the latest poll named `kind` among the kinds its agent runs.
    public boolean names(JobKind kind) {
        return kinds.filter(named -> named.contains(kind.text()))
                    .isPresent();
    }

    public boolean bookEmpty() {
        return free == h;
    }
}
