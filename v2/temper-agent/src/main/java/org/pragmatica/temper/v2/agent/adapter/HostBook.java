package org.pragmatica.temper.v2.agent.adapter;


import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.entry.JobBook;
import org.pragmatica.temper.v2.agent.seam.DiskProbe;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// STUB (red commit): accepts nothing and decides nothing.
public record HostBook(HostFiles files,
                       TicketStore tickets,
                       String agentCgroup,
                       DiskProbe disk,
                       TermsSource terms,
                       BookWriter writer,
                       Refusals refusals) implements JobBook {
    public static HostBook hostBook(HostFiles files,
                                    TicketStore tickets,
                                    String agentCgroup,
                                    DiskProbe disk,
                                    TermsSource terms,
                                    BookWriter writer,
                                    Refusals refusals) {
        return new HostBook(files, tickets, agentCgroup, disk, terms, writer, refusals);
    }

    @Override
    public Result<Unit> accept(Offer offer) {
        return success(unit());
    }

    @Override
    public Result<Option<TicketId>> grant(TicketId id, long epoch, long answerSeq) {
        return writer.grant(id, epoch, answerSeq);
    }

    @Override
    public Result<Unit> start(TicketId id) {
        return writer.start(id);
    }

    @Override
    public Result<Unit> revoke(TicketId id) {
        return writer.revoke(id);
    }

    @Override
    public Result<Unit> discardOlderThan(long epoch) {
        return writer.discardOlderThan(epoch);
    }

    @Override
    public Result<Unit> retire() {
        return writer.retire();
    }
}
