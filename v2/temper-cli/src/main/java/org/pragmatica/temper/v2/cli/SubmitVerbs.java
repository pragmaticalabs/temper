package org.pragmatica.temper.v2.cli;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.parse.Number;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.protocol.record.UsualRun;
import org.pragmatica.temper.v2.protocol.spec.Arguments;
import org.pragmatica.temper.v2.protocol.spec.BootstrapModules;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.ScriptFile;
import org.pragmatica.temper.v2.protocol.spec.Spec;


/// `build`, `exec`, `mutate` and `script` (C-S5M-VERBS, TK2 D:1119-1121): bundle `<base>..HEAD` of `--src`, upload it, submit a spec that names the
/// `HEAD` sha and the uploaded blob, print the controller's line. Everything the CLI can refuse it refuses first (exit 30), so
/// nothing is uploaded for a run the CLI already knows is wrong. The Maven arguments (`build`) or the argv (`exec`) follow `--`.
/// MARKED GUESSES: `--base` defaults to `origin/main`; `--repo` is required; `--deadline` is minutes (as on `wait`) and travels
/// as seconds; `--sha` (a commit already on GitHub, no bundle) is refused because the controller's `source` names a blob. The CLI sends
/// no agent version: VR8's key takes the fleet's, which the controller stamps.
/// `build` alone takes `--mem-reason`, which keeps the memory a small build asked for (`SmallBuild`); it is not sent.
/// `mutate` (C-MUTATE-WIRE) submits kind `mutate`: `--spec` is the definitions file, which must be `.temper/mutants.json` of `--src` (`MutantsFile`); its ids are the spec's `mutantIds`; the Maven arguments follow `--`.
/// `--wait <min>` waits for the ticket it made (or was given) as `wait` does, at most that long, queue time included, and exits as `wait` exits.
/// `script` (#550) submits kind `script`: the path of one regular file of the `HEAD` commit and its arguments follow `--`; nothing reads them as Maven arguments, and `--tests`, `--its`, `--bootstrap` and `--full-reason` are not its flags.
public sealed interface SubmitVerbs {
    long CAP = 64L<< 20;
    String DEFAULT_BASE = "origin/main";
    String SEPARATOR = "--";
    String SHA256 = "[0-9a-f]{64}";
    Set<String> SELECTIONS = Set.of("--tests", "--its");

    /// What the flags asked for, before the bundle gives the sha: where the code is, the lane and pin, the definitions file of a mutate (`--spec`, none for the other kinds), the file of a script (none for the other kinds) and the spec as a function
    /// of the `HEAD` sha and the ids of the definitions.
    record Ask(String src,
               String base,
               String repo,
               String lane,
               Option<String> pin,
               Option<String> definitions,
               Option<String> script,
               Option<String> fullReason,
               Option<String> memNote,
               Option<Duration> waitLimit,
               Fn2<Result<List<String>>, Sources, String> selection,
               Fn2<RawSpec, String, List<String>> spec) {
        public static Ask ask(String src,
                              String base,
                              String repo,
                              String lane,
                              Option<String> pin,
                              Option<String> definitions,
                              Option<String> script,
                              Option<String> fullReason,
                              Option<String> memNote,
                              Option<Duration> waitLimit,
                              Fn2<Result<List<String>>, Sources, String> selection,
                              Fn2<RawSpec, String, List<String>> spec) {
            return new Ask(src,
                           base,
                           repo,
                           lane,
                           pin,
                           definitions,
                           script,
                           fullReason,
                           memNote,
                           waitLimit,
                           selection,
                           spec);
        }
    }

    /// The optional parts of a spec, read from the flags that name them.
    record Options(List<String> tests,
                   List<String> its,
                   Option<Integer> mem,
                   int repeat,
                   String net,
                   Option<Integer> deadlineSeconds,
                   Option<List<String>> bootstrap) {
        public static Options options(List<String> tests,
                                      List<String> its,
                                      Option<Integer> mem,
                                      int repeat,
                                      String net,
                                      Option<Integer> deadlineSeconds,
                                      Option<List<String>> bootstrap) {
            return new Options(tests, its, mem, repeat, net, deadlineSeconds, bootstrap);
        }

        Options withMem(int gib) {
            return options(tests, its, Option.some(gib), repeat, net, deadlineSeconds, bootstrap);
        }
    }

