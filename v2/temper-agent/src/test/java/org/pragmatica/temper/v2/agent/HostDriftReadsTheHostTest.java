package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.DockerRoot;
import org.pragmatica.temper.v2.agent.adapter.HostDrift;
import org.pragmatica.temper.v2.agent.drift.DriftTerms;

import static org.assertj.core.api.Assertions.assertThat;

/// The production drift source (`HostDrift`) is `Drift.read` over the host, compared with the terms read now: a clean host agrees, a
/// slice whose `memory.max` is not the terms' is a difference, and terms that cannot be read fail the read (never a quiet guard).
class HostDriftReadsTheHostTest {
    private static HostDrift source(DriftFixture fixture, Result<DriftTerms> terms) {
        return HostDrift.hostDrift(fixture.host.files(), fixture.tree(), fixture.commands, () -> terms);
    }

    @Test
    void aCleanHost_agreesWithTheTermsItIsReadAgainst(@TempDir Path dir) {
        var reading = source(DriftFixture.clean(dir), Result.success(DriftFixture.terms())).read().unwrap();

        assertThat(reading.differences()).isEmpty();
        assertThat(reading.foreign()).isEmpty();
    }

    @Test
    void aSliceThatIsNotAtTheTerms_isADifference(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir).memoryMax("system.slice", DriftFixture.S + 1);

        var reading = source(fixture, Result.success(DriftFixture.terms())).read().unwrap();

        assertThat(reading.headroomZero()).isTrue();
    }

    @Test
    void termsThatCannotBeRead_failTheRead(@TempDir Path dir) {
        var failing = source(DriftFixture.clean(dir), Causes.cause("the terms file is absent").result());

        assertThat(failing.read().isFailure()).isTrue();
    }

    @Test
    void aDaemonOnTheAgentsPackedDockerRoot_isNotADifference(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.DOCKER_ROOT, 0, DockerRoot.PATH + "\n");
        assertThat(source(fixture, Result.success(DriftFixture.terms())).read().unwrap().headroomZero()).isFalse();
    }

    @Test
    void aDaemonOnAnyOtherRoot_isADifference_soHostDriftComparesAgainstDockerRootPath(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.DOCKER_ROOT, 0, DockerRoot.PATH + "-old\n");
        assertThat(source(fixture, Result.success(DriftFixture.terms())).read().unwrap().headroomZero()).isTrue();
    }
}
