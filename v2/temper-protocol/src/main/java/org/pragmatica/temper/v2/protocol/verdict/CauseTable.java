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

    /// The causes naming which leg of a red mutate control failed (#457).
    List<TicketCause> CONTROL_LEGS = List.of(TicketCause.CONTROL_NOT_BUILT,
                                             TicketCause.CONTROL_COMPILE,
                                             TicketCause.CONTROL_FAILURES,
                                             TicketCause.CONTROL_UNCREDITED);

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

    /// Row labels are citations (VR9 row 9 is `product`, row 10 `passed`): a row added later takes the next free label and is placed where its precedence needs it. #379's `bootstrap` is row 11, #438's `deps-unresolved` row 12 and #457's `control` row 13, all matched before row 9; row 12 reads before row 13, so a control that ended on an unresolved artifact is `deps-unresolved`, not a control leg.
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
                             Row.row(13, CauseTable::control),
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
            case Verdict.Lost _, Verdict.Failed _, Verdict.Empty _, Verdict.Passed _, Verdict.Running _, Verdict.Overdue _ -> none();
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

    private static Option<TicketCause> killed(TicketRecord record, Verdict verdict) {
        return matching(lostFor(verdict, Set.of(LostReason.SIGNAL)), TicketCause.KILLED);
    }

    private static Option<TicketCause> ownLimit(TicketRecord record, Verdict verdict) {
        return verdict instanceof Verdict.Failed failed
               ? switch (failed.kind()) {
            case TIMEOUT -> some(TicketCause.TIMEOUT);
            case OOM -> some(TicketCause.OOM_OWN);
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
            case Verdict.Refused _, Verdict.Cancelled _, Verdict.Expired _, Verdict.Lost _, Verdict.Passed _, Verdict.Running _, Verdict.Overdue _ -> false;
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

    private static Option<TicketCause> leadingReasonRow(TicketRecord record, Verdict verdict, TicketCause named) {
        return matching(isProductRed(verdict) && record.cause()
                                                       .map(CauseTable::leadingReason)
                                                       .filter(named.text()::equals)
                                                       .isPresent(),
                        named);
    }

    /// The cause names its leading reason first; later reasons follow after `; ` (`bootstrap; window unreadable: ...`, #364). Readers match the leading segment, never the whole text.
    private static String leadingReason(String cause) {
        var end = cause.indexOf(REASON_SEPARATOR);

        return end < 0
               ? cause
               : cause.substring(0, end);
    }

    /// #457: a `FAILED(control-red)` run is never `product`: the control ran before any mutant and says nothing of the product under test. The leg is the leading reason the agent sealed into `TicketRecord.cause`
    /// (`control-not-built; <first error>`, ...); a record that names none (sealed by an agent from before #457) is the bare `control-red`.
    private static Option<TicketCause> control(TicketRecord record, Verdict verdict) {
        return matching(verdict instanceof Verdict.Failed failed && failed.kind() == FailureKind.CONTROL_RED,
                        record.cause()
                              .map(CauseTable::leadingReason)
                              .flatMap(CauseTable::leg)
                              .or(TicketCause.CONTROL_RED));
    }

    private static Option<TicketCause> leg(String reason) {
        return Option.from(CONTROL_LEGS.stream().filter(leg -> leg.text()
                                                                  .equals(reason)).findFirst());
    }

    private static Option<TicketCause> product(TicketRecord record, Verdict verdict) {
        return matching(isProductRed(verdict), TicketCause.PRODUCT);
    }

    private static Option<TicketCause> passedRow(TicketRecord record, Verdict verdict) {
        return matching(verdict instanceof Verdict.Passed, TicketCause.NONE);
    }

    record unused() implements CauseTable {}
}
