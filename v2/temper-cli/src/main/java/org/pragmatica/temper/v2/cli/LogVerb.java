package org.pragmatica.temper.v2.cli;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.parse.Number;


/// `temper log <id> [--tail N]` (delta-log-laneclose 1.4): the log the controller serves for a ticket, printed as served. `--tail` is applied
/// here, never asked of the controller: the last `N` lines of the body, `0` printing nothing, a negative or non-numeric `N` a usage error (30).
/// A body with no final newline is printed without an invented one. A failure of the route ends on the code its own status table gives it
/// (`ControllerClient#log`) and prints no body.
///
/// `temper log <id> --failed` (#583) prints the reports of the test classes that failed, with the output of each class: a long build's log is cut to its
/// last 2 MiB, and what a failed class printed is mostly before that.
public sealed interface LogVerb {
    String FAILED = "--failed";

    /// The command that prints what the failed classes of ticket `id` left.
    static String failedCommand(String id) {
        return "temper log " + id + " " + FAILED;
    }

    static Cli.Answer run(List<String> args, Env env) {
        return Flags.parse(args,
                           Set.of("--tail"),
                           Set.of(FAILED))
                    .flatMap(flags -> flags.has(FAILED)
                                      ? failed(flags, env)
                                      : logged(flags, env))
                    .fold(Cli::failed, answer -> answer);
    }

    /// `--failed` reads the reports and not the log, so lines of the log's tail have no meaning beside it.
    private static Result<Cli.Answer> failed(Flags flags, Env env) {
        return flags.value("--tail")
                    .isPresent()
               ? Refusal.usage("log: --failed and --tail cannot be combined").result()
               : ticketId(flags).flatMap(env.wire()::reports)
                         .map(FailedReports::answer);
    }

    private static Result<Cli.Answer> logged(Flags flags, Env env) {
        return Result.all(ticketId(flags),
                          tail(flags))
                     .flatMap((id, tail) -> read(env, id, tail))
                     .map(LogVerb::answer);
    }

    private static Result<String> read(Env env, String id, Option<Integer> tail) {
        return env.wire()
                  .log(id)
                  .map(body -> tailed(body, tail));
    }

    private static Result<String> ticketId(Flags flags) {
        return flags.positional()
                    .size() == 1
               ? Result.success(flags.positional().getFirst())
               : Refusal.usage("log needs a ticket id").result();
    }

    private static Result<Option<Integer>> tail(Flags flags) {
        return flags.value("--tail")
                    .fold(() -> Result.success(Option.<Integer> none()),
                          raw -> lines(raw).map(Option::some));
    }

    private static Result<Integer> lines(String raw) {
        return Number.parseInt(raw)
                     .filter(Refusal.usage("--tail is a non-negative number of lines"),
                             count -> count >= 0)
                     .mapError(cause -> Refusal.usage("--tail " + raw + ": " + cause.message()));
    }

    private static String tailed(String body, Option<Integer> tail) {
        return tail.fold(() -> body, count -> lastLines(body, count));
    }

    /// The last `count` lines of `body`, each keeping its own line end (the pieces end after a `\n`, so a body without a final newline keeps none).
    private static String lastLines(String body, int count) {
        var pieces = body.split("(?<=\n)");

        return Arrays.stream(pieces)
                     .skip(Math.max(0, pieces.length - count))
                     .collect(Collectors.joining());
    }

    private static Cli.Answer answer(String text) {
        return Cli.Answer.answer(0, text, "");
    }

    record unused() implements LogVerb {}
}
