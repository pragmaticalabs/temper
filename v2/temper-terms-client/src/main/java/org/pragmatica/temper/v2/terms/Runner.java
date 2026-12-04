package org.pragmatica.temper.v2.terms;

import java.lang.ProcessBuilder.Redirect;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;


/// The process seam: runs the program once with the given arguments. `TermsClient.installed()` passes `process`; a test
/// passes it too, with a fake executable path that follows the CLI contract (no fake is ever linked into production).
@FunctionalInterface
interface Runner {
    Result<Completed> run(Path program, List<String> arguments);

    /// The process seam with an injectable bound. [RED stub: the bound is not applied yet.]
    static Runner bounded(Duration bound) {
        return Runner::process;
    }

    /// Starts the program, reads its whole standard output, and waits for its exit. Standard error is discarded: the exit
    /// code names the refusal (82, 83), and an unread pipe could block the program.
    static Result<Completed> process(Path program, List<String> arguments) {
        var command = String.join(" ", arguments);

        return start(program, arguments, command).flatMap(process -> finish(process, command));
    }

    private static Result<Process> start(Path program, List<String> arguments, String command) {
        return Result.lift(notRun(command),
                           () -> new ProcessBuilder(commandLine(program, arguments)).redirectError(Redirect.DISCARD)
                                                                                    .start());
    }

    private static Result<Completed> finish(Process process, String command) {
        return Result.lift(notRun(command),
                           () -> new String(process.getInputStream().readAllBytes(),
                                            StandardCharsets.UTF_8))
                     .flatMap(output -> awaited(process, command, output));
    }

    private static Result<Completed> awaited(Process process, String command, String output) {
        return Result.lift1(notRun(command), Process::waitFor, process).map(exitCode -> Completed.completed(command,
                                                                                                            exitCode,
                                                                                                            output));
    }

    private static List<String> commandLine(Path program, List<String> arguments) {
        return Stream.concat(Stream.of(program.toString()),
                             arguments.stream())
                     .toList();
    }

    private static Fn1<Cause, Throwable> notRun(String command) {
        return thrown -> TermsError.NotRun.notRun(command, Causes.fromThrowable(thrown));
    }
}