    static Cli.Answer build(List<String> args, Env env) {
        return submit("build", args, env);
    }

    /// `build` for a caller that acts on the result: without a `--wait` the flags' own reader found, `unawaited` is the answer and nothing is sent.
    static Cli.Answer awaitedBuild(List<String> args, Refusal unawaited, Env env) {
        return submit("build",
                      args,
                      ask -> Verify.ensure(ask,
                                           asked -> asked.waitLimit()
                                                         .isPresent(),
                                           unawaited),
                      env);
    }

    static Cli.Answer exec(List<String> args, Env env) {
        return submit("exec", args, env);
    }

    static Cli.Answer script(List<String> args, Env env) {
        return submit("script", args, env);
    }

    static Cli.Answer mutate(List<String> args, Env env) {
        return submit("mutate", args, env);
    }

    /// The spec `temper build` makes of those flags and Maven arguments for that repository and sha, by the code that submits it.
    /// `arguments` carries `--mem` and `--deadline` as a submit needs them; nothing is bundled, uploaded or sent.
    static Result<RawSpec> buildSpec(List<String> arguments, String repo, String sha) {
        var command = after(arguments);

        return Flags.parse(before(arguments),
                           specValued(),
                           Set.of("--exclusive", "--fresh"))
                    .flatMap(flags -> options("build", flags, command).flatMap(options -> buildChecked("build",
                                                                                                       command,
                                                                                                       options).map(argv -> spec("build",
                                                                                                                                 repo,
                                                                                                                                 sha,
                                                                                                                                 argv,
                                                                                                                                 List.of(),
                                                                                                                                 flags,
                                                                                                                                 options))));
    }

    private static List<String> before(List<String> args) {
        var split = args.indexOf(SEPARATOR);

        return split < 0
               ? args
               : args.subList(0, split);
    }

    private static List<String> after(List<String> args) {
        var split = args.indexOf(SEPARATOR);

        return split < 0
               ? List.of()
               : args.subList(split + 1, args.size());
    }

    private static Cli.Answer submit(String kind, List<String> args, Env env) {
        return submit(kind, args, Result::success, env);
    }

    private static Cli.Answer submit(String kind, List<String> args, Fn1<Result<Ask>, Ask> allowed, Env env) {
        var flagArgs = before(args);
        var command = after(args);

        return Flags.parse(flagArgs,
                           valued(kind),
                           Set.of("--exclusive", "--fresh"))
                    .flatMap(flags -> sourced(kind, flags, command))
                    .flatMap(allowed)
                    .flatMap(ask -> submitted(ask, env).map(answer -> followed(ask, answer, env)))
                    .fold(Cli::failed, answer -> answer);
    }

    /// The submit's own answer, or with `--wait` that answer followed by the wait's, with the wait's exit code. The ticket and the
    /// notes are said on stderr before the wait: a caller stopped before the end knows what to wait for, and a deadline that is too short is
    /// read while a cancel still helps.
    private static Cli.Answer followed(Ask ask, SubmitAnswer answer, Env env) {
        var printed = printed(answer, ask.fullReason(), ask.memNote());

        return ask.waitLimit()
                  .fold(() -> printed,
                        limit -> {
                            env.progress()
                               .say((answer.text() + "\n" + printed.err()).stripTrailing());
                            var ended = WaitVerb.follow(answer.id(),
                                                        limit,
                                                        env);

                            return Cli.Answer.answer(ended.code(),
                                                     printed.out() + ended.out(),
                                                     ended.err());
                        });
    }

    /// `--wait` says what the submitting command does, so the words of a job do not take it.
    private static Set<String> specValued() {
        return valued("build").stream()
                     .filter(name -> !name.equals("--wait"))
                     .collect(Collectors.toSet());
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
                            "--wait",
                            "--repeat");

