package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// What a seal puts in the record from the unit: the exit the exit table gives, `rc` only for an exited unit, the unit's own start
/// and end (never the agent's clock: a unit that ended while the agent was down still reports its own end), the window the end
/// read closes, and the job book's fields. The record assembly's fields stay at the type's empty values.
class RecordFromUnitFactsTest {
    private static final UtcInstant STARTED = UtcInstant.fromWire("2026-12-04T20:44:59Z");
    private static final UtcInstant ENDED = UtcInstant.fromWire("2026-12-04T20:49:30Z");

    private static TicketRecord sealed(Path root, String show, boolean cancelRequested) {
        var fixture = SealFixture.of(root, show);

        fixture.sealer().seal(fixture.job(cancelRequested)).unwrap();

        return BookStores.MAPPER.readString(new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
    }

    @Test
    void anExitedUnitCarriesItsReturnCodeAndItsOwnTimes(@TempDir Path root) {
        var record = sealed(root, UnitShowFixture.ended("exit-code", "exited", 3), false);

        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(3));
        assertThat(record.rc()).isEqualTo(Option.some(3));
        assertThat(record.startedAt()).isEqualTo(Option.some(STARTED));
        assertThat(record.endedAt()).isEqualTo(Option.some(ENDED));
    }

    @Test
    void theEndIsTheUnitsOwnNotTheAgentsClock(@TempDir Path root) {
        var record = sealed(root, UnitShowFixture.ended("success", "exited", 0), false);

        assertThat(record.endedAt().unwrap().value()).isNotEqualTo(WindowFixture.START);
        assertThat(record.endedAt()).isEqualTo(Option.some(ENDED));
    }

    @Test
    void aStoppedUnitHasNoReturnCode(@TempDir Path root) {
        var record = sealed(root, UnitShowFixture.ended("success", "killed", 9), true);

        assertThat(record.exit()).isEqualTo(Exit.Stopped.stopped("SIGKILL").unwrap());
        assertThat(record.rc()).isEqualTo(Option.none());
        assertThat(record.cancelRequested()).isTrue();
    }

    @Test
    void anOomKillAndATimeoutKeepTheirExitAndHaveNoReturnCode(@TempDir Path root) {
        assertThat(sealed(root, UnitShowFixture.ended("oom-kill", "killed", 9), false).exit()).isEqualTo(Exit.Oom.oom());
        assertThat(sealed(root.resolve("t"), UnitShowFixture.ended("timeout", "killed", 15), false).exit()).isEqualTo(Exit.Timeout.timeout());
    }

    @Test
    void theWindowIsTheOneTheEndReadCloses(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("quiet"));
        var quiet = sealed(root.resolve("quiet"), UnitShowFixture.ended("success", "exited", 0), false);
        var fixture = SealFixture.of(root, UnitShowFixture.ended("exit-code", "exited", 1)).ownKilled();
        fixture.sealer().seal(fixture.job(false)).unwrap();
        var own = BookStores.MAPPER.readString(new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8), TicketRecord.class).unwrap();

        assertThat(quiet.window()).isEqualTo(WindowKills.NONE);
        assertThat(own.window()).isEqualTo(WindowKills.OWN);
    }

    @Test
    void theJobBooksFieldsAreCarriedAndTheFindingsAreTheSources(@TempDir Path root) {
        var record = sealed(root, UnitShowFixture.ended("success", "exited", 0), false);

        assertThat(record.id()).isEqualTo(SealFixture.TICKET);
        assertThat(record.host()).isEqualTo("cloudbb-9");
        assertThat(record.epoch()).isEqualTo(7);
        assertThat(record.agentVersion()).isEqualTo("v2-test");
        assertThat(record.submittedAt()).isEqualTo(SealFixture.SUBMITTED);
        assertThat(record.counts()).isEqualTo(SealFixture.FINDINGS.counts());
        assertThat(record.summary()).isEqualTo(SealFixture.FINDINGS.summary());
        assertThat(record.manifest()).isEqualTo(SealFixture.FINDINGS.manifest());
    }

    @Test
    void aVanishedUnitSealsLostWithAQuietWindow(@TempDir Path root) {
        var record = sealed(root, UnitShowFixture.notFound(), false);

        assertThat(record.exit()).isEqualTo(Exit.Lost.lost(LostReason.UNIT_VANISHED));
        assertThat(record.startedAt()).isEqualTo(Option.none());
        assertThat(record.endedAt()).isEqualTo(Option.none());
        assertThat(record.window()).isEqualTo(WindowKills.NONE);
    }
}
