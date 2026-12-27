package org.pragmatica.temper.v2.cli;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// The verbs that read or act on one controller route and print what it served: `show`, `queue`, `hosts`, `alarms`, `lane` and
/// `cancel`. MARKED GUESS: the human form is the controller's JSON body as served (S5 gives no table layout); `--json` is
/// accepted and changes nothing; `hosts --names` is not served (MARKED GUESS: nothing reads names yet, so a flag a verb does not name is usage, 30).
public sealed interface PlainVerbs {
    int SEALED_KEPT = 20;
    Duration SEALED_WINDOW = Duration.ofHours(24);
    List<String> LIVE_STATES = List.of("WAITING", "OFFERED", "RUNNING");
    /// The states of a finished ticket. `SEALED` is read first: a row that moves to `INGESTED` between the two reads is then seen in one of them.
    List<String> SEALED_STATES = List.of("SEALED", "INGESTED");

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

    /// `queue` (#504). Default: every live ticket (WAITING, OFFERED, RUNNING) plus the newest `SEALED_KEPT` sealed or ingested ones of the last
    /// `SEALED_WINDOW`; what the cap left out is told on stderr, stdout stays one JSON array. `--all`, `--state` and `--since` ask
    /// the route as asked and print its body unbounded (`--all`: the old full listing). The route filters one state at a time, so
    /// the default is five reads, filtered on the controller; `--limit`-style paging is not served (MARKED GUESS: 20 sealed rows
    /// in the last 24 h are enough to see recent verdicts; the issue's "about 20" is the only figure given).
    static Cli.Answer queue(List<String> args, Env env) {
        return Flags.parse(args,
                           Set.of("--host", "--state", "--since"),
                           Set.of("--json", "--all"))
                    .flatMap(flags -> flags.has("--all") || flags.value("--state")
                                                                 .isPresent() || flags.value("--since")
                                                                                      .isPresent()
                                      ? env.wire()
                                           .queue(flags.value("--host"),
                                                  flags.value("--state"),
                                                  flags.value("--since"))
                                           .map(body -> Bounded.bounded(body, 0))
                                      : bounded(flags.value("--host"),
                                                env))
                    .fold(Cli::failed, PlainVerbs::servedBounded);
    }

    private static Result<Bounded> bounded(Option<String> host, Env env) {
        var since = env.clock().instant().minus(SEALED_WINDOW).truncatedTo(ChronoUnit.SECONDS).toString();

        return reads(host, env.wire(), LIVE_STATES, Option.none()).flatMap(live -> sealedOnTop(live, host, since, env));
    }

    private static Result<Bounded> sealedOnTop(List<String> live, Option<String> host, String since, Env env) {
        return reads(host, env.wire(), SEALED_STATES, Option.some(since)).flatMap(sealed -> env.codec()
                                                                                               .bounded(live,
                                                                                                        sealed,
                                                                                                        SEALED_KEPT));
    }

    /// One read per state, in order, the first failure ends it (an auth or reach failure keeps its own exit code, which a composite of them all would lose).
    private static Result<List<String>> reads(Option<String> host,
                                              Wire wire,
                                              List<String> states,
                                              Option<String> since) {
        return states.isEmpty()
               ? Result.success(List.of())
               : wire.queue(host,
                            Option.some(states.getFirst()),
                            since)
                     .flatMap(body -> readsAfter(body,
                                                 host,
                                                 wire,
                                                 states.subList(1,
                                                                states.size()),
                                                 since));
    }