        return switch (kind) {
            case "script" -> common.stream().filter(name -> !SELECTIONS.contains(name)).collect(Collectors.toSet());
            case "mutate" -> Stream.concat(common.stream(), Stream.of("--spec")).collect(Collectors.toSet());
            case "build" -> Stream.concat(common.stream(), Stream.of("--bootstrap", "--full-reason", "--mem-reason")).collect(Collectors.toSet());
            default -> common;
        };
    }

    private static Result<Ask> sourced(String kind, Flags flags, List<String> command) {
        return flags.values()
                    .containsKey("--sha")
               ? shaRefused(kind, flags)
               : Result.all(required(kind, flags, "--src"),
                            required(kind, flags, "--repo"),
                            required(kind, flags, "--lane"),
                            commandOf(kind, command),
                            options(kind, flags, command)).flatMap((src, repo, lane, argv, options) -> asked(kind,
                                                                                                             flags,
                                                                                                             src,
                                                                                                             repo,
                                                                                                             lane,
                                                                                                             argv,
                                                                                                             options));
    }

    private static Result<Ask> asked(String kind,
                                     Flags flags,
                                     String src,
                                     String repo,
                                     String lane,
                                     List<String> argv,
                                     Options options) {
        var booked = booked(kind, flags, argv, options);
        var note = booked.equals(options)
                   ? Option.<String> none()
                   : SmallBuild.shape(argv, options).map(shape -> memNote(shape, options));

        return Result.all(buildChecked(kind, argv, options).flatMap(_ -> fullReason(kind, flags, argv, options)),
                          definitions(kind, flags),
                          positive(flags, "--wait"))
                     .map((reason, file, wait) -> Ask.ask(src,
                                                          flags.value("--base").or(DEFAULT_BASE),
                                                          repo,
                                                          lane,
                                                          flags.value("--host"),
                                                          file,
                                                          scriptOf(kind, argv),
                                                          reason,
                                                          note,
                                                          wait.map(Duration::ofMinutes),
                                                          selection(kind, src, argv, options),
                                                          (sha, ids) -> spec(kind, repo, sha, argv, ids, flags, booked)));
    }

    /// The options a submit sends: a small `build` that asks more than [#PART_MEM] GiB without a `--mem-reason` asks [#PART_MEM] (#623).
    private static Options booked(String kind, Flags flags, List<String> argv, Options options) {
        var lowered = kind.equals("build") && flags.value("--mem-reason").filter(reason -> !reason.isBlank()).isEmpty() && options.mem()
                                                                                                                                  .filter(mem -> mem > PART_MEM)
                                                                                                                                  .isPresent() && SmallBuild.shape(argv,
                                                                                                                                                                   options).isPresent();

        return lowered
               ? options.withMem(PART_MEM)
               : options;
    }

    private static String memNote(String shape, Options options) {
        return "booked at " + PART_MEM
             + " GiB, not " + options.mem()
                                     .or(PART_MEM)
             + ": " + shape
             + " seldom needs more; to book more, add --mem-reason \"<why>\"";
    }

    /// The reactor check of the arguments, asked once the sha of the submitted commit is known.
    /// A script's words are its own (#550): a `-pl` among them selects no Maven project.
    private static Fn2<Result<List<String>>, Sources, String> selection(String kind,
                                                                        String src,
                                                                        List<String> argv,
                                                                        Options options) {
        return (sources, sha) -> kind.equals("script")
                                 ? Result.success(argv)
                                 : mavenSelection(kind, src, argv, options, sources, sha);
    }

    /// The path check comes first: for a module outside the reactor, adding `-am` would not help.
    private static Result<List<String>> mavenSelection(String kind,
                                                       String src,
                                                       List<String> argv,
                                                       Options options,
                                                       Sources sources,
                                                       String sha) {
        return ReactorPathCheck.check(kind,
                                      sha,
                                      argv,
                                      (root, paths) -> sources.outsideReactor(src, sha, root, paths))
                               .flatMap(_ -> ReactorCheck.check(kind,
                                                                argv,
                                                                options.bootstrap(),
                                                                (selected, installed) -> sources.missingUpstream(src,
                                                                                                                 sha,
                                                                                                                 selected,
                                                                                                                 installed)));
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

    /// The file a script runs, the first word after `--` (`commandOf` has checked it), none for any other kind.
    private static Option<String> scriptOf(String kind, List<String> argv) {
        return Option.from(argv.stream().findFirst()).filter(_ -> kind.equals("script"));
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
                               options.deadlineSeconds(),
                               options.bootstrap());
    }

    private static Result<String> required(String kind, Flags flags, String name) {
        return flags.value(name)
                    .toResult(Refusal.usage(kind + " needs " + name + " <value>"));
    }

    private static Result<List<String>> buildChecked(String kind, List<String> argv, Options options) {
        return kind.equals("build")
               ? BuildCheck.check(argv, options)
               : Result.success(argv);
    }

    /// `--full-reason` is a build's only (`FullRunCheck`); the other kinds do not declare it, so the parser has already refused it there.
    private static Result<Option<String>> fullReason(String kind, Flags flags, List<String> argv, Options options) {
        return kind.equals("build")
               ? FullRunCheck.check(argv, options, flags.value("--full-reason"))
               : Result.success(Option.none());
    }

    private static Result<List<String>> commandOf(String kind, List<String> command) {
        return command.isEmpty()
               ? Refusal.usage(kind + missingCommand(kind)).result()
               : kind.equals("script")
                 ? scriptCommand(command)
                 : Result.success(List.copyOf(command));
    }

    private static String missingCommand(String kind) {
        return switch (kind) {
            case "exec" -> " needs an argv after --";
            case "script" -> " needs the path of its file after --: temper script --src T --repo R --lane L --mem N --deadline M -- <path> [args...]";
            default -> " needs the Maven arguments after --";
        };
    }

    /// The one rule of `ScriptFile` (the controller applies it to the spec too).
    private static Result<List<String>> scriptCommand(List<String> command) {
        return ScriptFile.arguments(List.copyOf(command)).mapError(cause -> Refusal.usage("script: " + cause.message()));
    }

    private static Result<Options> options(String kind, Flags flags, List<String> command) {
        return Result.all(list(flags, "--tests"),
                          list(flags, "--its"),
                          mem(kind, flags, command),
                          repeat(kind, flags),
                          Result.success(flags.value("--net").or("host")),
                          deadline(kind, flags),
                          bootstrap(flags))
                     .map(Options::options);
    }

    /// `--repeat` (default 1). #524: a mutate builds the control and each mutant once, so a repeat on it is refused here by name, before any upload,
    /// as `Spec.parse` refuses it for the controller; only a build repeats. #550: a script runs once too.
    private static Result<Integer> repeat(String kind, Flags flags) {
        return positive(flags, "--repeat").map(count -> count.or(1))
                       .filter(Refusal.usage("mutate: --repeat is refused: a mutate builds the control and each mutant once, only a build repeats"),
                               count -> !kind.equals("mutate") || count == 1)
                       .filter(Refusal.usage("script: --repeat is refused: a script runs once, only a build repeats"),
                               count -> !kind.equals("script") || count == 1);
    }

    /// What a mutate or a build of named test classes asks when `--mem` is not given (chosen 2026-12-24). A run killed for memory at 4 is
    /// repeated once at 6 by its caller; more than 2% of such kills reopens the number.
    int PART_MEM = 4;
    /// The phases of a run that is only its named tests (#602): any other phase or goal may run more than they do.
    Set<String> PART_PHASES = Set.of("clean", "test");

    /// `--mem` in GiB. `exec` keeps the server's 1 GiB default, a mutate or a build that is a part ([#isPart]) asks [#PART_MEM]; every other `build` or `mutate`, a
    /// bootstrap and a `script` must say it (C-BUILDS-1221 T1: an unset `--mem` wasted 60% of 68 tickets). The server refusal is a later ticket (#502).
    private static Result<Option<Integer>> mem(String kind, Flags flags, List<String> command) {
        return kind.equals("exec") || flags.value("--mem")
                                           .isPresent()
               ? positive(flags, "--mem")
               : list(flags, "--tests").flatMap(tests -> list(flags, "--its").flatMap(its -> unsaidMem(kind,
                                                                                                       its.isEmpty()
                                                                                                       && flags.value("--bootstrap")
                                                                                                               .isEmpty()
                                                                                                       && isPart(tests,
                                                                                                                 Arguments.arguments(command)))));
    }

    /// Named tests and nothing beyond them: the goal is `test`, and every name starts as a name does, not with a wildcard, which selects a whole suite
    /// (`*`, `*Test`) [guess: `*FooTest` must say its memory too; settle: a caller who minds].
    static boolean isPart(List<String> tests, Arguments arguments) {
        return ! tests.isEmpty()
               && tests.stream()
                       .allMatch(name -> Character.isJavaIdentifierStart(name.charAt(0)))
               && arguments.goals()
                           .isEmpty()
               && arguments.phases()
                           .contains("test")
               && PART_PHASES.containsAll(arguments.phases());
    }

    private static Result<Option<Integer>> unsaidMem(String kind, boolean part) {
        return part && (kind.equals("mutate") || kind.equals("build"))
               ? Result.success(Option.some(PART_MEM))
               : Refusal.usage(kind
                              + " needs --mem <GiB>: an unset --mem wasted 60% of 68 tickets (C-BUILDS-1221); only a mutate or a build with goal test, class names in --tests and no --its asks " + PART_MEM
                              + " by itself").result();
    }

    /// `--deadline` in minutes, as seconds: required, because the agent refuses a spec with no run deadline (C-S11-DEADLINE, `NO_RUN_DEADLINE`) on every offer and the ticket would
    /// wait out its 24 h life with no signal (#352). There is no default: the bound is the caller's to state.
    private static Result<Option<Integer>> deadline(String kind, Flags flags) {
        return flags.value("--deadline")
                    .toResult(Refusal.usage(kind + " needs --deadline <min>: the agent refuses a run with no deadline"))
                    .flatMap(_ -> positive(flags, "--deadline"))
                    .flatMap(SubmitVerbs::withinMax)
                    .map(minutes -> minutes.map(value -> value * 60));
    }

    /// `--deadline` is minutes: one above `Spec.RUN_DEADLINE_MAX_SECONDS` is refused here, naming the maximum, because every agent refuses it at the offer (`run-deadline-over-max`).
    private static Result<Option<Integer>> withinMax(Option<Integer> minutes) {
        return minutes.filter(value -> value > Spec.RUN_DEADLINE_MAX_SECONDS / 60)
                      .isPresent()
               ? Refusal.usage("--deadline is in minutes and at most " + Spec.RUN_DEADLINE_MAX_SECONDS / 60
                              + " (24 h): longer runs are refused by every agent").result()
               : Result.success(minutes);
    }

    private static Result<List<String>> list(Flags flags, String name) {
        return Result.success(flags.value(name)
                                   .fold(List::<String> of,
                                         raw -> Arrays.stream(raw.split(","))
                                                      .filter(item -> !item.isBlank())
                                                      .toList()));
    }

    /// #379: `--bootstrap MODULES`, the one rule of `BootstrapModules` (the controller applies it to the spec too); a refusal names the bad entry.
    private static Result<Option<List<String>>> bootstrap(Flags flags) {
        return flags.value("--bootstrap")
                    .fold(() -> Result.success(Option.<List<String>> none()),
                          raw -> BootstrapModules.modules(raw)
                                                 .map(Option::some)
                                                 .mapError(cause -> Refusal.usage("--bootstrap: " + cause.message())));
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
        return ids(ask, env).flatMap(mutantIds -> env.sources()
                                                     .bundle(ask.src(),
                                                             ask.base(),
                                                             ask.repo())
                                                     .flatMap(SubmitVerbs::withinCap)
                                                     .flatMap(bundle -> selected(ask, env, bundle))
                                                     .flatMap(bundle -> holding(ask, env, bundle))
                                                     .flatMap(bundle -> uploaded(bundle, env).flatMap(blob -> body(ask,
                                                                                                                   bundle.head(),
                                                                                                                   mutantIds,
                                                                                                                   blob,
                                                                                                                   env))))
                  .flatMap(env.wire()::submit)
                  .flatMap(env.codec()::read);
    }

    /// The ids of the definitions a mutate names, read (and checked) before anything is bundled or uploaded; none for the other kinds.
    private static Result<List<String>> ids(Ask ask, Env env) {
        return ask.definitions()
                  .fold(() -> Result.success(List.<String> of()),
                        spec -> env.sources()
                                   .definitions(ask.src(),
                                                spec)
                                   .flatMap(env.codec()::definitions)
                                   .flatMap(MutantsFile::ids));
    }

    private static Result<Sources.Bundle> selected(Ask ask, Env env, Sources.Bundle bundle) {
        return ask.selection()
                  .apply(env.sources(),
                         bundle.head())
                  .map(_ -> bundle);
    }

    /// What the submitted commit must hold, asked of the bundle's own head and before the upload: the one place that keeps a run the commit cannot serve from reaching the controller.
    private static Result<Sources.Bundle> holding(Ask ask, Env env, Sources.Bundle bundle) {
        return definitionsHeld(ask, env, bundle).flatMap(held -> scriptHeld(ask, env, held));
    }

    /// A script's path must be a regular file of the commit the bundle ends on (#550): the agent runs it from that checkout.
    private static Result<Sources.Bundle> scriptHeld(Ask ask, Env env, Sources.Bundle bundle) {
        return ask.script()
                  .fold(() -> Result.success(bundle),
                        path -> env.sources()
                                   .script(ask.src(),
                                           bundle.head(),
                                           path)
                                   .flatMap(_ -> tmpFree(ask, env, bundle, path)));
    }

    private static Result<Sources.Bundle> tmpFree(Ask ask, Env env, Sources.Bundle bundle, String path) {
        return FixedTmpCheck.check(path,
                                   paths -> env.sources()
                                               .texts(ask.src(),
                                                      bundle.head(),
                                                      paths))
                            .map(_ -> bundle);
    }

    /// A mutate's definitions must exist at the sha the bundle ends on (#451): the agent reads them from that checkout, and the local file is not evidence of it. The other kinds name no file.
    private static Result<Sources.Bundle> definitionsHeld(Ask ask, Env env, Sources.Bundle bundle) {
        return ask.definitions()
                  .fold(() -> Result.success(bundle),
                        _ -> env.sources()
                                .holds(ask.src(),
                                       bundle.head(),
                                       MutantsFile.FIXED)
                                .map(_ -> bundle));
    }

    static Result<Sources.Bundle> withinCap(Sources.Bundle bundle) {
        return bundle.content().length > CAP
               ? Refusal.usage("the bundle of the source is " + bundle.content().length
                              + " bytes, above the 64 MiB cap; narrow --base").<Sources.Bundle> result()
               : Result.success(bundle);
    }

    static Result<String> uploaded(Sources.Bundle bundle, Env env) {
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

    /// The answer line, then `full-reason: <text>` when the build gave one, so the reason lands in the lane transcript.
    private static Cli.Answer printed(SubmitAnswer answer, Option<String> fullReason, Option<String> memNote) {
        return Cli.Answer.answer(0,
                                 answer.text()
                                + "\n" + fullReason.fold(() -> "",
                                                         reason -> "full-reason: " + reason + "\n"),
                                 memNote.fold(() -> "",
                                              note -> note + "\n") + answer.usualRun()
                                                                           .map(SubmitVerbs::runTimeNote)
                                                                           .or(""));
    }

    private static String runTimeNote(UsualRun usual) {
        return "run time: the last runs of this shape took " + (usual.atLeast()
                                                                ? "at least "
                                                                : "") + minutes(usual.medianSeconds())
             + " min (median); --deadline is " + minutes(usual.deadlineSeconds())
             + " min\n";
    }

    private static long minutes(long seconds) {
        return Math.round(seconds / 60.0);
    }

    record unused() implements SubmitVerbs {}
}
