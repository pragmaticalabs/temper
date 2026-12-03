package org.pragmatica.temper.v2.agent.window;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Result.success;


/// The queue's standing dependency, the user unit `temper-docker.service`, as `systemctl` reports it: one run per property,
/// `show --property=<name> --value`, whose output is that property's value alone. There is no `KEY=value` text to take apart
/// (C-S2-PARSE: hand parsing is refused outside the grammar parser); the one figure, `NRestarts`, is read as a token.
public record DockerUnit(CommandRunner runner) {
    private static final String UNIT = "temper-docker.service";

    public DockerUnit(CommandRunner runner) {
        this.runner = runner;
        Components.nonNull(this);
    }

    public static DockerUnit dockerUnit(CommandRunner runner) {
        return new DockerUnit(runner);
    }

    /// The unit's cgroup as `systemctl` spells it, with a leading slash; empty for a unit that is not active.
    public Result<String> controlGroup() {
        return property("ControlGroup");
    }

    public Result<Long> restarts() {
        return property("NRestarts").flatMap(text -> HostText.number("NRestarts", text));
    }

    public Result<String> activeEnter() {
        return property("ActiveEnterTimestamp");
    }

    private Result<String> property(String name) {
        return runner.run(show(name))
                     .flatMap(output -> shown(show(name),
                                              output));
    }

    private static List<String> show(String name) {
        return List.of("systemctl", "--user", "show", UNIT, "--property=" + name, "--value");
    }

    private static Result<String> shown(List<String> command, CommandOutput output) {
        return output.exit() == 0
               ? success(output.output().strip())
               : HostError.NotRun.notRun(String.join(" ", command),
                                         "exit " + output.exit() + ": " + output.output().strip())
                                 .result();
    }
}
