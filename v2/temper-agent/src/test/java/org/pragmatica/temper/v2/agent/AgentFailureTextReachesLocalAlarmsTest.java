package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.Failures;
import org.pragmatica.temper.v2.agent.adapter.HostPollSource;
import org.pragmatica.temper.v2.agent.adapter.Refusals;
import org.pragmatica.temper.v2.agent.adapter.Unknowns;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// C-POLL-ISOLATE-A (2): the agent's failure text for a ticket's step goes in `localAlarms` of the next poll, naming the ticket (no wire cause
/// field), and is bounded at the source: at most `Failures.LIMIT` entries of at most `Failures.WIDTH` characters, a (step, ticket) listed once.
/// NEW API, so no red at the base (`Failures` did not exist): a source that sends no failure text, or an unbounded list, fails here.
class AgentFailureTextReachesLocalAlarmsTest {
    private static PollBody polled(Path root, Failures failures) {
        var tickets = FakeTickets.empty();

        return HostPollSource.hostPollSource(WiredFixture.quiet(root).files(), BookStores.jsonStore(tickets), tickets, BookFixture.AGENT, WiredFixture.PLENTY,
                                             WiredFixture.terms(), Refusals.refusals(), Unknowns.unknowns(), failures, WiredFixture.quietDrift(), alarm -> {})
                             .snapshot(9)
                             .unwrap();
    }

    @Test
    void aFailedStep_isListedUnderLocalAlarmsWithTheTicketAndTheCauseText(@TempDir Path root) {
        var failures = Failures.failures();

        failures.record(TicketAlarm.ofTicket("start", TicketId.fromWire("t00000000007"), Causes.cause("systemd-run cannot start")));

        assertThat(polled(root, failures).localAlarms()).hasSize(1).first().asString().contains("t00000000007").contains("start").contains("systemd-run cannot start");
    }

    @Test
    void theList_isBoundedInCountAndWidth_andAStepOfATicketIsListedOnce(@TempDir Path root) {
        var failures = Failures.failures();
        var long_ = "x".repeat(500);

        for (var number = 0; number < 40; number++) {
            failures.record(TicketAlarm.ofTicket("revoke", TicketId.fromWire("t0000000%04d".formatted(number)), Causes.cause(long_)));
        }
        failures.record(TicketAlarm.ofTicket("revoke", TicketId.fromWire("t00000000039"), Causes.cause("again")));

        var alarms = polled(root, failures).localAlarms();

        assertThat(alarms).hasSize(Failures.LIMIT);
        assertThat(alarms).allSatisfy(text -> assertThat(text.length()).isLessThanOrEqualTo(Failures.WIDTH));
        assertThat(alarms.stream().filter(text -> text.contains("t00000000039")).count()).as("the ticket's entries").isEqualTo(1);
        assertThat(alarms.getLast()).contains("again");
    }
}
