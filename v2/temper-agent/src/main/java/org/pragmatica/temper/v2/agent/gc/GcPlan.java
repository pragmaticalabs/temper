package org.pragmatica.temper.v2.agent.gc;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;


/// The deletions and the alarms due at `now` (pure; WP6, TK5, C-S4H-GC-POM item 1, C-V213A F4, #258 C-V2-GC-LIMITS). An acknowledged ticket's out directory `out/<id>` and workspace `ws/<id>` go `keep` after its acknowledgement
/// (out first: GC order is out, ws, tickets, so a crash leaves the directory that proves the ticket, never an orphan out) and its ticket directory `tickets/<id>` [#TICKET_LIFE] after it. An unsettled ticket, whatever it holds,
/// goes whole [#TICKET_LIFE] after it was born, so no state of a ticket keeps a directory for ever. A sealed record the controller has not stored is the only copy of a result: it is alarmed `upload-overdue` [#T_UPLOAD] after
/// it was sealed, and `result-lost` when it is collected. A clock before the due moment makes nothing due. There is no bundle target and no mirror target: neither is a ticket's.
/// [guess: out/<id> is dated like the workspace, nothing reads it after the ack; settle: CTO]
public sealed interface GcPlan {
    /// L_gc: how long any ticket lives (C-V2-GC-LIMITS (a)). It exceeds every run bound plus [#RUN_MARGIN] (`GcLimitsTest`), so a unit that can still run is never collected.
    Duration TICKET_LIFE = Duration.ofDays(7);
    /// T_upload: sixty attempts at the poll's ceiling of 60 s, one attempt per poll with no schedule of its own (`RecordUploader`, `Backoff.CEILING_MILLIS`). [guess: sixty attempts; settle: CTO]
    Duration T_UPLOAD = Duration.ofHours(1);
    /// How long a quarantined record is kept (C-TEMPER-516-5): the time an operator has to take a record the controller refused for good. [guess: seven days, the CTO's figure; settle: CTO]
    Duration QUARANTINE_LIFE = Duration.ofDays(7);
    /// What L_gc must exceed the longest run bound by: the time from the accept to the unit's start (preparation, at most `PREPARE_DEADLINE` per attempt and begun again on every poll), the unit's stop (`TimeoutStopSec=30`) and the seal's
    /// retries. [guess: two days; settle: CTO]
    Duration RUN_MARGIN = Duration.ofDays(2);

    static List<GcTarget> plan(Instant now, Duration keep, List<GcTicket> tickets) {
        return tickets.stream()
                      .flatMap(ticket -> own(now, keep, ticket))
                      .toList();
    }

    /// The alarms due at `now`, in the order they must be raised: for one ticket `upload-overdue` before `result-lost`.
    static List<GcAlarm> alarms(Instant now, List<GcTicket> tickets) {
        return tickets.stream()
                      .flatMap(ticket -> alarmsOf(now, ticket))
                      .toList();
    }

    /// The quarantined records past [#QUARANTINE_LIFE] at `now`: their directories are collected.
    static List<GcTarget> quarantine(Instant now, List<GcQuarantined> held) {
        return held.stream()
                   .flatMap(record -> due(now,
                                          record.at().plus(QUARANTINE_LIFE),
                                          new GcTarget.Quarantine(record.id())))
                   .toList();
    }

    /// The quarantined records still held at `now`: each owes the alarm `upload-refused` until it leaves quarantine.
    static List<GcQuarantined> refused(Instant now, List<GcQuarantined> held) {
        return held.stream()
                   .filter(record -> now.isBefore(record.at().plus(QUARANTINE_LIFE)))
                   .toList();
    }

    private static Stream<GcTarget> own(Instant now, Duration keep, GcTicket ticket) {
        return switch (ticket) {
            case GcTicket.Acknowledged(var id, var at) -> Stream.of(due(now, at.plus(keep), new GcTarget.Output(id)),
                                                                    due(now, at.plus(keep), new GcTarget.JobDir(id)),
                                                                    due(now, at.plus(keep), new GcTarget.Workspace(id)),
                                                                    due(now,
                                                                        at.plus(TICKET_LIFE),
                                                                        new GcTarget.TicketDir(id))).flatMap(due -> due);
            case GcTicket.Unsettled(var id, var born, _) -> Stream.of(new GcTarget.Output(id),
                                                                      new GcTarget.JobDir(id),
                                                                      new GcTarget.Workspace(id),
                                                                      new GcTarget.TicketDir(id)).flatMap(target -> due(now,
                                                                                                                        born.plus(TICKET_LIFE),
                                                                                                                        target));
        };
    }

    private static Stream<GcAlarm> alarmsOf(Instant now, GcTicket ticket) {
        return switch (ticket) {
            case GcTicket.Acknowledged _ -> Stream.empty();
            case GcTicket.Unsettled(var id, var born, var unstoredSince) -> unstoredSince.stream().flatMap(sealed -> Stream.of(overdue(now,
                                                                                                                                       sealed,
                                                                                                                                       id),
                                                                                                                               lost(now,
                                                                                                                                    born,
                                                                                                                                    id)).flatMap(alarm -> alarm.stream()));
        };
    }

    private static Option<GcAlarm> overdue(Instant now, Instant sealed, String id) {
        return now.isBefore(sealed.plus(T_UPLOAD))
               ? Option.none()
               : Option.some(GcAlarm.gcAlarm(GcAlarm.Kind.UPLOAD_OVERDUE, id));
    }

    private static Option<GcAlarm> lost(Instant now, Instant born, String id) {
        return now.isBefore(born.plus(TICKET_LIFE))
               ? Option.none()
               : Option.some(GcAlarm.gcAlarm(GcAlarm.Kind.RESULT_LOST, id));
    }

    private static Stream<GcTarget> due(Instant now, Instant at, GcTarget target) {
        return now.isBefore(at)
               ? Stream.empty()
               : Stream.of(target);
    }

    record unused() implements GcPlan {}
}
