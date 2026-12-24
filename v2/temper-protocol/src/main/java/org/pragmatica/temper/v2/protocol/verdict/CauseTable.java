package org.pragmatica.temper.v2.protocol.verdict;

import java.util.List;
import java.util.Set;

import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;


/// VR9: the ordered table of causes, first match wins (design §7). `cause` is total over the verdicts and the live
/// host-silent state: the last row matches every verdict the rows above it did not.
public sealed interface CauseTable {
    /// `disk_low`: a guess of 512 MiB (D:1233); a red run whose host ended below it reads `disk`.
    long DISK_LOW_BYTES = 512L<< 20;
    String REASON_SEPARATOR = "; ";

    /// One row: its number in VR9 and its match.
    record Row(int number, Fn2<Option<TicketCause>, TicketRecord, Verdict> match) {
        public Row(int number, Fn2<Option<TicketCause>, TicketRecord, Verdict> match) {
            this.number = number;
            this.match = match;
            Components.nonNull(this);
        }

        public static Row row(int number, Fn2<Option<TicketCause>, TicketRecord, Verdict> match) {
            return new Row(number, match);
        }
    }

    /// Row labels are citations (VR9 row 9 is `product`, row 10 `passed`): a row added later takes the next free label and is placed where its precedence needs it. #379's `bootstrap` is row 11 and #438's `deps-unresolved` row 12 and #414's docker causes row 13, all matched before row 9.
    List<Row> ROWS = List.of(Row.row(1, CauseTable::hostSilent),
                             Row.row(2, CauseTable::unstarted),
                             Row.row(3, CauseTable::oom),
                             Row.row(4, CauseTable::dockerRestart),
                             Row.row(5, CauseTable::orphanedOrNamed),
                             Row.row(6, CauseTable::killed),
                             Row.row(7, CauseTable::ownLimit),
                             Row.row(8, CauseTable::disk),
                             Row.row(11, CauseTable::bootstrap),
                             Row.row(12, CauseTable::depsUnresolved),
                             Row.row(13, CauseTable::dockerUnavailable),
                             Row.row(14, CauseTable::undecided),
                             Row.row(15, CauseTable::depsTransfer),
                             Row.row(16, CauseTable::noOutput),
                             Row.row(9, CauseTable::product),
                             Row.row(10, CauseTable::passedRow));

    /// The first row that matches, over the sealed record and its verdict.
    static TicketCause cause(TicketRecord record, Verdict verdict) {
        return Option.from(ROWS.stream()
                               .map(row -> row.match()
                                              .apply(record, verdict))
                               .filter(Option::isPresent)
                               .findFirst())
                     .flatMap(found -> found)
                     .or(TicketCause.PRODUCT);
    }

    private static Option<TicketCause> matching(boolean applies, TicketCause cause) {
        return applies
               ? some(cause)
               : none();
    }

    private static boolean lostFor(Verdict verdict, Set<LostReason> reasons) {
        return verdict instanceof Verdict.Lost lost && reasons.contains(lost.reason());
    }

    private static Option<TicketCause> hostSilent(TicketRecord record, Verdict verdict) {
        return matching(verdict instanceof Verdict.Running || verdict instanceof Verdict.Overdue,
                        TicketCause.HOST_SILENT);
    }

    private static Option<TicketCause> unstarted(TicketRecord record, Verdict verdict) {
        return switch (verdict) {
            case Verdict.Refused _ -> some(TicketCause.REFUSED);
            case Verdict.Cancelled _ -> some(TicketCause.CANCELLED);
            case Verdict.Expired _ -> some(TicketCause.EXPIRED);
            case Verdict.Lost _, Verdict.Failed _, Verdict.Empty _, Verdict.Passed _, Verdict.Running _, Verdict.Overdue _, Verdict.Undecided _ -> none();
        };
    }

    private static Option<TicketCause> oom(TicketRecord record, Verdict verdict) {
        return matching(lostFor(verdict,
                                Set.of(LostReason.HOST_OOM,
                                       LostReason.OOMD,
                                       LostReason.STANDING_OOM,
                                       LostReason.QUEUE_OOM)),
                        TicketCause.OOM);
    }

