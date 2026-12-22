package org.pragmatica.temper.v2.agent.adapter;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// #505: a local alarm outlives its cause. An entry of a ticket whose directory is gone leaves the list, and `upload-refused` / `upload-overdue` (facts the controller already holds once it has the poll) are listed once.
class FailuresRetireTest {
    private static final TicketId GONE = TicketId.ticketId("g00000000001").unwrap();
    private static final TicketId HERE = TicketId.ticketId("h00000000001").unwrap();
    private static final Cause CAUSE = Causes.cause("boom");

    private static Failures filled() {
        var failures = Failures.failures();

        failures.record(TicketAlarm.ofTicket("seal", GONE, CAUSE));
        failures.record(TicketAlarm.ofTicket("seal", HERE, CAUSE));
        failures.record(TicketAlarm.ofSweep(CAUSE));
        return failures;
    }

    @Test
    void anEntryOfATicketWhoseDirectoryIsGoneLeavesTheList() {
        var failures = filled();

        failures.retireAbsent(Set.of(HERE.value()));

        assertThat(failures.listed()).hasSize(2).noneMatch(line -> line.contains(GONE.value()));
    }

    @Test
    void anUploadRefusedEntryIsListedOnceThenRetired() {
        var failures = Failures.failures();

        failures.record(TicketAlarm.ofTicket("upload-refused", HERE, CAUSE));
        failures.record(TicketAlarm.ofTicket("upload-overdue", HERE, CAUSE));

        assertThat(failures.listed()).as("first poll").hasSize(2);
        assertThat(failures.listed()).as("later polls").isEmpty();
    }

    @Test
    void aSealFailureIsListedOnlyWhileEveryPollRaisesItAgain() {
        var failures = filled();

        assertThat(failures.listed()).hasSize(3);
        failures.record(TicketAlarm.ofTicket("seal", HERE, CAUSE));

        assertThat(failures.listed()).as("HERE raised again, GONE and the sweep entry did not").hasSize(1).allMatch(line -> line.contains(HERE.value()));
    }
}
