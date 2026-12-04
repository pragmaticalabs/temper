package org.pragmatica.temper.v2.agent.seam;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Result.success;


/// What a finished command left: its exit status and its standard output (standard error is merged into it).
public record CommandOutput(int exit, String output) {
    public CommandOutput(int exit, String output) {
        this.exit = exit;
        this.output = output;
        Components.nonNull(this);
    }

    public static CommandOutput commandOutput(int exit, String output) {
        return new CommandOutput(exit, output);
    }

    /// The output of a command that exited 0; any other exit is a failure that names the command, never an output to read.
    public Result<String> stdout(List<String> command) {
        return exit == 0
               ? success(output)
               : HostError.NotRun.notRun(String.join(" ", command),
                                         "exit " + exit + ": " + output.strip())
                                 .result();
    }
}
