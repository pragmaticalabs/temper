package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.ExitFactsFile;
import org.pragmatica.temper.v2.agent.seam.UnitProperties;
import org.pragmatica.temper.v2.agent.unit.ExitFacts;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.agent.unit.UnitStatus;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;

import static org.assertj.core.api.Assertions.assertThat;

/// C-398c: the seal's stop collects the unit (`CollectMode=inactive`), so the exit the unit had is written, once and durably, BEFORE that stop (`exit-facts.json` beside `unit.json`), and a retry of a seal that died between the stop and its record
/// seals with that exit. The facts are the unit's only when their `InvocationID` is the one recorded at start; any other seals the ticket lost with `ExitFacts.FACTS_MISMATCH`.
class ExitFactsWriteAheadTest {
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);
    private static final String OTHER_INVOCATION = "ffffffffffffffffffffffffffffffff";

    private static UnitStatus.Loaded loadedOf(String show) {
        return (UnitStatus.Loaded) UnitStatus.unitStatus(UnitShowFixture.UNIT, UnitProperties.unitProperties(show).unwrap()).unwrap();
    }

    private static TicketRecord recordOf(SealFixture fixture) {
        return BookStores.MAPPER.readString(new String(fixture.written.getLast().bytes(), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
    }

    @Test
    void theFactsAreWrittenBeforeTheSealsStopAndHoldTheUnitsExit(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED);

        fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(fixture.events).containsOnlyOnce("facts-write");
        assertThat(fixture.events.indexOf("facts-write")).isLessThan(fixture.events.indexOf("settle-stop"));
        assertThat(fixture.exitFacts.held.get(SealFixture.TICKET.value())).isEqualTo(loadedOf(ENDED));
    }

    /// The failure input: the seal dies after its stop collected the unit and before the record is written. The retry finds the unit gone and seals with the persisted exit, not as lost.
    @Test
    void aSealKilledBetweenTheStopAndTheRecordIsRetriedWithThePersistedExitNotLost(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED).writeFails(Causes.cause("killed between the stop and the record").result());
        var job = fixture.job(false);

        assertThat(fixture.sealer().seal(job).isFailure()).isTrue();
        assertThat(fixture.events).contains("settle-stop");
        fixture.showing(UnitShowFixture.notFound()).writeSucceeds();
        fixture.sealer().seal(job).unwrap();

        assertThat(recordOf(fixture).exit()).as("the exit the unit had, not lost(unit-vanished)").isEqualTo(Exit.Exited.exited(0));
    }

    @Test
    void aUnitGoneWithNoFactsIsStillSealedLostAsBefore(@TempDir Path root) {
        var fixture = SealFixture.of(root, UnitShowFixture.notFound());

        fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(recordOf(fixture).exit()).isInstanceOf(Exit.Lost.class);
        assertThat(fixture.exitFacts.held).isEmpty();
    }

    @Test
    void factsOfAnotherInvocationSealTheTicketLostWithTheMismatchCauseNeverBorrowed(@TempDir Path root) {
        var fixture = SealFixture.of(root, UnitShowFixture.notFound());

        fixture.exitFacts.held.put(SealFixture.TICKET.value(), loadedOf(ENDED.replace(StopFixture.INVOCATION, OTHER_INVOCATION)));
        fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(recordOf(fixture).exit()).as("not the borrowed exited(0)").isInstanceOf(Exit.Lost.class);
        assertThat(new String(fixture.written.getLast().bytes(), StandardCharsets.UTF_8)).contains(ExitFacts.FACTS_MISMATCH);
    }

    @Test
    void factsOfAnotherInvocationLeftBesideALiveParkedUnitSealItLostToo(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED);

        fixture.exitFacts.held.put(SealFixture.TICKET.value(), loadedOf(ENDED.replace(StopFixture.INVOCATION, OTHER_INVOCATION)));
        fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(recordOf(fixture).exit()).isInstanceOf(Exit.Lost.class);
        assertThat(new String(fixture.written.getLast().bytes(), StandardCharsets.UTF_8)).contains(ExitFacts.FACTS_MISMATCH);
    }

    @Test
    void aStillRunningUnitWritesNoFacts(@TempDir Path root) {
        var fixture = SealFixture.of(root, UnitShowFixture.running());

        assertThat(fixture.sealer().seal(fixture.job(false)).isFailure()).isTrue();
        assertThat(fixture.exitFacts.held).isEmpty();
    }

    @Test
    void aUnitThatAlreadyFailedWritesNoFactsItsOwnStateIsTheFact(@TempDir Path root) {
        var fixture = SealFixture.of(root, UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 1));

        fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(fixture.exitFacts.held).isEmpty();
    }

    /// The file is the writer's own: atomic, durable, once. A second write is refused and the first stays; a read gives back what was written, and a ticket without the file is proven absent.
    @Test
    void theFileIsWrittenOnceAndReadBackWhole(@TempDir Path tickets) throws Exception {
        java.nio.file.Files.createDirectories(tickets.resolve(SealFixture.TICKET.value()));
        var file = ExitFactsFile.exitFactsFile(tickets);
        var facts = loadedOf(ENDED);

        assertThat(file.find(SealFixture.TICKET).unwrap().isPresent()).isFalse();
        file.record(SealFixture.TICKET, facts).unwrap();

        assertThat(file.find(SealFixture.TICKET).unwrap().unwrap()).isEqualTo(facts);
        Cause second = file.record(SealFixture.TICKET, loadedOf(ENDED.replace(StopFixture.INVOCATION, OTHER_INVOCATION))).fold(cause -> cause, done -> Causes.cause("written twice"));

        assertThat(second).isInstanceOf(UnitError.AlreadyRecorded.class);
        assertThat(file.find(SealFixture.TICKET).unwrap().unwrap()).isEqualTo(facts);
        assertThat(java.nio.file.Files.list(tickets.resolve(SealFixture.TICKET.value())).map(path -> path.getFileName().toString()).toList()).containsExactly("exit-facts.json");
    }
}
