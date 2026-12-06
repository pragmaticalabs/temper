package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.HostBook;
import org.pragmatica.temper.v2.agent.adapter.Refusals;
import org.pragmatica.temper.v2.agent.adapter.Unknowns;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.agent.source.SourceError;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// Invariant (A4, C-SSTART-RATCHET): no job starts without a prepared, verified workspace. The workspace of an offer is made BEFORE the offer is
/// accepted (the offer is in hand there, and `refused[]` only matters for an OFFERED row, `Ticket.refusedBy`); a source that cannot be prepared is the
/// offer's refusal, named by the cause, and nothing of the job is written, so no unit can start for it. A good source is accepted. One offer's
/// refusal never stops the next offer (C-POLL-ISOLATE). Each SourceError variant reaches `refused[]` with its own reason (`SourceError.reason()`, the one
/// mapping place): the failure inputs are the variants the workspace can produce.
class UnpreparedSourceIsRefusedTest {
    private static final TicketId BAD = TicketId.fromWire("t00000000001");
    private static final TicketId GOOD = TicketId.fromWire("t00000000002");

    private record Variant(String reason, Supplier<Cause> cause) {}

    private static final List<Variant> VARIANTS = List.of(new Variant("bundle-hash-mismatch", () -> SourceError.HashMismatch.hashMismatch("a", "b")),
                                                          new Variant("head-mismatch", () -> SourceError.HeadMismatch.headMismatch("a", "b")),
                                                          new Variant("bundle-not-fetched", () -> SourceError.NotFetched.notFetched("a", "404")),
                                                          new Variant("bundle-too-large", () -> SourceError.TooLarge.tooLarge(SourceError.TooLarge.LIMIT + 1)),
                                                          new Variant("bundle-unverifiable", () -> SourceError.Unverifiable.unverifiable("damaged")),
                                                          new Variant("base-missing", () -> SourceError.BaseMissing.baseMissing("prerequisite")),
                                                          new Variant("head-invalid", () -> SourceError.BadHead.badHead("zz")),
                                                          new Variant("workspace-wrong", () -> SourceError.WorkspaceWrong.workspaceWrong("HEAD is x")),
                                                          new Variant("workspace-not-made", () -> SourceError.NotMade.notMade("worktree", "exists")));

    private static List<String> refusedAs(Variant variant, Path root, WiredFixture.RecordingWriter writer, List<TicketId> prepared) {
        var refusals = Refusals.refusals();
        var book = HostBook.hostBook(WiredFixture.quiet(root).files(),
                                     BookStores.jsonStore(FakeTickets.empty()),
                                     BookFixture.AGENT,
                                     WiredFixture.PLENTY,
                                     WiredFixture.terms(),
                                     writer,
                                     refusals,
                                     Unknowns.unknowns(),
                                     offer -> prepare(variant, offer, prepared),
                                     alarm -> {});
        var calls = new EntryFixtures.Calls();
        var reply = new PollReply.Answered(EntryFixtures.answer(Option.none(),
                                                                List.of(BookFixture.offer(BAD.value(), BookFixture.GIB), BookFixture.offer(GOOD.value(), BookFixture.GIB)),
                                                                List.of(),
                                                                List.of()));
        var loop = PollLoop.pollLoop(EntryFixtures.source(calls),
                                     EntryFixtures.answering(calls, reply),
                                     book,
                                     EntryFixtures.extras(calls),
                                     new EntryFixtures.MemoryEpochs(calls, 4),
                                     FaultHook.none());

        assertThat(loop.pollOnce().isSuccess()).as("the poll").isTrue();
        return refusals.listed().stream().map(listed -> listed.id().value() + " " + listed.reason()).toList();
    }

    private static Result<Unit> prepare(Variant variant, Offer offer, List<TicketId> prepared) {
        prepared.add(offer.id());
        return offer.id().equals(BAD)
               ? variant.cause().get().<Unit> result()
               : Result.success(Unit.unit());
    }

    @Test
    void everySourceErrorVariant_isTheOffersRefusalWithItsOwnReason_andNothingOfTheJobIsWritten(@TempDir Path root) {
        for (var variant : VARIANTS) {
            var writer = new WiredFixture.RecordingWriter();
            var prepared = new ArrayList<TicketId>();

            var refused = refusedAs(variant, root, writer, prepared);

            assertThat(refused).as("the refusals for " + variant.reason()).containsExactly(BAD.value() + " " + variant.reason());
            assertThat(writer.accepted.stream().map(AcceptRecord::id).toList()).as("the accepts for " + variant.reason()).containsExactly(GOOD);
            assertThat(prepared).as("the sources prepared, in offer order").containsExactly(BAD, GOOD);
        }
    }

    @Test
    void theVariantsTheTestNames_areEveryVariantOfSourceError() {
        var named = VARIANTS.stream().map(variant -> variant.cause().get().getClass()).toList();

        assertThat(Set.of(SourceError.class.getPermittedSubclasses())).as("the permitted variants").isEqualTo(Set.copyOf(named));
    }
}
