package org.pragmatica.temper.v2.protocol.spec;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.protocol.spec.SpecError.Malformed;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.BUDGET_OVER_SCORE_BOUND;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.RAW_REPO_LOCAL;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.RAW_SELECTOR;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.REPEATED_TEST_GOAL;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.NO_PHASE_OR_GOAL;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.UNKNOWN_ARGUMENT;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.WHITESPACE_ARGUMENT;
import static org.pragmatica.temper.v2.protocol.spec.SpecError.Refused.refused;


/// The parsed, immutable spec of a ticket (VR1: immutable since submit). Every way in applies the same checks: VR4's
/// refusals in one fixed order (raw selector, raw repo-local, repeated test goal, whitespace), then the shape. `parse` adds the
/// one check that needs the host (the budget, `0.75·MemTotal`), between the refusals and the shape; the canonical constructor
/// and `spec` make the host-free checks and nothing else. A constructor has no failure channel but an exception; the JSON read
/// turns it into a typed failure.
/// A selection is structured: `tests` and `its` are lists of classes and methods, and `mavenArguments()` is the only place
/// that writes `-Dtest`, `-Dit.test` and the failIfNoSpecifiedTests flags.
/// S1.1: `exclusive` (D402, D774), `net` (D1351, D1354) and `runDeadlineSeconds`, the run's bound that feeds `RuntimeMaxSec`
/// (D784). #379: `bootstrap` is the module list of `--bootstrap` (`BootstrapModules`), the one validated list of the pre-step `install -DskipTests -pl <modules> -am`; it is not part of `mavenArguments()`, which is the main run's alone. The design never says the Offer's `deadline` is the same value (it reads as the queue's expiry, D773, D934), so the
/// run deadline is a field of its own (MARKED GUESSES: seconds, optional, positive; the design names no unit, default or bound).
/// #550: the `args` of a `script` are not Maven's: the first is the file's path in the commit (`ScriptFile`), the rest its argv, so no rule that reads Maven arguments reads them.
public record Spec(String repo,
                   String sha,
                   JobKind kind,
                   List<String> args,
                   List<String> tests,
                   List<String> its,
                   Option<Integer> memGiB,
                   int repeat,
                   boolean fresh,
                   List<String> mutantIds,
                   boolean exclusive,
                   NetMode net,
                   Option<Integer> runDeadlineSeconds,
                   Option<List<String>> bootstrap) {
    /// D_max, the longest run deadline an agent accepts (C-V2-GC-LIMITS (c)): the one source the agent's admission and the CLI's `--deadline` check read, so the CLI refuses at submit
    /// what every agent of this build refuses at the offer (`run-deadline-over-max`). [guess: 24 hours, the longest legitimate v1 run; settle: CTO from the v1 queue]
    public static final int RUN_DEADLINE_MAX_SECONDS = 24 * 60 * 60;
    private static final long GIB = 1L<< 30;
    private static final Pattern SHA = Pattern.compile("^[0-9a-f]{40}$");
    private static final Pattern REPO = Pattern.compile("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$");
    private static final Pattern SELECTION = Pattern.compile("^[\\w$.*]+(#[\\w$*]+)?$");
    private static final Set<String> SELECTOR_PROPERTIES = Set.of("test", "it.test");
    private static final Set<String> REPO_LOCAL_PROPERTIES = Set.of("maven.repo.local");
    private static final Cause MISSING_PART = Malformed.malformed("spec", "a part is missing");

    public Spec(String repo,
                String sha,
                JobKind kind,
                List<String> args,
                List<String> tests,
                List<String> its,
                Option<Integer> memGiB,
                int repeat,
                boolean fresh,
                List<String> mutantIds,
                boolean exclusive,
                NetMode net,
                Option<Integer> runDeadlineSeconds,
                Option<List<String>> bootstrap) {
        readable(raw(repo,
                     sha,
                     kind,
                     args,
                     tests,
                     its,
                     memGiB,
                     repeat,
                     fresh,
                     mutantIds,
                     exclusive,
                     net,
                     runDeadlineSeconds,
                     bootstrap)).unwrap();
        args = List.copyOf(args);
        tests = List.copyOf(tests);
        its = List.copyOf(its);
        mutantIds = List.copyOf(mutantIds);
        bootstrap = bootstrap.map(List::copyOf);
        this.repo = repo;
        this.sha = sha;
        this.kind = kind;
        this.args = args;
        this.tests = tests;
        this.its = its;
        this.memGiB = memGiB;
        this.repeat = repeat;
        this.fresh = fresh;
        this.mutantIds = mutantIds;
        this.exclusive = exclusive;
        this.net = net;
        this.runDeadlineSeconds = runDeadlineSeconds;
        this.bootstrap = bootstrap;
        Components.nonNull(this);
    }

    /// A spec that has passed every check `parse` makes but the host's budget; the factory for a spec whose parts are already
    /// typed.
    public static Result<Spec> spec(String repo,
                                    String sha,
                                    JobKind kind,
                                    List<String> args,
                                    List<String> tests,
                                    List<String> its,
                                    Option<Integer> memGiB,
                                    int repeat,
                                    boolean fresh,
                                    List<String> mutantIds,
                                    boolean exclusive,
                                    NetMode net,
                                    Option<Integer> runDeadlineSeconds,
                                    Option<List<String>> bootstrap) {
        return admissible(raw(repo,
                              sha,
                              kind,
                              args,
                              tests,
                              its,
                              memGiB,
                              repeat,
                              fresh,
                              mutantIds,
                              exclusive,
                              net,
                              runDeadlineSeconds,
                              bootstrap)).map(_ -> new Spec(repo,
                                                            sha,
                                                            kind,
                                                            args,
                                                            tests,
                                                            its,
                                                            memGiB,
                                                            repeat,
                                                            fresh,
                                                            mutantIds,
                                                            exclusive,
                                                            net,
                                                            runDeadlineSeconds,
                                                            bootstrap));
    }

    /// A spec with no bootstrap: the shape every spec had before `--bootstrap` (#379).
    public static Result<Spec> spec(String repo,
                                    String sha,
                                    JobKind kind,
                                    List<String> args,
                                    List<String> tests,
                                    List<String> its,
                                    Option<Integer> memGiB,
                                    int repeat,
                                    boolean fresh,
                                    List<String> mutantIds,
                                    boolean exclusive,
                                    NetMode net,
                                    Option<Integer> runDeadlineSeconds) {
        return spec(repo,
                    sha,
                    kind,
                    args,
                    tests,
                    its,
                    memGiB,
                    repeat,
                    fresh,
                    mutantIds,
                    exclusive,
                    net,
                    runDeadlineSeconds,
                    Option.none());
    }

    /// VR4 and the shape checks. `memTotalBytes` is the target host's `MemTotal`: `--mem` is refused above `0.75·MemTotal`.
    public static Result<Spec> parse(RawSpec raw, long memTotalBytes) {
        return refusals(raw, memTotalBytes).flatMap(Spec::shaped);
    }

    /// THE rule for whether a ticket's findings are required (C-SEAL-FINDINGS-A): the spec expects them when its unit writes reports, that is when its
    /// arguments run the test phase or a test goal (`Arguments.runsTests`), whatever its kind, or when it is a mutate (a mutate's verdict is its
    /// tests'; MARKED GUESS: always, so a mutate never passes by omission). A ticket whose spec is not known expects them: nothing passes by omission.
    /// A `script` (#550) expects none, whatever its arguments read like: its exit code is its whole result.
    /// The one function every reader calls: `Sealer.expected` (what the seal records) and `TicketRecord.lacksRequiredFindings` (what the verdict reads).
    public static boolean expectsFindings(Option<Spec> spec) {
        return spec.map(Spec::writesFindings)
                   .or(true);
    }

    private boolean writesFindings() {
        return switch (kind) {
            case MUTATE -> true;
            case BUILD, EXEC -> Arguments.arguments(args).runsTests();
            case SCRIPT -> false;
        };
    }

    /// This spec, if a command line may still be made of it (#556): the argument, selection, bootstrap and run-deadline refusals, and a script's own (#550).
    /// A stored spec is read without them, so the reader that runs one asks here. Two submit rules are not
    /// part of it: mutant ids reach no command line, and `repeat` reaches one (`--runs`) only as a positive number, which every spec holds.
    public Result<Spec> commandChecked() {
        return hostFree(raw(repo,
                            sha,
                            kind,
                            args,
                            tests,
                            its,
                            memGiB,
                            repeat,
                            fresh,
                            mutantIds,
                            exclusive,
                            net,
                            runDeadlineSeconds,
                            bootstrap)).flatMap(found -> Result.all(selectionList("tests", tests),
                                                                    selectionList("its", its),
                                                                    bootstrapModules(found),
                                                                    runDeadline(runDeadlineSeconds),
                                                                    scriptFits(kind, found)).map((_, _, _, _, _) -> this));
    }

    public Selection selection() {
        return Selection.selection(tests, its);
    }

    /// The Maven arguments of the job: the caller's `args`, then the selection of each plugin written by the one writer. A `script` has none (#550).
    public List<String> mavenArguments() {
        return kind == JobKind.SCRIPT
               ? List.of()
               : Stream.concat(args.stream(),
                               selection().arguments().stream())
                       .toList();
    }

    /// Whether `text` is a repository name, `owner/name`.
    public static boolean isRepository(String text) {
        return REPO.matcher(text).matches();
    }

    /// This spec for the same repository spelled `spelling` (#565).
    public Spec withRepo(String spelling) {
        return new Spec(spelling,
                        sha,
                        kind,
                        args,
                        tests,
                        its,
                        memGiB,
                        repeat,
                        fresh,
                        mutantIds,
                        exclusive,
                        net,
                        runDeadlineSeconds,
                        bootstrap);
    }

    /// VR8's key: `none` for `--fresh`, `--repeat`, `mutate` and `exec`, which never dedup. The normal form of the spec sorts
    /// and de-duplicates each selection list (their order is not meaning) and keeps `args` in the caller's order. `pin` is the
    /// host the submit is pinned to, if any: it is part of the key (#493), so the one derivation cannot be called without it.
    public Option<DedupKey> dedupKey(String agentVersion, Option<String> pin) {
        return Option.option(this)
                     .filter(Spec::dedupable)
                     .map(spec -> DedupKey.dedupKey(spec, agentVersion, pin));
    }

    private boolean dedupable() {
        return ! fresh
               && repeat == 1
               && kind == JobKind.BUILD;
    }

    private static boolean mutantIdsFit(JobKind kind, List<String> ids) {
        return kind == JobKind.MUTATE
               ? !ids.isEmpty()
                 && ids.stream()
                       .distinct()
                       .count() == ids.size()
                 && ids.stream()
                       .noneMatch(id -> id.isEmpty() || hasWhitespace(id))
               : ids.isEmpty();
    }

    private static Result<RawSpec> refusals(RawSpec raw, long memTotalBytes) {
        return complete(raw).flatMap(Spec::hostFree)
                       .filter(refused(BUDGET_OVER_SCORE_BOUND),
                               r -> withinScoreBound(r.memGiB(),
                                                     memTotalBytes));
    }

    /// The refusals that need nothing from the host, in VR4's order. Every way into a `Spec` makes them. A token with whitespace
    /// is no token, and a token the table does not classify is no option, value, phase or goal: both are refused before any rule
    /// reads a definition, a phase or a goal, so no rule ever reads an argument list it could not classify. A build that names no phase and no goal runs nothing and is refused last.
    /// The arguments of a `script` are its own (#550), so only the whitespace rule reads them.
    private static Result<RawSpec> hostFree(RawSpec raw) {
        return success(raw).filter(refused(WHITESPACE_ARGUMENT),
                                   Spec::noWhitespace)
                      .flatMap(Spec::ownOrMavenArguments);
    }

    private static Result<RawSpec> ownOrMavenArguments(RawSpec raw) {
        return JobKind.SCRIPT.text().equals(raw.kind())
               ? success(raw)
               : mavenArgumentsFit(raw);
    }

    private static Result<RawSpec> mavenArgumentsFit(RawSpec raw) {
        return success(raw).filter(refused(UNKNOWN_ARGUMENT),
                                   r -> Arguments.arguments(r.args()).allClassified())
                      .filter(refused(RAW_SELECTOR),
                              r -> !Arguments.arguments(r.args()).defines(SELECTOR_PROPERTIES))
                      .filter(refused(RAW_REPO_LOCAL),
                              r -> !Arguments.arguments(r.args()).defines(REPO_LOCAL_PROPERTIES))
                      .filter(refused(REPEATED_TEST_GOAL),
                              r -> Arguments.arguments(r.args()).runsTestsAtMostOnce())
                      .filter(refused(NO_PHASE_OR_GOAL),
                              r -> !JobKind.BUILD.text().equals(r.kind()) || Arguments.arguments(r.args()).namesPhaseOrGoal());
    }

    /// A raw spec with a part missing (a null, or a null in a list) is malformed, never a NullPointerException.
    private static Result<RawSpec> complete(RawSpec raw) {
        return Verify.ensure(raw, Verify.Is::notNull, MISSING_PART).filter(MISSING_PART, Spec::nothingMissing);
    }

    private static boolean nothingMissing(RawSpec raw) {
        return Stream.of(raw.repo(),
                         raw.sha(),
                         raw.kind(),
                         raw.args(),
                         raw.tests(),
                         raw.its(),
                         raw.memGiB(),
                         raw.mutantIds(),
                         raw.net(),
                         raw.runDeadlineSeconds(),
                         raw.bootstrap())
                     .allMatch(Objects::nonNull) && Stream.of(raw.args(),
                                                              raw.tests(),
                                                              raw.its(),
                                                              raw.mutantIds(),
                                                              raw.bootstrap().or(List.of()))
                                                          .flatMap(List::stream)
                                                          .noneMatch(Objects::isNull);
    }

    private static boolean noWhitespace(RawSpec raw) {
        return Stream.of(raw.args(),
                         raw.tests(),
                         raw.its())
                     .flatMap(List::stream)
                     .noneMatch(Spec::hasWhitespace);
    }

    private static boolean hasWhitespace(String text) {
        return text.chars()
                   .anyMatch(Character::isWhitespace);
    }

    /// What the lane asked for, in bytes: `--mem`, or the default of the kind. A ticket may be booked below it (temper#576).
    public long asked() {
        return memGiB.map(gib -> (long) gib << 30)
                     .or(kind.defaultBudget());
    }

    private static boolean withinScoreBound(Option<Integer> memGiB, long memTotalBytes) {
        return memGiB.map(gib -> gib * GIB * 4 <= memTotalBytes * 3)
                     .or(true);
    }

    private static Result<Spec> shaped(RawSpec raw) {
        return wellFormed(raw).flatMap(kind -> typed(raw, kind));
    }

    /// The net text of a raw spec that `wellFormed` has passed, read as its type; the one place a raw spec becomes a `Spec`.
    private static Result<Spec> typed(RawSpec raw, JobKind kind) {
        return netMode(raw).map(net -> new Spec(raw.repo(),
                                                raw.sha(),
                                                kind,
                                                raw.args(),
                                                raw.tests(),
                                                raw.its(),
                                                raw.memGiB(),
                                                raw.repeat(),
                                                raw.fresh(),
                                                raw.mutantIds(),
                                                raw.exclusive(),
                                                net,
                                                raw.runDeadlineSeconds(),
                                                raw.bootstrap()));
    }

    /// Everything `parse` checks but the budget, on the raw parts: what `spec` asks.
    private static Result<JobKind> admissible(RawSpec raw) {
        return complete(raw).flatMap(Spec::hostFree)
                       .flatMap(Spec::wellFormed);
    }

    /// #556: all the type needs to exist, so all the constructor and the JSON read ask: no missing part, the repo and sha patterns and a
    /// positive repeat. Every other refusal is made at submit only (`parse`, `spec`), so a rule a later release adds there never
    /// makes a stored spec unreadable.
    private static Result<RawSpec> readable(RawSpec raw) {
        return complete(raw).flatMap(found -> Result.all(matching("repo",
                                                                  found.repo(),
                                                                  REPO),
                                                         matching("sha",
                                                                  found.sha(),
                                                                  SHA),
                                                         positive("repeat",
                                                                  found.repeat()))
                                                    .map((_, _, _) -> found));
    }

    private static Result<JobKind> wellFormed(RawSpec raw) {
        return Result.all(matching("repo",
                                   raw.repo(),
                                   REPO),
                          matching("sha",
                                   raw.sha(),
                                   SHA),
                          JobKind.jobKind(raw.kind()).mapError(cause -> malformed("kind",
                                                                                  cause.message())),
                          selectionList("tests",
                                        raw.tests()),
                          selectionList("its",
                                        raw.its()),
                          positive("repeat",
                                   raw.repeat()),
                          memory(raw.memGiB()),
                          netMode(raw),
                          runDeadline(raw.runDeadlineSeconds()),
                          bootstrapModules(raw))
                     .flatMap((_, _, kind, _, _, _, _, _, _, _) -> Verify.ensure(raw.mutantIds(),
                                                                                 ids -> mutantIdsFit(kind, ids),
                                                                                 malformed("mutantIds",
                                                                                           "a mutate spec lists its distinct mutant ids without whitespace; no other kind lists any"))
                                                                         .flatMap(_ -> repeatFits(kind,
                                                                                                  raw.repeat()))
                                                                         .flatMap(_ -> scriptFits(kind, raw))
                                                                         .map(_ -> kind));
    }

    private static Result<RawSpec> scriptFits(JobKind kind, RawSpec raw) {
        return kind == JobKind.SCRIPT
               ? scriptShape(raw)
               : success(raw);
    }

    /// #550: a script names its file first and runs it once, with a budget and a run deadline of its own; it runs no Maven, so it has no test selection.
    /// MARKED GUESS: the server refuses all of it too, not the CLI alone.
    private static Result<RawSpec> scriptShape(RawSpec raw) {
        return ScriptFile.arguments(raw.args())
                         .map(_ -> raw)
                         .filter(malformed("tests", "a script has no test selection"),
                                 r -> r.tests()
                                       .isEmpty() && r.its()
                                                      .isEmpty())
                         .filter(malformed("repeat",
                                           "a script runs once, so --repeat is refused on it; only a build repeats"),
                                 r -> r.repeat() == 1)
                         .filter(malformed("mem", "a script names its memory"),
                                 r -> r.memGiB()
                                       .isPresent())
                         .filter(malformed("runDeadlineSeconds", "a script names its run deadline"),
                                 r -> r.runDeadlineSeconds()
                                       .isPresent());
    }

    /// #524: a mutate builds the control and each mutant once, so a repeat above one would claim evidence the run does not hold; refused by name
    /// (refuse over honour: the record has no per-phase run counts, a new format surface). `build` takes any positive repeat.
    private static Result<Integer> repeatFits(JobKind kind, int repeat) {
        return Verify.ensure(repeat,
                             count -> kind != JobKind.MUTATE || count == 1,
                             malformed("repeat",
                                       "a mutate builds the control and each mutant once, so --repeat is refused on it; only a build repeats"));
    }

    private static RawSpec raw(String repo,
                               String sha,
                               JobKind kind,
                               List<String> args,
                               List<String> tests,
                               List<String> its,
                               Option<Integer> memGiB,
                               int repeat,
                               boolean fresh,
                               List<String> mutantIds,
                               boolean exclusive,
                               NetMode net,
                               Option<Integer> runDeadlineSeconds,
                               Option<List<String>> bootstrap) {
        return RawSpec.rawSpec(repo,
                               sha,
                               Option.option(kind).fold(() -> null, JobKind::text),
                               args,
                               tests,
                               its,
                               memGiB,
                               repeat,
                               fresh,
                               mutantIds,
                               exclusive,
                               Option.option(net).fold(() -> null, NetMode::text),
                               runDeadlineSeconds,
                               bootstrap);
    }

    private static Result<String> matching(String field, String value, Pattern pattern) {
        return Verify.ensure(value, Verify.Is::matches, pattern, malformed(field, "does not match " + pattern.pattern()));
    }

    private static Result<List<String>> selectionList(String field, List<String> entries) {
        return Result.allOf(entries.stream().map(entry -> matching(field, entry, SELECTION)).toList());
    }

    private static Result<Integer> positive(String field, int value) {
        return Verify.ensure(value, Verify.Is::positive, malformed(field, "must be positive"));
    }

    private static Result<Option<Integer>> memory(Option<Integer> memGiB) {
        return Verify.ensureOption(memGiB, Verify.Is::positive, malformed("mem", "must be positive"));
    }

    /// The run's bound, `RuntimeMaxSec` of D784 (not the Offer's `deadline`, the queue's expiry, D773 and D934): absent or at least one.
    private static Result<Option<Integer>> runDeadline(Option<Integer> seconds) {
        return Verify.ensureOption(seconds, Verify.Is::positive, malformed("runDeadlineSeconds", "must be positive"));
    }

    /// #379: the modules of `--bootstrap` (`BootstrapModules`, the one rule the CLI applies too): absent, or a non-empty list of valid entries; only a `build` has a pre-step.
    private static Result<Option<List<String>>> bootstrapModules(RawSpec raw) {
        return raw.bootstrap()
                  .fold(() -> success(Option.<List<String>> none()),
                        modules -> bootstrapOf(raw.kind(),
                                               modules));
    }

    private static Result<Option<List<String>>> bootstrapOf(String kind, List<String> modules) {
        return Verify.ensure(modules,
                             listed -> !listed.isEmpty() && JobKind.BUILD.text().equals(kind),
                             malformed(BootstrapModules.FIELD,
                                       "a build lists at least one module; no other kind has a bootstrap"))
                     .flatMap(listed -> Result.allOf(listed.stream().map(BootstrapModules::module).toList()))
                     .map(Option::some);
    }

    private static Result<NetMode> netMode(RawSpec raw) {
        return NetMode.netMode(raw.net()).mapError(cause -> malformed("net", cause.message()));
    }

    private static Malformed malformed(String field, String reason) {
        return Malformed.malformed(field, reason);
    }
}
