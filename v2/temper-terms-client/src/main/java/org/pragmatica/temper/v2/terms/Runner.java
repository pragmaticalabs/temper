package org.pragmatica.temper.v2.terms;

import java.lang.ProcessBuilder.Redirect;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;

import static org.pragmatica.lang.Result.success;


/// The process seam: runs the program once with the given arguments. `TermsClient.installed()` passes `process`; a test
/// passes `bounded(..)` with a fake executable path that follows the CLI contract (no fake is ever linked into production).
@FunctionalInterface
interface Runner {
    /// C-T1-BOUND: how long one run may take before it is killed and the call fails `TimedOut`. A marked guess, not a
    /// measurement: the program reads one small file and /proc/meminfo, so a healthy run takes milliseconds; 10 s is far above
    /// that and still short enough for a caller that waits on the call (a stuck program reads as Unreadable, H = 0).
    Duration PROCESS_BOUND = Duration.ofSeconds(10);
    Result<Completed> run(Path program, List<String> arguments);

    /// The process seam with the bound of the call injected (the test's way to avoid waiting `PROCESS_BOUND`).
    static Runner bounded(Duration bound) {
        return (program, arguments) -> process(program, arguments, bound);
    }

    /// `bounded(PROCESS_BOUND)`.
    static Result<Completed> process(Path program, List<String> arguments) {
        return process(program, arguments, PROCESS_BOUND);
    }

    /// Starts the program and waits at most `bound` for its exit: past it, the program and its descendants are killed and the
    /// call fails `TimedOut`. A program that exited has its whole standard output read; the bound covers the program's run,
    /// not a read that a descendant holding standard output open could block (the program spawns none). Standard error is
    /// discarded: the exit code names the refusal (82, 83), and an unread pipe could block the program.
    private static Result<Completed> process(Path program, List<String> arguments, Duration bound) {
        var command = String.join(" ", arguments);

        return start(program, arguments, command).flatMap(process -> finish(process, command, bound));
    }

    private static Result<Process> start(Path program, List<String> arguments, String command) {
        return Result.lift(notRun(command),
                           () -> new ProcessBuilder(commandLine(program, arguments)).redirectError(Redirect.DISCARD)
                                                                                    .start());
    }

    private static Result<Completed> finish(Process process, String command, Duration bound) {
        return exited(process, command, bound).flatMap(done -> collected(done, command));
    }

    private static Result<Process> exited(Process process, String command, Duration bound) {
        return Result.lift1(notRun(command),
                            running -> running.waitFor(bound.toMillis(),
                                                       TimeUnit.MILLISECONDS),
                            process)
                     .flatMap(finished -> verdict(finished, process, command, bound));
    }

    private static Result<Process> verdict(boolean finished, Process process, String command, Duration bound) {
        return finished
               ? success(process)
               : expired(process, command, bound);
    }

    private static Result<Process> expired(Process process, String command, Duration bound) {
        return Result.lift1(notRun(command), Process::waitFor, destroyed(process)).flatMap(exitCode -> TermsError.TimedOut.timedOut(command,
                                                                                                                                    bound.toMillis())
                                                                                                                          .result());
    }

    /// Kills the program's descendants, then the program: nothing is left running once the caller has waited for it.
    private static Process destroyed(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();

        return process;
    }

    private static Result<Completed> collected(Process process, String command) {
        return Result.lift(notRun(command),
                           () -> new String(process.getInputStream().readAllBytes(),
                                            StandardCharsets.UTF_8))
                     .map(output -> Completed.completed(command,
                                                        process.exitValue(),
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
