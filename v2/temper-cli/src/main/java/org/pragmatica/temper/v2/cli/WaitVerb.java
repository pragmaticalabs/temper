package org.pragmatica.temper.v2.cli;

import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.parse.Number;
import org.pragmatica.temper.v2.cli.wait.WaitSpec;
import org.pragmatica.temper.v2.cli.wait.Waiter;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;
import org.pragmatica.temper.v2.protocol.wait.WaitEnd;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;
import org.pragmatica.temper.v2.protocol.wait.WaitSubject;


/// `temper wait <subject>... --deadline <min> --result <file> [--unreach N]` (§10.3): the arguments into a `WaitSpec`, the
/// engine run, the `WaitResult` left in the file, and the exit code the result carries. Only tickets are served, named
/// `<id>` or `ticket:<id>`
/// (MARKED GUESS: `pr:` and `checks:` have no controller route on main, so they refuse with 30 and name the subject).
public sealed interface WaitVerb {
    String TICKET = "ticket:";
    String RIGHT_FORM = "temper wait <id>... --deadline <min> --result <file> [--unreach N]";
    /// Advice for a caller whose context expires during a long blocking call. Help only: `--deadline` is not capped.
    String SUBAGENTS = "subagents: --deadline <= 4, re-issue on DEADLINE";

    /// The parsed arguments: the ticket ids, the file the result goes to, and the spec the engine runs on.
    record Asked(WaitSpec spec, String resultPath) {
        public static Asked asked(WaitSpec spec, String resultPath) {
            return new Asked(spec, resultPath);
        }
    }

    static Cli.Answer run(List<String> args, Env env) {
        return Flags.parse(args,
                           Set.of("--deadline", "--result", "--unreach"),
                           Set.of())
                    .flatMap(WaitVerb::asked)
                    .mapError(WaitVerb::wrongCall)
                    .fold(cause -> refused(args,
                                           cause,
                                           env.results(),
                                           env.clock()),
                          asked -> waited(asked, env).fold(Cli::failed, WaitVerb::answer));
    }

    /// A `wait` refused before the engine ran (no environment, an argument error): the exit is the refusal's own, and when
    /// `--result` was given the file holds the refusal too (30 usage, 31 auth; no subjects, none was read). A file that cannot be
    /// written keeps the refusal's code and is named on stderr.
    static Cli.Answer refused(List<String> args, Cause cause, ResultSink results, InstantSource clock) {
        var answer = Cli.failed(cause);

        return resultPath(args).fold(() -> answer, path -> left(answer, path, results, clock));
    }

    /// Only for a refusal, when `Flags.parse` yielded no `Flags` to read the path from: the LAST `--result`, so a repeated flag (which
    /// `Flags` refuses) leaves its refusal where a last-wins reader would have looked. A parsed run reads the path from `Flags` alone.
    private static Option<String> resultPath(List<String> args) {
        var flag = args.lastIndexOf("--result");

        return flag >= 0 && flag + 1 < args.size()
               ? Option.some(args.get(flag + 1))
               : Option.none();
    }

    private static Cli.Answer left(Cli.Answer answer, String path, ResultSink results, InstantSource clock) {
        return refusal(answer.code(),
                       clock).flatMap(result -> results.write(path, result))
                      .fold(cause -> unwritten(answer, cause),
                            _ -> answer);
    }

    private static Result<WaitResult> refusal(int code, InstantSource clock) {
        return UtcInstant.utcInstant(clock.instant()).flatMap(at -> WaitResult.waitResult(code == ExitCodes.AUTH
                                                                                          ? WaitEnd.AUTH
                                                                                          : WaitEnd.USAGE,
                                                                                          List.of(),
                                                                                          List.of(),
                                                                                          at,
                                                                                          at));
    }

    private static Cli.Answer unwritten(Cli.Answer answer, Cause cause) {
        return Cli.Answer.answer(answer.code(),
                                 answer.out(),
                                 answer.err() + "result file not written: " + cause.message() + "\n");
    }

    /// One line: a wrong call is not a wait that ran out, so a caller must not repeat it.
    private static Cause wrongCall(Cause cause) {
        var reasons = Refusal.together(cause).message().replace("\n", "; ");

        return Refusal.usage("this wait call is wrong (" + reasons
                            + "); waiting again will not help. Right form: " + RIGHT_FORM
                            + " (" + SUBAGENTS
                            + ")");
    }

