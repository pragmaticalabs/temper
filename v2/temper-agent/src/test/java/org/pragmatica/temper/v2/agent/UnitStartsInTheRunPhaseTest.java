package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;

import org.pragmatica.temper.v2.agent.book.BookPaths;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// C-S4H-WIRING item 3, through the production wiring (`AgentMain`, `UnitArgv`): the agent prepares the workspace in Java and the unit runs ONLY `job.sh --phase run`, which
/// carries the mvn runs and the final status. The arguments of that phase are the ticket's own: its workspace, its out directory, the
/// head and the mirror, the forced Maven repository, the repeat count and, after `--`, the Maven arguments of its spec. A bundle source passes `--bundle`; a sha source
/// passes none. A job has no gate (CTO 2026-12-12), so no ticket passes a gate flag.
class UnitStartsInTheRunPhaseTest {
    private static final int SECONDS = 10;

    private static final String SHA = BookFixture.offer(StartPathFixture.ID.value(),
                                                        ProductionWiringFixture.B)
                                                 .spec()
                                                 .sha();

    private static final String ID = StartPathFixture.ID.value();

    private static String started(StartPathFixture path, ProductionWiringFixture wiring, Path quiet) throws Exception {
        var loop = path.loop(wiring, quiet, new ArrayList<>());

        assertThat(StartPathFixture.pollsUntil(loop,
                                               () -> wiring.has(StartPathFixture.ID, BookPaths.UNIT),
                                               SECONDS)).as("the unit starts")
                  .isTrue();
        assertThat(path.started).as("systemd-run").hasSize(1);

        return path.started.getFirst();
    }

    @Test
    void aBundleSource_startsTheRunPhase_withTheBundle(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root)) {
            var wiring = path.wiring(state);

            wiring.grantedFrom(StartPathFixture.ID, StartPathFixture.SOURCE);
            var line = started(path, wiring, quiet);

            assertThat(line).as("the phase").contains("--phase run");
            assertThat(path.root().resolve("state/jobs/" + ID + "/tmp")).as("the job's own temp dir, made before the unit starts (#471)").isDirectory();
            assertThat(line).as("the temp dir the unit is told").contains("--setenv=TMPDIR=/state/jobs/" + ID + "/tmp");
            assertThat(line).as("the workspace").contains("--ws /state/ws/" + ID);
            assertThat(line).as("the out directory, outside the workspace").contains("--out /state/out/" + ID);
            assertThat(line).as("the head").contains("--sha " + SHA);
            assertThat(line).as("the mirror").contains("--mirror /state/mirror/pragmaticalabs/temper.git");
            assertThat(line).as("the forced repository")
                      .contains("--maven-args -Dmaven.repo.local=/state/ws/" + ID + "/.m2-local");
            assertThat(line).as("the bundle").contains("--bundle " + StartPathFixture.SOURCE);
            assertThat(line).as("the runs").contains("--runs 1");
            assertThat(line).as("a job has no gate").doesNotContain("gate");
            assertThat(line).as("the Maven arguments of the spec follow --").endsWith(" -- verify");
        }
    }

    @Test
    void aShaSource_startsTheRunPhase_withNoBundle(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root)) {
            var wiring = path.wiring(state);

            wiring.grantedFromSha(StartPathFixture.ID);
            var line = started(path, wiring, quiet);

            assertThat(line).as("the phase").contains("--phase run");
            assertThat(line).as("a sha source: no bundle").doesNotContain("--bundle");
            assertThat(line).as("the Maven arguments of the spec follow --").endsWith(" -- verify");
        }
    }

    @Test
    void theRunPhase_carriesTheEffectivePomStep_soTheUnitProducesIt(@TempDir Path root,
                                                                    @TempDir Path state,
                                                                    @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root)) {
            var wiring = path.wiring(state);

            wiring.grantedFrom(StartPathFixture.ID, StartPathFixture.SOURCE);
            var line = started(path, wiring, quiet);
            var ws = "/state/ws/" + ID;

            assertThat(line).as("the effective-POM step, as tokens of the unit's mvn call, before the Maven arguments of the spec")
                      .contains("--pom-arg -B --pom-arg org.apache.maven.plugins:maven-help-plugin:3.5.1:effective-pom --pom-arg -Doutput=" + ws
                               + "/.home/.temper/effective-pom-" + ID
                               + ".xml --pom-arg -Dmaven.repo.local=" + ws
                               + "/.m2-local --pom-arg -Dmaven.repo.local.tail=/srv/temper/m2-seed-terra -- verify");
        }
    }
}
