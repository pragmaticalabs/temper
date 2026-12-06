package org.pragmatica.temper.v2.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.Retirement;
import org.pragmatica.temper.v2.agent.book.Revocation;
import org.pragmatica.temper.v2.agent.book.TicketWrites;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;

/// WP12b (design 3.2, gap-triage row 26): a `410` says this host's epoch is retired, so the agent stops the units it started,
/// through the stop seam (WP8's identity-checked stop is the implementation; here a recording stub). A ticket with a grant has
/// a unit; one with only an `accept.json`, or sealed, has none.
class RetiredHostStopsItsUnitsTest {
    private static final TicketId T1 = FakeTickets.id("t00000000001");

    private static final class Stops implements UnitStop {
        final List<String> stopped = new ArrayList<>();
        private final Set<String> failing;

        Stops(String... failing) {
            this.failing = Set.of(failing);
        }

        @Override
        public Result<Unit> stop(TicketId id) {
            stopped.add(id.value());
            return failing.contains(id.value())
                   ? Causes.cause("unit of " + id.value() + " would not stop").result()
                   : success(unit());
        }
    }

    /// The text-level writes a retirement asks for, recorded (the files are `FileTicketWrites`' and are proved on disk in
    /// `AgentMainProductionWiringTest`).
    private static final class Writes implements TicketWrites {
        final List<String> acceptsDeleted = new ArrayList<>();
        final List<String> grantsDeleted = new ArrayList<>();

        @Override
        public Result<Unit> deleteAccept(TicketId id) {
            acceptsDeleted.add(id.value());
            return success(unit());
        }

        @Override
        public Result<Unit> deleteGrant(TicketId id) {
            grantsDeleted.add(id.value());
            return success(unit());
        }
    }

    /// The agent's book, retiring through `Retirement`: what WP8's job book delegates to.
    private static final class RetiringBook extends EntryFixtures.RecordingBook {
        private final Retirement retirement;

        RetiringBook(EntryFixtures.Calls calls, Retirement retirement) {
            super(calls, List.of());
            this.retirement = retirement;
        }

        @Override
        public Result<Unit> retire() {
            return retirement.retire();
        }
    }

    private static FakeTickets host() {
        return FakeTickets.empty()
                          .granted("t00000000001", 1)
                          .accepted("t00000000002", 7, 1)
                          .sealed("t00000000003")
                          .granted("t00000000004", 1);
    }

    private static EntryFixtures.MemoryEpochs retire(FakeTickets tickets, Stops stops, EntryFixtures.Calls calls) {
        return retire(tickets, stops, new Writes(), calls);
    }

    private static EntryFixtures.MemoryEpochs retire(FakeTickets tickets, Stops stops, Writes writes, EntryFixtures.Calls calls) {
        var epochs = new EntryFixtures.MemoryEpochs(calls, 4);
        var store = BookStores.jsonStore(tickets);
        var loop = PollLoop.pollLoop(EntryFixtures.source(calls),
                                     EntryFixtures.answering(calls, new PollReply.Retired()),
                                     new RetiringBook(calls, Retirement.retirement(store, Revocation.revocation(store, stops, writes, id -> unit()))),
                                     EntryFixtures.extras(calls),
                                     epochs,
                                     FaultHook.none());
        calls.add("polled:" + loop.pollOnce().isSuccess());
        return epochs;
    }

    @Test
    void a410WithRunningUnits_stopsEachOfThem_andOnlyThem() {
        var calls = new EntryFixtures.Calls();
        var stops = new Stops();

        var epochs = retire(host(), stops, calls);

        assertThat(stops.stopped).as("stopped units").containsExactlyInAnyOrder("t00000000001", "t00000000004");
        assertThat(calls.list).as("poll result").contains("polled:true");
        assertThat(epochs.value).as("epoch after the retire").isZero();
    }

    @Test
    void a410_dropsEveryAcceptAndTheGrantsOfTheRunningUnits_butNotTheSealed() {
        var calls = new EntryFixtures.Calls();
        var writes = new Writes();

        retire(host(), new Stops(), writes, calls);

        assertThat(writes.acceptsDeleted).as("accept.json deleted for every ticket of the book").containsExactlyInAnyOrder("t00000000001", "t00000000002", "t00000000004");
        assertThat(writes.grantsDeleted).as("grant.json dropped for the running units").containsExactlyInAnyOrder("t00000000001", "t00000000004");
    }

    @Test
    void aUnitThatWillNotStop_failsThePoll_keepsTheEpoch_andDoesNotHideTheOthers() {
        var calls = new EntryFixtures.Calls();
        var stops = new Stops("t00000000001");

        var epochs = retire(host(), stops, calls);

        assertThat(stops.stopped).as("every stop attempted").containsExactlyInAnyOrder("t00000000001", "t00000000004");
        assertThat(calls.list).as("poll result").contains("polled:false");
        assertThat(epochs.value).as("epoch kept for the next 410").isEqualTo(4);
    }

    @Test
    void aBookThatCannotBeRead_stopsNothingAndFailsThePoll() {
        var calls = new EntryFixtures.Calls();
        var stops = new Stops();

        var epochs = retire(host().unreadableListing(), stops, calls);

        assertThat(stops.stopped).as("stopped units").isEmpty();
        assertThat(calls.list).as("poll result").contains("polled:false");
        assertThat(epochs.value).as("epoch kept").isEqualTo(4);
    }

    @Test
    void noRunningUnit_isASuccessWithNothingStopped() {
        var calls = new EntryFixtures.Calls();
        var stops = new Stops();

        var epochs = retire(FakeTickets.empty().accepted("t00000000002", 7, 1), stops, calls);

        assertThat(stops.stopped).isEmpty();
        assertThat(epochs.value).isZero();
    }
}
