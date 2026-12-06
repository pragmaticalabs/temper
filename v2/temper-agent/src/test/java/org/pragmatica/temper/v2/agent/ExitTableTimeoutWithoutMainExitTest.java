package org.pragmatica.temper.v2.agent;

import org.pragmatica.temper.v2.agent.unit.ExitTable;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.agent.unit.UnitStatus;
import org.pragmatica.temper.v2.protocol.record.Exit.Lost;
import org.pragmatica.temper.v2.protocol.record.LostReason;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.UnitFixture.causeOf;

/// F4 of the round-2 review: `Result=timeout` with no main exit (a start-phase timeout, the main process never ran). The table's
/// `timeout` row is for a main process that ran and was killed by the deadline; with no main exit the unit is `lost(unit-vanished)`
/// when it has failed and has no exit yet otherwise, never `timeout`.
class ExitTableTimeoutWithoutMainExitTest {
    private static UnitStatus statusOf(String activeState) {
        return UnitStatus.read(UnitShowFixture.Showing.showing(UnitShowFixture.timedOutBeforeMain(activeState)), UnitShowFixture.MANAGER, UnitShowFixture.UNIT).unwrap();
    }

    @Test
    void aFailedUnitWhoseStartTimedOutIsLostNotTimeout() {
        assertThat(ExitTable.exit(statusOf("failed")).unwrap()).isEqualTo(Lost.lost(LostReason.UNIT_VANISHED));
    }

    @Test
    void aUnitWhoseStartTimedOutButIsNotFailedYetHasNoExitYet() {
        var result = ExitTable.exit(statusOf("activating"));

        assertThat(result.isFailure()).isTrue();
        assertThat(causeOf(result)).isInstanceOf(UnitError.NotEnded.class);
    }
}
