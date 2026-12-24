package org.pragmatica.temper.v2.temperd.agents;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.controller.LearnedBooking;
import org.pragmatica.temper.v2.controller.ShapeKey;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;


/// What an ingested run leaves for the bookings of later runs of its shape (#576), written in the ingest's transaction. A run the
/// controller sealed itself has no record and writes nothing: it is no evidence.
sealed interface RunEvidence {
    /// `run_use` and `run_sampled_max` are written through `NULLIF(?, -1)`: a run that is no evidence, or has no sample, has none.
    /// `run_sampled_max` is the record's pinned maximum as sampled; `run_use` may instead be the limit the run hit.
    String WRITE = "UPDATE tickets SET shape_key = ?, run_use = NULLIF(?, -1), run_complete = ?, run_own_limit = ?, run_below_asked = ?, run_ended_at = ?, "
                 + "run_asked = ?, run_sampled_max = NULLIF(?, -1) WHERE id = ?";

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
                         ticket.id().text())
                 .map(_ -> Unit.unit());
    }

    record unused() implements RunEvidence {}
}