    private static Option<TicketCause> dockerRestart(TicketRecord record, Verdict verdict) {
        return matching(lostFor(verdict, Set.of(LostReason.DOCKER_RESTART)), TicketCause.DOCKER_RESTART);
    }

    /// Row 5 holds the lost tickets the agent could not carry to a result: most are `orphaned`; one whose archive failed twice names itself, `archive-failed` (C-378: it was hidden as `orphaned` when #378 stopped a host for 2 h).
    private static Option<TicketCause> orphanedOrNamed(TicketRecord record, Verdict verdict) {
        return lostFor(verdict, Set.of(LostReason.ARCHIVE_FAILED))
               ? some(TicketCause.ARCHIVE_FAILED)
               : orphaned(record, verdict);
    }

    private static Option<TicketCause> orphaned(TicketRecord record, Verdict verdict) {
        return matching(lostFor(verdict,
                                Set.of(LostReason.UNIT_VANISHED,
                                       LostReason.AGENT_UNKNOWN,
                                       LostReason.HOST_RETIRED,
                                       LostReason.START_FAILED,
                                       LostReason.FINDINGS_ABSENT,
                                       LostReason.HOST_UNSEALED)),
                        TicketCause.ORPHANED);
    }

    /// #414: a ticket sealed `LOST(docker-unavailable)`: its host could not start a container at the ticket's start (the agent's probe); `LOST(docker-probe-infra)`: the probe could not judge (its image is not on the host), kept apart. Row 13, after rows 11 and 12: its reasons (lost only) are no other row's, so its place only needs to keep the cited rows where they were.
    private static Option<TicketCause> dockerUnavailable(TicketRecord record, Verdict verdict) {
        return lostFor(verdict, Set.of(LostReason.DOCKER_PROBE_INFRA))
               ? some(TicketCause.DOCKER_PROBE_INFRA)
               : matching(lostFor(verdict, Set.of(LostReason.DOCKER_UNAVAILABLE)), TicketCause.DOCKER_UNAVAILABLE);
    }

    /// #596: a job that hung while no test ran and was ended for it, `LOST(no-output)`. Its reason is no other row's, so its place only keeps the cited rows where they were.
    private static Option<TicketCause> noOutput(TicketRecord record, Verdict verdict) {
        return matching(lostFor(verdict, Set.of(LostReason.NO_OUTPUT)), TicketCause.NO_OUTPUT);
    }

    private static Option<TicketCause> killed(TicketRecord record, Verdict verdict) {
        return matching(lostFor(verdict, Set.of(LostReason.SIGNAL)), TicketCause.KILLED);
    }

    /// `FAILED(no-output)` (#596) is named here for the reader: without this arm no later row takes it and the default is `PRODUCT` too.
    private static Option<TicketCause> ownLimit(TicketRecord record, Verdict verdict) {
        return verdict instanceof Verdict.Failed failed
               ? switch (failed.kind()) {
            case TIMEOUT -> some(TicketCause.TIMEOUT);
            case OOM -> some(VerdictRules.jvmOomeOnly(record)
                             ? TicketCause.OOM_JVM
                             : TicketCause.OOM_OWN);
            case NO_OUTPUT -> some(TicketCause.PRODUCT);
            case TESTS, RC, MISSING_CLASSES, CONTROL_RED -> none();
        }
               : none();
    }

    private static Option<TicketCause> disk(TicketRecord record, Verdict verdict) {
        return matching(isProductRed(verdict) && record.diskFreeEnd().map(free -> free < DISK_LOW_BYTES).or(false),
                        TicketCause.DISK);
    }

    private static boolean isProductRed(Verdict verdict) {
        return switch (verdict) {
            case Verdict.Failed failed -> failed.kind() == FailureKind.TESTS || failed.kind() == FailureKind.RC || failed.kind() == FailureKind.MISSING_CLASSES || failed.kind() == FailureKind.CONTROL_RED;
            case Verdict.Empty _ -> true;
            case Verdict.Refused _, Verdict.Cancelled _, Verdict.Expired _, Verdict.Lost _, Verdict.Passed _, Verdict.Running _, Verdict.Overdue _, Verdict.Undecided _ -> false;
        };
    }

