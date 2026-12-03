package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError;

import static org.pragmatica.lang.Result.success;


/// The drift reads' one way to run a command whose exit status is not itself the answer: it must exit 0.
sealed interface Commands {
    /// The trimmed output of a command that exited 0; any other exit is a failure naming the command and its output.
    static Result<String> succeeded(CommandRunner runner, List<String> argv) {
        return runner.run(argv)
                     .flatMap(result -> exited(argv, result));
    }

    private static Result<String> exited(List<String> argv, CommandOutput result) {
        return result.exit() == 0
               ? success(result.output().trim())
               : HostError.Malformed.malformed(String.join(" ", argv),
                                               "exit " + result.exit() + ": " + result.output().trim())
                                    .result();
    }

    record unused() implements Commands {}
}
