package org.pragmatica.temper.v2.cli;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.parse.Number;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;


/// `build` and `exec` (C-S5M-VERBS, TK2 D:1119-1121): bundle `<base>..HEAD` of `--src`, upload it, submit a spec that names the
/// `HEAD` sha and the uploaded blob, print the controller's line. Everything the CLI can refuse it refuses first (exit 30), so
/// nothing is uploaded for a run the CLI already knows is wrong. The Maven arguments (`build`) or the argv (`exec`) follow `--`.
/// MARKED GUESSES: `--base` defaults to `origin/main`; `--repo` is required; `--deadline` is minutes (as on `wait`) and travels
/// as seconds; `--sha` (a commit already on GitHub, no bundle) is refused because the controller's `source` names a blob. The CLI sends
/// no agent version: VR8's key takes the fleet's, which the controller stamps.
public sealed interface SubmitVerbs {
    long CAP = 64L<< 20;
    String DEFAULT_BASE = "origin/main";
    String SEPARATOR = "--";
    String SHA256 = "[0-9a-f]{64}";

    /// What the flags asked for, before the bundle gives the sha: where the code is, the lane and pin, and the spec as a function
    /// of the `HEAD` sha.
    record Ask(String src, String base, String lane, Option<String> pin, Fn1<RawSpec, String> spec) {
        public static Ask ask(String src, String base, String lane, Option<String> pin, Fn1<RawSpec, String> spec) {
            return new Ask(src, base, lane, pin, spec);
        }
    }

    /// The optional parts of a spec, read from the flags that name them.
    record Options(List<String> tests,
                   List<String> its,
                   Option<Integer> mem,
                   int repeat,
                   String net,
                   Option<Integer> deadlineSeconds) {
        public static Options options(List<String> tests,
                                      List<String> its,
                                      Option<Integer> mem,
                                      int repeat,
                                      String net,
                                      Option<Integer> deadlineSeconds) {
            return new Options(tests, its, mem, repeat, net, deadlineSeconds);
        }
    }

    static Cli.Answer build(List<String> args, Env env) {
        return submit("build", args, env);
    }

    static Cli.Answer exec(List<String> args, Env env) {
        return submit("exec", args, env);
    }

    private static Cli.Answer submit(String kind, List<String> args, Env env) {
        var split = args.indexOf(SEPARATOR);
        var flagArgs = split < 0
                       ? args
                       : args.subList(0, split);
        var command = split < 0
                      ? List.<String> of()
                      : args.subList(split + 1, args.size());

        return Flags.parse(flagArgs,
                           Set.of("--src",
                                  "--base",
                                  "--repo",
                                  "--lane",
                                  "--mem",
                                  "--tests",
                                  "--its",
                                  "--net",
                                  "--deadline",
                                  "--host",
                                  "--sha",
                                  "--repeat"),
                           Set.of("--exclusive", "--fresh", "--no-gate"))
                    .flatMap(flags -> asked(kind, flags, command))
                    .flatMap(ask -> submitted(ask, env))
                    .fold(Cli::failed, SubmitVerbs::printed);
    }

    /// `--no-gate` is a named flag so the refusal says why: the gate of a bundle build runs by default, and no spec field can carry a skip yet (C-S4H-WIRING item 1).
    private static Result<Ask> asked(String kind, Flags flags, List<String> command) {
        return flags.has("--no-gate")
               ? Refusal.usage(kind + ": --no-gate is not yet supported; the gate of a bundle build runs by default").result()
               : sourced(kind, flags, command);
    }

    private static Result<Ask> sourced(String kind, Flags flags, List<String> command) {
        return flags.values()
                    .containsKey("--sha")
               ? Refusal.usage(kind
                              + ": --sha names a commit with no bundle, and the controller's source names a blob; use --src").result()
               : Result.all(required(flags, "--src"),
                            required(flags, "--repo"),
                            required(flags, "--lane"),
                            commandOf(kind, command),
                            options(flags)).map((src, repo, lane, argv, options) -> Ask.ask(src,
                                                                                            flags.value("--base")
                                                                                                 .or(DEFAULT_BASE),
                                                                                            lane,
                                                                                            flags.value("--host"),
                                                                                            sha -> spec(kind,
                                                                                                        repo,
                                                                                                        sha,
                                                                                                        argv,
                                                                                                        flags,
                                                                                                        options)));
    }

