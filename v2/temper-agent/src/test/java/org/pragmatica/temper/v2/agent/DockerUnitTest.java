package org.pragmatica.temper.v2.agent;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.window.DockerUnit;

import static org.assertj.core.api.Assertions.assertThat;

/// The docker unit's properties, one `systemctl show --property=<name> --value` run each: a run that exits non-zero is a
/// failure naming the command and the exit, whatever it printed (a value-shaped output of a failed run is no value).
class DockerUnitTest {
    private static DockerUnit exiting(int exit, String output) {
        return DockerUnit.dockerUnit((CommandRunner) argv -> Result.success(CommandOutput.commandOutput(exit, output)));
    }

    @Test
    void aRunThatExitsNonZeroIsAFailureWhateverItPrinted() {
        var unit = exiting(1, "4");

        assertThat(unit.controlGroup().isFailure()).isTrue();
        assertThat(unit.restarts().isFailure()).isTrue();
        assertThat(unit.activeEnter().isFailure()).isTrue();
    }

    @Test
    void aFailedRunNamesTheCommandItWasAndTheExit() {
        var message = DeniedHost.message(exiting(3, "no bus").controlGroup());

        assertThat(message).contains("--property=ControlGroup", "temper-docker.service", "exit 3", "no bus");
    }

    @Test
    void aRunThatExitsZeroGivesTheValueWithoutItsLineEnd() {
        var unit = exiting(0, "  7\n");

        assertThat(unit.restarts().unwrap()).isEqualTo(7L);
        assertThat(unit.activeEnter().unwrap()).isEqualTo("7");
    }

    private static Result<CommandOutput> recorded(List<List<String>> calls, List<String> argv) {
        calls.add(argv);

        return Result.success(CommandOutput.commandOutput(0, "1\n"));
    }

    @Test
    void theRunIsTheOnePropertyValueForm() {
        var calls = new ArrayList<List<String>>();
        var unit = DockerUnit.dockerUnit((CommandRunner) argv -> recorded(calls, argv));

        unit.restarts().unwrap();
        assertThat(calls).containsExactly(List.of("systemctl", "--user", "show", "temper-docker.service", "--property=NRestarts", "--value"));
    }
}