    private static Result<Asked> asked(Flags flags) {
        return Result.all(subjects(flags.positional()),
                          flags.value("--deadline")
                               .toResult(Refusal.usage("wait needs --deadline <min>"))
                               .flatMap(WaitVerb::minutes),
                          flags.value("--result").toResult(Refusal.usage("wait needs --result <file>")),
                          unreach(flags))
                     .map((ids, deadline, path, limit) -> Asked.asked(WaitSpec.waitSpec(ids, deadline, limit),
                                                                      path));
    }

    private static Result<List<String>> subjects(List<String> positional) {
        return positional.isEmpty()
               ? Refusal.usage("wait needs a ticket id").result()
               : Result.allOf(positional.stream().map(WaitVerb::ticketId));
    }

    private static Result<String> ticketId(String subject) {
        var id = subject.startsWith(TICKET)
                 ? subject.substring(TICKET.length())
                 : subject;

        return id.isEmpty() || id.contains(":")
               ? Refusal.usage("subject " + subject + ": only tickets are served").result()
               : Refusal.safeTicketId(id);
    }

    private static Result<Duration> minutes(String raw) {
        return Number.parseInt(raw)
                     .filter(Refusal.usage("--deadline is a positive number of minutes"),
                             minutes -> minutes > 0)
                     .map(Duration::ofMinutes)
                     .mapError(cause -> Refusal.usage("--deadline " + raw + ": " + cause.message()));
    }

    private static Result<Integer> unreach(Flags flags) {
        return flags.value("--unreach")
                    .fold(() -> Result.success(WaitSpec.DEFAULT_UNREACH),
                          raw -> Number.parseInt(raw).filter(Refusal.usage("--unreach is a positive count"),
                                                             limit -> limit > 0));
    }

    private static Result<WaitResult> waited(Asked asked, Env env) {
        return Waiter.run(asked.spec(),
                          env.clock(),
                          env.sleeper(),
                          env.parents(),
                          env.reads())
                     .flatMap(result -> env.results()
                                           .write(asked.resultPath(),
                                                  result)
                                           .map(_ -> result));
    }

    /// The wait of a submit with `--wait`: the same engine on the ticket just made, and no result file.
    static Cli.Answer follow(String ticketId, Duration deadline, Env env) {
        return Waiter.run(WaitSpec.waitSpec(List.of(ticketId),
                                            deadline,
                                            WaitSpec.DEFAULT_UNREACH),
                          env.clock(),
                          env.sleeper(),
                          env.parents(),
                          env.reads())
                     .fold(Cli::failed, WaitVerb::answer);
    }

    private static Cli.Answer answer(WaitResult result) {
        return Cli.Answer.answer(result.code(),
                                 "wait " + result.outcome()
                                + " (exit " + result.code()
                                + ")\n" + rebooked(result) + failed(result) + unreadable(result),
                                 "");
    }

    /// One line per subject that was re-booked (#538): the asked ticket and the re-book whose seal the wait read.
    private static String rebooked(WaitResult result) {
        return result.subjects()
                     .stream()
                     .flatMap(subject -> subject.rebookedAs()
                                                .map(id -> subject.subject() + " re-booked as " + id + "\n")
                                                .stream())
                     .collect(Collectors.joining());
    }

    /// #583: one line per subject whose tests failed, naming the command that prints their output; a re-booked one is read under its re-book's id.
    private static String failed(WaitResult result) {
        return result.subjects()
                     .stream()
                     .filter(WaitVerb::testsFailed)
                     .map(subject -> subject.subject()
                                    + " failed tests: " + LogVerb.failedCommand(subject.rebookedAs()
                                                                                       .or(subject.subject()
                                                                                                  .substring(TICKET.length())))
                                    + "\n")
                     .collect(Collectors.joining());
    }

    private static boolean testsFailed(WaitSubject subject) {
        return subject.verdict()
                      .filter(verdict -> verdict instanceof Verdict.Failed(var kind) && kind == FailureKind.TESTS)
                      .isPresent();
    }

    private static String unreadable(WaitResult result) {
        return Waiter.unreadableLines(result.subjects())
                     .stream()
                     .map(line -> line + "\n")
                     .collect(Collectors.joining());
    }

    record unused() implements WaitVerb {}
}
