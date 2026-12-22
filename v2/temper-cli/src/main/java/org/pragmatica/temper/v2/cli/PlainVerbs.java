package org.pragmatica.temper.v2.cli;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.pragmatica.lang.Result;


/// The verbs that read or act on one controller route and print what it served: `show`, `queue`, `hosts`, `alarms`, `lane` and
/// `cancel`. MARKED GUESS: the human form is the controller's JSON body as served (S5 gives no table layout); `--json` is
/// accepted and changes nothing; `hosts --names` is not served (MARKED GUESS: nothing reads names yet, so a flag a verb does not name is usage, 30).
public sealed interface PlainVerbs {
    static Cli.Answer show(List<String> args, Env env) {
        return Flags.parse(args,
                           Set.of(),
                           Set.of("--json", "--brief"))
                    .flatMap(PlainVerbs::briefOrJson)
                    .flatMap(flags -> one(flags, "show needs a ticket id").map(id -> Map.entry(flags.has("--brief"),
                                                                                               id)))
                    .flatMap(shown -> Refusal.safeTicketId(shown.getValue())
                                             .flatMap(env.wire()::show)
                                             .flatMap(body -> shown.getKey()
                                                              ? env.codec()
                                                                   .brief(body)
                                                              : Result.success(body)))
                    .fold(Cli::failed, PlainVerbs::served);
    }

    /// `--brief` is the one-line form, `--json` the body as served: asking for both is a usage refusal (30).
    private static Result<Flags> briefOrJson(Flags flags) {
        return flags.has("--brief") && flags.has("--json")
               ? Refusal.usage("show: --brief and --json cannot be combined").result()
               : Result.success(flags);
    }

    static Cli.Answer queue(List<String> args, Env env) {
        return Flags.parse(args,
                           Set.of("--host"),
                           Set.of("--json"))
                    .flatMap(flags -> env.wire()
                                         .queue(flags.value("--host")))
                    .fold(Cli::failed, PlainVerbs::served);
    }

    static Cli.Answer hosts(List<String> args, Env env) {
        return Flags.parse(args,
                           Set.of(),
                           Set.of("--json"))
                    .flatMap(_ -> env.wire()
                                     .hosts())
                    .fold(Cli::failed, PlainVerbs::served);
    }

    static Cli.Answer alarms(List<String> args, Env env) {
        return Flags.parse(args,
                           Set.of(),
                           Set.of("--json"))
                    .flatMap(_ -> env.wire()
                                     .alarmsServed())
                    .fold(Cli::failed, PlainVerbs::served);
    }

    /// `lane L` lists the lane's tickets. `lane L --close` has no route on main (the controller serves no close): refused with
    /// 30 naming it (MARKED GUESS: the CTO decides whether a close route is wanted).
    static Cli.Answer lane(List<String> args, Env env) {
        return Flags.parse(args,
                           Set.of(),
                           Set.of("--close", "--json"))
                    .flatMap(flags -> flags.has("--close")
                                      ? Refusal.usage("lane --close: the controller has no close route").<String> result()
                                      : one(flags, "lane needs a lane name").flatMap(env.wire()::lane))
                    .fold(Cli::failed, PlainVerbs::served);
    }

    /// `cancel <id> --lane L`: the lane the cancel names travels with it (the route's lane compare, C-S3-CANCEL).
    static Cli.Answer cancel(List<String> args, Env env) {
        return Flags.parse(args,
                           Set.of("--lane"),
                           Set.of())
                    .flatMap(flags -> Result.all(one(flags, "cancel needs a ticket id").flatMap(Refusal::safeTicketId),
                                                 flags.value("--lane")
                                                      .toResult(Refusal.usage("cancel needs --lane <lane>")))
                                            .flatMap(env.wire()::cancel))
                    .fold(Cli::failed, PlainVerbs::served);
    }

    private static Result<String> one(Flags flags, String missing) {
        return flags.positional()
                    .size() == 1
               ? Result.success(flags.positional().getFirst())
               : Refusal.usage(missing).result();
    }

    private static Cli.Answer served(String body) {
        return Cli.Answer.answer(0,
                                 body.endsWith("\n")
                                 ? body
                                 : body + "\n",
                                 "");
    }

    record unused() implements PlainVerbs {}
}
