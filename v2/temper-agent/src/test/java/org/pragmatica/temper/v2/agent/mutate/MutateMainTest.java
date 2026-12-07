package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.mutate.MutateDriverFixtures.mutant;

/// L2 (C-V209-ACCEPT): the failure input "a red control" through the process's own entry: the exit is control-red's code and the
/// record holds zero kill verdicts (no row was sealed).
class MutateMainTest {
    private final MutateDriverFixtures world = new MutateDriverFixtures();

    @Test
    void aRedControl_exitsWithControlRedsOwnCode_andSealsNoRow() {
        world.ends.put("control", MutateDriverFixtures.red());

        var code = MutateMain.run(List.of(mutant("m1")), List.of("mvn", "verify"), "", world.driver());

        assertThat(code).isEqualTo(ExitCodes.exitCode(WaitOutcome.CONTROL_RED)).isEqualTo(16);
        assertThat(world.sealed()).isEmpty();
        assertThat(world.sealed().stream().filter(row -> row.outcome().carriesVerdict())).isEmpty();
    }

    @Test
    void aGreenControlWithAKilledMutant_exitsZero() {
        world.ends.put("m1", MutateDriverFixtures.killed());

        assertThat(MutateMain.run(List.of(mutant("m1")), List.of("mvn"), "", world.driver())).isZero();
    }

    @Test
    void aJobWithNoMutants_exitsUsage_andBuildsNothing() {
        assertThat(MutateMain.run(List.of(), List.of("mvn"), "", world.driver())).isEqualTo(ExitCodes.USAGE);
        assertThat(world.log).isEmpty();
    }

    @Test
    void aFailedRestore_exitsWithTheLostCode_notZero() {
        world.failRestore = true;

        assertThat(MutateMain.run(List.of(mutant("m1")), List.of("mvn"), "", world.driver())).isEqualTo(ExitCodes.exitCode(WaitOutcome.LOST));
    }
}
