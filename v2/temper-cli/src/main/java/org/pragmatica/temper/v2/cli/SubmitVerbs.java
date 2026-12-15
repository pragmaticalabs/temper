package org.pragmatica.temper.v2.cli;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.parse.Number;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;


/// `build`, `exec` and `mutate` (C-S5M-VERBS, TK2 D:1119-1121): bundle `<base>..HEAD` of `--src`, upload it, submit a spec that names the
/// `HEAD` sha and the uploaded blob, print the controller's line. Everything the CLI can refuse it refuses first (exit 30), so
/// nothing is uploaded for a run the CLI already knows is wrong. The Maven arguments (`build`) or the argv (`exec`) follow `--`.
/// MARKED GUESSES: `--base` defaults to `origin/main`; `--repo` is required; `--deadline` is minutes (as on `wait`) and travels
/// as seconds; `--sha` (a commit already on GitHub, no bundle) is refused because the controller's `source` names a blob. The CLI sends
/// no agent version: VR8's key takes the fleet's, which the controller stamps.
/// `mutate` (C-MUTATE-WIRE) submits kind `mutate`: `--spec` is the definitions file, which must be `.temper/mutants.json` of `--src` (`MutantsFile`); its ids are the spec's `mutantIds`; the Maven arguments follow `--`.
public sealed interface SubmitVerbs {
    long CAP = 64L << 20;
    String DEFAULT_BASE = "origin/main";
    String SEPARATOR = "--";
    String SHA256 = "[0-9a-f]{64}";