    private static Result<List<String>> readsAfter(String body,
                                                   Option<String> host,
                                                   Wire wire,
                                                   List<String> rest,
                                                   Option<String> since) {
        return reads(host, wire, rest, since).map(later -> Stream.concat(Stream.of(body),
                                                                         later.stream())
                                                                 .toList());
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

    /// `admin booking <off|shadow|on>` (#576) and `admin overbook <host> <percent> <jobs>` or `... <host> off` (O-1224) and `admin small-slot <host> <on|off>` (temper#624), `admin memory-limit <host> <GiB|off>` and
    /// `admin repo [add <owner/name> [address] | remove <owner/name>]`, each with `[--cause ours|product|service]`: the controller judges the values, the cause and the key. MARKED GUESS: the cause every admin act needs is
    /// `ours` unless it is given.
    static Cli.Answer admin(List<String> args, Env env) {
        return Flags.parse(args,
                           Set.of("--cause"),
                           Set.of())
                    .flatMap(flags -> adminAct(flags.positional(),
                                               flags.value("--cause").or("ours"),
                                               env.wire()))
                    .fold(Cli::failed, PlainVerbs::served);
    }

    /// The words of one act, as many as it takes: a forgotten or a surplus value is a usage refusal, and nothing is sent.
    private static Result<String> adminAct(List<String> words, String cause, Wire wire) {
        return switch (words.isEmpty()
                       ? ""
                       : words.getFirst() + "/" + words.size()) {
            case "booking/2" -> wire.booking(words.get(1), cause);
            case "overbook/3" -> overbookOff(words.get(1), words.get(2), cause, wire);
            case "overbook/4" -> overbookPair(words, cause, wire);
            case "small-slot/3" -> smallSlot(words.get(1), words.get(2), cause, wire);
            case "memory-limit/3" -> wire.memoryLimit(words.get(1), words.get(2), cause);
            case "repo/1" -> wire.repos();
            case "repo/3" -> repo(words.get(1), words.get(2), cause, wire);
            case "repo/4" -> repoAt(words, cause, wire);
            default -> adminUsage();
        };
    }

    private static Result<String> overbookOff(String host, String word, String cause, Wire wire) {
        return "off".equals(word)
               ? wire.overbook(host, word, Option.none(), cause)
               : adminUsage();
    }

    private static Result<String> smallSlot(String host, String set, String cause, Wire wire) {
        return "on".equals(set) || "off".equals(set)
               ? wire.smallSlot(host, set, cause)
               : adminUsage();
    }

    /// Without an address the repository is GitHub's of that name.
    private static Result<String> repo(String verb, String name, String cause, Wire wire) {
        return switch (verb) {
            case "add" -> wire.addRepo(name, "https://github.com/" + name + ".git", cause);
            case "remove" -> wire.removeRepo(name, cause);
            default -> adminUsage();
        };
    }

    private static Result<String> repoAt(List<String> words, String cause, Wire wire) {
        return "add".equals(words.get(1))
               ? wire.addRepo(words.get(2), words.get(3), cause)
               : adminUsage();
    }

    /// `off` takes no job limit: with one it is not known which of the two was meant.
    private static Result<String> overbookPair(List<String> words, String cause, Wire wire) {
        return "off".equals(words.get(2))
               ? adminUsage()
               : wire.overbook(words.get(1),
                               words.get(2),
                               Option.some(words.get(3)),
                               cause);
    }

    private static Result<String> adminUsage() {
        return Refusal.usage("admin needs: booking <off|shadow|on> | overbook <host> <percent> <jobs> | overbook <host> off | small-slot <host> <on|off> | memory-limit <host> <GiB|off> | repo | repo add <owner/name> [https address] | repo remove <owner/name>, each with [--cause <ours|product|service>]").result();
    }

    private static Result<String> one(Flags flags, String missing) {
        return flags.positional()
                    .size() == 1
               ? Result.success(flags.positional().getFirst())
               : Refusal.usage(missing).result();
    }

    private static Cli.Answer servedBounded(Bounded bounded) {
        return Cli.Answer.answer(0,
                                 bounded.body().endsWith("\n")
                                 ? bounded.body()
                                 : bounded.body() + "\n",
                                 bounded.cut() == 0
                                 ? ""
                                 : "queue: " + bounded.cut()
                                  + " older sealed rows cut (newest " + SEALED_KEPT
                                  + " of the last 24 h kept); --all lists everything, --state or --since filter\n");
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
