package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostText;

import static org.pragmatica.lang.Result.success;


/// The drift reads' one way to run a command whose exit status is not itself the answer: it must exit 0.
sealed interface Commands {
    /// The trimmed output of a command that exited 0; any other exit is a failure naming the command and its output.
    static Result<String> succeeded(CommandRunner runner, List<String> argv) {
        return runner.run(argv)
                     .flatMap(result -> exited(argv, result));
    }

    /// The number a command prints: it must exit 0, and what it prints is one number. A command's output is not a host file, so the
    /// number is read here, in a class that holds no host file handle (`HostReadGateTest`, TOKEN).
    static Result<Long> number(CommandRunner runner, String what, List<String> argv) {
        return succeeded(runner, argv).flatMap(text -> HostText.number(what, text));
    }

    /// Like `number`, for a signed property (`OOMScoreAdjust`): a negative number is its value, not an unreadable figure.
    static Result<Long> signed(CommandRunner runner, String what, List<String> argv) {
        return succeeded(runner, argv).flatMap(text -> HostText.signed(what, text));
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