    /// What the flags asked for, before the bundle gives the sha: where the code is, the lane and pin, the definitions file of a mutate (`--spec`, none for the other kinds) and the spec as a function
    /// of the `HEAD` sha and the ids of the definitions.
    record Ask(String src,
               String base,
               String lane,
               Option<String> pin,
               Option<String> definitions,
               Fn2<RawSpec, String, List<String>> spec,
               String kind,
               List<String> command,
               boolean allowPl) {
        public static Ask ask(String src,
                              String base,
                              String lane,
                              Option<String> pin,
                              Option<String> definitions,
                              Fn2<RawSpec, String, List<String>> spec,
                              String kind,
                              List<String> command,
                              boolean allowPl) {
            return new Ask(src, base, lane, pin, definitions, spec, kind, command, allowPl);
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

    static Cli.Answer mutate(List<String> args, Env env) {
        return submit("mutate", args, env);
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
                           valued(kind),
                           Set.of("--exclusive", "--fresh", ReactorCheck.ALLOW))
                    .flatMap(flags -> sourced(kind, flags, command))
                    .flatMap(ask -> submitted(ask, env))
                    .fold(Cli::failed, SubmitVerbs::printed);
    }

    private static Set<String> valued(String kind) {
        var common = Set.of("--src",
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
                            "--repeat");

        return kind.equals("mutate")
               ? Stream.concat(common.stream(),
                               Stream.of("--spec"))
                       .collect(Collectors.toSet())
               : common;
    }

    private static Result<Ask> sourced(String kind, Flags flags, List<String> command) {
        return flags.values()
                    .containsKey("--sha")
               ? shaRefused(kind, flags)
               : Result.all(required(kind, flags, "--src"),
                            required(kind, flags, "--repo"),
                            required(kind, flags, "--lane"),
                            commandOf(kind, command),
                            options(flags)).flatMap((src, repo, lane, argv, options) -> definitions(kind, flags).map(file -> Ask.ask(src,
                                                                                                                                     flags.value("--base")
                                                                                                                                          .or(DEFAULT_BASE),
                                                                                                                                     lane,
                                                                                                                                     flags.value("--host"),
                                                                                                                                     file,
                                                                                                                                     (sha, ids) -> spec(kind,
                                                                                                                                                        repo,
                                                                                                                                                        sha,
                                                                                                                                                        argv,
                                                                                                                                                        ids,
                                                                                                                                                        flags,
                                                                                                                                                        options),
                                                                                                                                     kind,
                                                                                                                                     argv,
                                                                                                                                     flags.has(ReactorCheck.ALLOW))));
    }

    /// A commit named by `--sha` has no bundle; for a mutate, whose definitions travel in the bundle of `--src`, the two flags together are refused by name.
    private static Result<Ask> shaRefused(String kind, Flags flags) {
        return kind.equals("mutate") && flags.values()
                                             .containsKey("--src")
               ? Refusal.usage("mutate: --src and --sha together are refused: --sha names a commit with no bundle, and the definitions travel in the bundle of --src").result()
               : Refusal.usage(kind
                              + ": --sha names a commit with no bundle, and the controller's source names a blob; use --src").result();
    }

    /// The definitions file a mutate names with `--spec` (required), none for any other kind.
    private static Result<Option<String>> definitions(String kind, Flags flags) {
        return kind.equals("mutate")
               ? required(kind, flags, "--spec").map(Option::some)
               : Result.success(Option.none());
    }

    private static RawSpec spec(String kind,
                                String repo,
                                String sha,
                                List<String> argv,
                                List<String> mutantIds,
                                Flags flags,
                                Options options) {
        return RawSpec.rawSpec(repo,
                               sha,
                               kind,
                               argv,
                               options.tests(),
                               options.its(),
                               options.mem(),
                               options.repeat(),
                               flags.has("--fresh"),
                               mutantIds,
                               flags.has("--exclusive"),
                               options.net(),
                               options.deadlineSeconds());
    }

    private static Result<String> required(String kind, Flags flags, String name) {
        return flags.value(name)
                    .toResult(Refusal.usage(kind + " needs " + name + " <value>"));
    }

    private static Result<List<String>> commandOf(String kind, List<String> command) {
        return command.isEmpty()
               ? Refusal.usage(kind + (kind.equals("exec")
                                       ? " needs an argv after --"
                                       : " needs the Maven arguments after --")).result()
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

    private static Result<Sent> submitted(Ask ask, Env env) {
        return ids(ask, env).flatMap(mutantIds -> env.sources()
                                                     .bundle(ask.src(),
                                                             ask.base())
                                                     .flatMap(SubmitVerbs::withinCap)
                                                     .flatMap(bundle -> reactorChecked(ask, env).flatMap(note -> uploaded(bundle,
                                                                                                                          env).flatMap(blob -> body(ask,
                                                                                                                                                    bundle.head(),
                                                                                                                                                    mutantIds,
                                                                                                                                                    blob,
                                                                                                                                                    env))
                                                                                                                         .flatMap(env.wire()::submit)
                                                                                                                         .flatMap(env.codec()::read)
                                                                                                                         .map(answer -> new Sent(answer,
                                                                                                                                                 note)))));
    }

    /// An answer and what the CLI has to say beside it: the note of a `-pl` check that could not be made (empty when it was made).
    record Sent(SubmitAnswer answer, Option<String> note) {}

    /// The `-pl` without `-am` check (#372), after the bundle has proven the tree clean and before any byte is uploaded.
    private static Result<Option<String>> reactorChecked(Ask ask, Env env) {
        return ReactorCheck.check(ask.kind(), ask.command(), ask.allowPl(), ask.src(), env.sources());
    }

    /// The ids of the definitions a mutate names, read (and checked) before anything is bundled or uploaded; none for the other kinds.
    private static Result<List<String>> ids(Ask ask, Env env) {
        return ask.definitions()
                  .fold(() -> Result.success(List.<String> of()),
                        spec -> env.sources()
                                   .definitions(ask.src(),
                                                spec)
                                   .flatMap(MutantsFile::ids));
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

    private static Result<String> body(Ask ask, String head, List<String> mutantIds, String blob, Env env) {
        return env.codec()
                  .write(SubmitRequest.submitRequest(ask.lane(),
                                                     ask.spec().apply(head, mutantIds),
                                                     blob,
                                                     ask.pin()));
    }

    private static Cli.Answer printed(Sent sent) {
        return Cli.Answer.answer(0,
                                 sent.answer().text() + "\n",
                                 sent.note().map(text -> text + "\n").or(""));
    }

    record unused() implements SubmitVerbs {}
}
