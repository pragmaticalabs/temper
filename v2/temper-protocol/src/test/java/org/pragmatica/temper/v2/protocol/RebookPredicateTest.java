package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.verdict.Rebook;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;

import static org.assertj.core.api.Assertions.assertThat;

/// C-T538 addendum: the infrastructure classes that re-book, once, and the ones that never do.
class RebookPredicateTest {
    @Test
    void depsTransfer_rebooksOnce() {
        assertThat(TicketCause.DEPS_TRANSFER.rebook()).isEqualTo(Rebook.ONCE);
    }

    @Test
    void dockerRestart_rebooksOnce() {
        assertThat(TicketCause.DOCKER_RESTART.rebook()).isEqualTo(Rebook.ONCE);
    }

    @Test
    void orphaned_rebooksOnce() {
        assertThat(TicketCause.ORPHANED.rebook()).isEqualTo(Rebook.ONCE);
    }

    @Test
    void disk_rebooksOnlyOntoAnotherHost() {
        assertThat(TicketCause.DISK.rebook()).isEqualTo(Rebook.OTHER_HOST);
    }

    /// A kill the run's own limit does not explain is the host's or a neighbour's; the run's own limit (`oom-own`, `oom-jvm`) is the lane's to raise.
    @Test
    void aKillThatIsNotTheRunsOwn_rebooksOnce_andAnOwnOneNever() {
        assertThat(TicketCause.OOM.rebook()).isEqualTo(Rebook.ONCE);
        assertThat(TicketCause.OOM_OWN.rebook()).isEqualTo(Rebook.NO);
        assertThat(TicketCause.OOM_JVM.rebook()).isEqualTo(Rebook.NO);
    }

    @Test
    void killed_neverRebooks_untilIssue541SplitsPlatformKillsFromStops() {
        assertThat(TicketCause.KILLED.rebook()).isEqualTo(Rebook.NO);
    }

    @Test
    void depsUnresolved_neverRebooks() {
        assertThat(TicketCause.DEPS_UNRESOLVED.rebook()).isEqualTo(Rebook.NO);
    }

    /// #461: `undecided` means no verdict rule matched the record, a gap in the rules, not the host; a second run would only repeat it.
    @Test
    void undecided_neverRebooks() {
        assertThat(TicketCause.UNDECIDED.rebook()).isEqualTo(Rebook.NO);
    }

    @Test
    void aDeadlineKillAndAProductRedNeverRebook() {
        assertThat(TicketCause.TIMEOUT.rebook()).isEqualTo(Rebook.NO);
        assertThat(TicketCause.PRODUCT.rebook()).isEqualTo(Rebook.NO);
    }
}
