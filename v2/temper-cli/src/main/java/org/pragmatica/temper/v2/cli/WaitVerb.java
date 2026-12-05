package org.pragmatica.temper.v2.cli;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.parse.Number;
import org.pragmatica.temper.v2.cli.wait.WaitSpec;
import org.pragmatica.temper.v2.cli.wait.Waiter;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;


/// `temper wait <subject>... --deadline <min> --result <file> [--unreach N]` (§10.3): the arguments into a `WaitSpec`, the
/// engine run, the `WaitResult` left in the file, and the exit code the result carries. Only `ticket:<id>` subjects are served
/// (MARKED GUESS: `pr:` and `checks:` have no controller route on main, so they refuse with 30 and name the subject).
public sealed interface WaitVerb {
    String TICKET = "ticket:";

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
                    .flatMap(asked -> waited(asked, env))
                    .fold(Cli::failed, WaitVerb::answer);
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
               ? Refusal.usage("wait needs a subject: ticket:<id>").result()
               : Result.allOf(positional.stream().map(WaitVerb::ticketId));
    }

    private static Result<String> ticketId(String subject) {
        return subject.startsWith(TICKET) && subject.length() > TICKET.length()
               ? Result.success(subject.substring(TICKET.length()))
               : Refusal.usage("subject " + subject + ": only ticket:<id> is served").result();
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

    private static Cli.Answer answer(WaitResult result) {
        return Cli.Answer.answer(result.code(),
                                 "wait " + result.outcome() + " (exit " + result.code() + ")\n",
                                 "");
    }

    record unused() implements WaitVerb {}
}
