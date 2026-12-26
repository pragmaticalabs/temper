package org.pragmatica.temper.v2.temperd.agents;

import java.time.Duration;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.controller.LearnedBooking;
import org.pragmatica.temper.v2.controller.ShapeKey;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;


/// What an ingested run leaves for the bookings of later runs of its shape (#576), written in the ingest's transaction. A run the
/// controller sealed itself has no record and writes nothing: it is no evidence.
sealed interface RunEvidence {
    /// `run_use` and `run_sampled_max` are written through `NULLIF(?, -1)`: a run that is no evidence, or has no sample, has none.
    /// `run_sampled_max` is the record's pinned maximum as sampled; `run_use` may instead be the limit the run hit.
    String WRITE = "UPDATE tickets SET shape_key = ?, run_use = NULLIF(?, -1), run_complete = ?, run_own_limit = ?, run_below_asked = ?, run_ended_at = ?, "
                 + "run_asked = ?, run_sampled_max = NULLIF(?, -1), run_seconds = NULLIF(?, -1) WHERE id = ?";

    static Promise<Unit> written(SqlConnector tx, Ticket ticket, TicketRecord record, UtcInstant now) {
        var submission = ticket.submission();
        var verdict = VerdictRules.sealed(record).verdict();
        var asked = submission.asked();
        var use = LearnedBooking.use(verdict, record.memPinnedMaxBytes(), record.memOwnOomKills(), submission.budget());

        return tx.update(WRITE,
                         ShapeKey.shapeKey(submission.spec()).text(),
                         use.or(-1L),
                         LearnedBooking.completed(submission.spec(),
                                                  record,
                                                  verdict),
                         LearnedBooking.hitOwnLimit(verdict,
                                                    record.memOwnOomKills()),
                         submission.budget() < asked,
                         now.value(),
                         asked,
                         LearnedBooking.reading(record.memPinnedMaxBytes()).or(-1L),
                         seconds(record, verdict).or(-1L),
                         ticket.id().text())
                 .map(_ -> Unit.unit());
    }

    /// temper#624: how long the run took, only for one with a verdict of the tests (passed, or failed tests): a run that was
    /// killed, lost, cancelled or timed out says nothing about the next one. None when a time is missing or the end is first.
    private static Option<Long> seconds(TicketRecord record, Verdict verdict) {
        return judged(verdict)
               ? Option.all(record.startedAt(),
                            record.endedAt())
                       .map((start, end) -> Duration.between(start.value(),
                                                             end.value()))
                       .filter(taken -> !taken.isNegative())
                       .map(Duration::toSeconds)
               : Option.none();
    }

    private static boolean judged(Verdict verdict) {
        return verdict instanceof Verdict.Passed || verdict instanceof Verdict.Failed failed && failed.kind() == FailureKind.TESTS;
    }

    record unused() implements RunEvidence {}
}
