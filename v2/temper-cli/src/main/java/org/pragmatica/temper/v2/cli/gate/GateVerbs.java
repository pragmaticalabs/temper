package org.pragmatica.temper.v2.cli.gate;

import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.parse.Number;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.cli.Cli;
import org.pragmatica.temper.v2.protocol.accept.Accept;
import org.pragmatica.temper.v2.protocol.accept.AcceptVerdict;


/// The verbs `gate`, `enqueue` and `accept`: the arguments parsed to one typed call, or refused as usage (30) before any gateway is built
/// and any gh run; then the gateway, whose failure is a refusal naming why (30), then the command.
public sealed interface GateVerbs {
    String SYNOPSIS = "usage: temper gate <pr> <sha> | enqueue <pr> <sha> | accept <pr> <sha> ACCEPT|REJECT --by <reviewer> --report <report>";

    /// One parsed verb call.
    sealed interface Call {
        record Gate(long pr, String sha) implements Call {
            static Gate gate(long pr, String sha) {
                return new Gate(pr, sha);
            }
        }

        record Enqueue(long pr, String sha) implements Call {
            static Enqueue enqueue(long pr, String sha) {
                return new Enqueue(pr, sha);
            }
        }

        record Post(long pr, String sha, AcceptVerdict verdict, String by, String report) implements Call {
            static Post post(long pr, String sha, AcceptVerdict verdict, String by, String report) {
                return new Post(pr, sha, verdict, by, report);
            }
        }
    }

    static Cli.Answer run(List<String> args, Supplier<Result<Gateway>> gateway) {
        return parse(args).fold(GateVerbs::usage,
                                call -> gateway.get()
                                               .fold(GateVerbs::unconfigured,
                                                     gate -> execute(call, gate)));
    }

    private static Result<Call> parse(List<String> args) {
        return switch (args.getFirst()) {
            case "gate" -> exactly(args, 3).flatMap(_ -> key(args)).map(key -> Call.Gate.gate(key.pr(), key.sha()));
            case "enqueue" -> exactly(args, 3).flatMap(_ -> key(args)).map(key -> Call.Enqueue.enqueue(key.pr(),
                                                                                                       key.sha()));
            default -> exactly(args, 8).flatMap(_ -> post(args));
        };
    }

    private static Result<Call> post(List<String> args) {
        return Result.all(key(args),
                          AcceptVerdict.acceptVerdict(args.get(3).toLowerCase(Locale.ROOT)),
                          flag(args, "--by"),
                          flag(args, "--report"))
                     .map((key, verdict, by, report) -> Call.Post.post(key.pr(),
                                                                       key.sha(),
                                                                       verdict,
                                                                       by,
                                                                       report));
    }

    private static Result<String> flag(List<String> args, String name) {
        var at = List.of(args.get(4), args.get(6)).indexOf(name);

        return at < 0
               ? Causes.cause("missing " + name).result()
               : Result.success(args.get(5 + 2 * at));
    }

    private static Result<Key> key(List<String> args) {
        return Result.all(Number.parseLong(args.get(1)).flatMap(Accept::pr),
                          Accept.sha(args.get(2)))
                     .map(Key::key);
    }

    private static Result<List<String>> exactly(List<String> args, int count) {
        return args.size() == count
               ? Result.success(args)
               : Causes.cause("expected " + count + " arguments, got " + args.size()).result();
    }

    private static Cli.Answer execute(Call call, Gateway gate) {
        return switch (call) {
            case Call.Gate gated -> GateCommand.run(gated.pr(), gated.sha(), gate.base(), gate.github(), gate.accepts());
            case Call.Enqueue queued -> EnqueueCommand.run(queued.pr(),
                                                           queued.sha(),
                                                           gate.base(),
                                                           gate.github(),
                                                           gate.accepts());
            case Call.Post posted -> AcceptCommand.run(posted.pr(),
                                                       posted.sha(),
                                                       posted.verdict(),
                                                       posted.by(),
                                                       posted.report(),
                                                       gate.accepts());
        };
    }

    private static Cli.Answer usage(Cause cause) {
        return Cli.Answer.answer(Cli.USAGE, "", SYNOPSIS + "\n" + cause.message() + "\n");
    }

    private static Cli.Answer unconfigured(Cause cause) {
        return Cli.Answer.answer(Cli.USAGE, "", "usage: the gate is not configured: " + cause.message() + "\n");
    }

    record Key(long pr, String sha) {
        static Key key(long pr, String sha) {
            return new Key(pr, sha);
        }
    }

    record unused() implements GateVerbs {}
}
