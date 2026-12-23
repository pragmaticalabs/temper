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
    /// `run_use` is written through `NULLIF(?, -1)`: a run that is no evidence has none.
    String WRITE = "UPDATE tickets SET shape_key = ?, run_use = NULLIF(?, -1), run_own_limit = ?, run_below_asked = ?, run_ended_at = ? WHERE id = ?";

    static Promise<Unit> written(SqlConnector tx, Ticket ticket, TicketRecord record, UtcInstant now) {
        var submission = ticket.submission();
        var verdict = VerdictRules.sealed(record).verdict();
        var use = LearnedBooking.use(verdict, record.memPinnedMaxBytes(), record.memOwnOomKills(), submission.budget());

        return tx.update(WRITE,
                         ShapeKey.shapeKey(submission.spec()).text(),
                         use.or(-1L),
                         LearnedBooking.hitOwnLimit(verdict,
                                                    record.memOwnOomKills()),
                         submission.budget() < LearnedBooking.asked(submission.spec()),
                         now.value(),
                         ticket.id().text())
                 .map(_ -> Unit.unit());
    }

    record unused() implements RunEvidence {}
}
