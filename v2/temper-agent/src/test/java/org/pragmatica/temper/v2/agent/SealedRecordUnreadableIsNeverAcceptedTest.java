package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.unit.UnitError;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S2-HOSTREAD at the record of a ticket (`BookStores.recorded`): a `record.json` that is there but cannot be read is a failure,
/// never "no record". The seal takes that read as the proof that nothing was written yet, so an unreadable record read as absent
/// would let the sealer write over a record it could not see. With the durable marker present the seal is refused before the
/// record is read at all; without it the unreadable record fails the seal. Either way nothing is read, written or stopped.
class SealedRecordUnreadableIsNeverAcceptedTest {
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);
    private static final String ID = "t00000000001";

    @Test
    void aDurableMarkerWithAnUnreadableRecordIsRefusedAsSealedAndNothingIsReadWrittenOrStopped(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED).alreadySealed("{}");
        fixture.tickets.unreadable(ID, BookPaths.SEALED);

        var sealed = fixture.sealer().seal(fixture.job(false));

        assertThat(FixtureCauses.of(sealed)).isInstanceOf(UnitError.AlreadySealed.class);
        assertThat(fixture.events).isEmpty();
        assertThat(fixture.written).isEmpty();
    }

    @Test
    void aRecordThatCannotBeReadFailsTheSealAndIsNeverWrittenOver(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED);
        fixture.tickets.file(ID, BookPaths.SEALED, "{}").unreadable(ID, BookPaths.SEALED);

        var sealed = fixture.sealer().seal(fixture.job(false));

        assertThat(FixtureCauses.of(sealed)).isInstanceOf(HostError.Unreadable.class);
        assertThat(fixture.events).isEmpty();
        assertThat(fixture.written).isEmpty();
    }

    @Test
    void theStoreReadsAnUnreadableRecordAsAFailureNotAsAbsent() {
        var tickets = FakeTickets.empty().sealed(ID).unreadable(ID, BookPaths.SEALED);

        assertThat(BookStores.jsonStore(tickets).recorded(FakeTickets.id(ID)).isFailure()).isTrue();
        assertThat(BookStores.jsonStore(FakeTickets.empty().bare(ID)).recorded(FakeTickets.id(ID)).unwrap()).isFalse();
    }
}