    /// #379: a red run whose seal names the cause `bootstrap` (job.sh exit 8: the `--bootstrap` pre-step failed and the main run never started) is `bootstrap`, never `product`. The name is the one `TicketRecord.cause` carries
    /// (`TicketCause.BOOTSTRAP.text()`); like every cause it is computed when read, so no stored verdict or column changes. Rows are evaluated in list order: after `disk` (row 8), before `product` (row 9).
    private static Option<TicketCause> bootstrap(TicketRecord record, Verdict verdict) {
        return leadingReasonRow(record, verdict, TicketCause.BOOTSTRAP);
    }

    /// #438 (C-438-1): a red build or control whose seal leads with `deps-unresolved` (job.sh wrote it for exit 6/9, the agent read it from `mutate.log` for exit 16) is `deps-unresolved`, never `product`. Same shape as `bootstrap`; the verdict and its exit stay as they were.
    private static Option<TicketCause> depsUnresolved(TicketRecord record, Verdict verdict) {
        return leadingReasonRow(record, verdict, TicketCause.DEPS_UNRESOLVED);
    }

    /// #538 (C-T538, MARKED GUESS: the name): a red build or control whose seal leads with `deps-transfer` (the agent read a Maven `Could not transfer artifact` line with a transport signature: a truncated body, a reset, a timeout, a failed checksum) is `deps-transfer`,
    /// never `product`. Infrastructure, like `disk`: the verdict stays `FAILED(rc)` (the run is red, and no rule changes, so `VERDICT_RULES_VERSION` and its digest stand); the cause is what tells a reader, and a re-book (part 2), that the host's network failed and not the change. Row 14, the next free label, placed beside `deps-unresolved`.
    private static Option<TicketCause> depsTransfer(TicketRecord record, Verdict verdict) {
        return leadingReasonRow(record, verdict, TicketCause.DEPS_TRANSFER);
    }

    private static Option<TicketCause> leadingReasonRow(TicketRecord record, Verdict verdict, TicketCause named) {
        return matching(isProductRed(verdict) && record.cause()
                                                       .map(CauseTable::leadingReason)
                                                       .filter(named.text()::equals)
                                                       .isPresent(),
                        named);
    }

    /// Whether the record's cause names `named` as its leading reason (`docker-unavailable; <probe's words>`).
    static boolean namesCause(TicketRecord record, TicketCause named) {
        return leadsWith(record, named.text());
    }

    static boolean leadsWith(TicketRecord record, String reason) {
        return record.cause()
                     .map(CauseTable::leadingReason)
                     .filter(reason::equals)
                     .isPresent();
    }

    /// The cause names its leading reason first; later reasons follow after `; ` (`bootstrap; window unreadable: ...`, #364). Readers match the leading segment, never the whole text.
    static String leadingReason(String cause) {
        var end = cause.indexOf(REASON_SEPARATOR);

        return end < 0
               ? cause
               : cause.substring(0, end);
    }

    /// The leading reason of a job that ended by its own exit, written by the agent when it could not read the window's end: it says how the job ended and names no cause for it (#550).
    static String jobExited(int rc) {
        return "job exited rc " + rc;
    }

    /// #461: a ticket sealed `UNDECIDED` (no VR1 rule matched its record) is `undecided`, never `product`.
    private static Option<TicketCause> undecided(TicketRecord record, Verdict verdict) {
        return matching(verdict instanceof Verdict.Undecided, TicketCause.UNDECIDED);
    }

    private static Option<TicketCause> product(TicketRecord record, Verdict verdict) {
        return matching(isProductRed(verdict), TicketCause.PRODUCT);
    }

    private static Option<TicketCause> passedRow(TicketRecord record, Verdict verdict) {
        return matching(verdict instanceof Verdict.Passed, TicketCause.NONE);
    }

    record unused() implements CauseTable {}
}