    private static RawSpec spec(String kind, String repo, String sha, List<String> argv, Flags flags, Options options) {
        return RawSpec.rawSpec(repo,
                               sha,
                               kind,
                               argv,
                               options.tests(),
                               options.its(),
                               options.mem(),
                               options.repeat(),
                               flags.has("--fresh"),
                               List.of(),
                               flags.has("--exclusive"),
                               options.net(),
                               options.deadlineSeconds());
    }

    private static Result<String> required(Flags flags, String name) {
        return flags.value(name)
                    .toResult(Refusal.usage("build and exec need " + name + " <value>"));
    }

    private static Result<List<String>> commandOf(String kind, List<String> command) {
        return command.isEmpty()
               ? Refusal.usage(kind + (kind.equals("build")
                                       ? " needs the Maven arguments after --"
                                       : " needs an argv after --")).result()
               : Result.success(List.copyOf(command));
    }

    private static Result<Options> options(Flags flags) {
        return Result.all(list(flags, "--tests"),
                          list(flags, "--its"),
                          positive(flags, "--mem"),
                          positive(flags, "--repeat").map(count -> count.or(1)),
                          Result.success(flags.value("--net").or("host")),
                          positive(flags, "--deadline").map(minutes -> minutes.map(value -> value * 60)))
                     .map(Options::options);
    }

    private static Result<List<String>> list(Flags flags, String name) {
        return Result.success(flags.value(name)
                                   .fold(List::<String> of,
                                         raw -> Arrays.stream(raw.split(","))
                                                      .filter(item -> !item.isBlank())
                                                      .toList()));
    }

    private static Result<Option<Integer>> positive(Flags flags, String name) {
        return flags.value(name)
                    .fold(() -> Result.success(Option.<Integer> none()),
                          raw -> Number.parseInt(raw)
                                       .filter(Refusal.usage(name + " is a positive number"),
                                               value -> value > 0)
                                       .map(Option::some)
                                       .mapError(cause -> Refusal.usage(name + " " + raw + ": " + cause.message())));
    }

    private static Result<SubmitAnswer> submitted(Ask ask, Env env) {
        return env.sources()
                  .bundle(ask.src(),
                          ask.base())
                  .flatMap(SubmitVerbs::withinCap)
                  .flatMap(bundle -> uploaded(bundle, env).flatMap(blob -> body(ask,
                                                                                bundle.head(),
                                                                                blob,
                                                                                env)))
                  .flatMap(env.wire()::submit)
                  .flatMap(env.codec()::read);
    }

    private static Result<Sources.Bundle> withinCap(Sources.Bundle bundle) {
        return bundle.content().length > CAP
               ? Refusal.usage("the bundle of the source is " + bundle.content().length
                              + " bytes, above the 64 MiB cap; narrow --base").<Sources.Bundle> result()
               : Result.success(bundle);
    }

    private static Result<String> uploaded(Sources.Bundle bundle, Env env) {
        return env.wire()
                  .upload(bundle.content())
                  .map(String::strip)
                  .flatMap(SubmitVerbs::blobName);
    }

    private static Result<String> blobName(String answer) {
        return Verify.ensure(answer,
                             Verify.Is::matches,
                             SHA256,
                             _ -> ReadFailure.Protocol.protocol("upload answer",
                                                                "the controller answered an upload with something that is not a sha256"));
    }

    private static Result<String> body(Ask ask, String head, String blob, Env env) {
        return env.codec()
                  .write(SubmitRequest.submitRequest(ask.lane(),
                                                     ask.spec().apply(head),
                                                     blob,
                                                     ask.pin()));
    }

    private static Cli.Answer printed(SubmitAnswer answer) {
        return Cli.Answer.answer(0, answer.text() + "\n", "");
    }

    record unused() implements SubmitVerbs {}
}
