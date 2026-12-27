package org.pragmatica.temper.v2.arch;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.entry.AgentError;
import org.pragmatica.temper.v2.agent.entry.JobBook;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.record.TicketId;

/// A control of `NoUnwiredSeamsArchTest` (C-V219 F3): a seam implementation that MIXES one real seam method with one pending one
/// (`accept` fails naming what it waits for; the others delegate). The stand-in rule counts seam methods, so it must flag
/// exactly `accept`; a rule that counts the class sees a class that does real work and flags nothing.
final class MixedSeamFixture implements JobBook {
    private final JobBook real;

    MixedSeamFixture(JobBook real) {
        this.real = real;
    }

    @Override
    public Unit overbook(Option<Integer> percent) {
        return real.overbook(percent);
    }

    @Override
    public Unit smallSlot(Option<Boolean> stated) {
        return real.smallSlot(stated);
    }

    @Override
    public Unit memoryLimit(Option<Long> bytes) {
        return real.memoryLimit(bytes);
    }

    @Override
    public Result<Unit> accept(Offer offer) {
        return AgentError.Pending.pending("the mixed fixture's accept").result();
    }

    @Override
    public Result<Option<TicketId>> grant(TicketId id, long epoch, long answerSeq) {
        return real.grant(id, epoch, answerSeq);
    }

    @Override
    public Result<Unit> start(TicketId id) {
        return real.start(id);
    }

    @Override
    public Result<Unit> revoke(TicketId id) {
        return real.revoke(id);
    }

    @Override
    public Result<Unit> discardOlderThan(long epoch) {
        return real.discardOlderThan(epoch);
    }

    @Override
    public Result<Unit> retire() {
        return real.retire();
    }

    @Override
    public Result<Unit> sealEnded(long epoch) {
        return real.sealEnded(epoch);
    }

    @Override
    public Result<Unit> reconcile(List<TicketId> running) {
        return real.reconcile(running);
    }
}
