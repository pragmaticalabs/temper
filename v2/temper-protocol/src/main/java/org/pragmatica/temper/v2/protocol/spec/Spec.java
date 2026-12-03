package org.pragmatica.temper.v2.protocol.spec;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.protocol.spec.SpecError.Malformed;

import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.BUDGET_OVER_SCORE_BOUND;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.RAW_REPO_LOCAL;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.RAW_SELECTOR;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.REPEATED_TEST_GOAL;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.WHITESPACE_ARGUMENT;
import static org.pragmatica.temper.v2.protocol.spec.SpecError.Refused.refused;


/// The parsed, immutable spec of a ticket (VR1: immutable since submit). Every way in applies the same checks: VR4's
/// refusals in one fixed order (raw selector, raw repo-local, repeated test goal, whitespace), then the shape. `parse` adds the
/// one check that needs the host (the budget, `0.75·MemTotal`), between the refusals and the shape; the canonical constructor
/// and `spec` make the host-free checks and nothing else. A constructor has no failure channel but an exception; the JSON read
/// turns it into a typed failure.
/// A selection is structured: `tests` and `its` are lists of classes and methods, and `mavenArguments()` is the only place
/// that writes `-Dtest`, `-Dit.test` and the failIfNoSpecifiedTests flags.
public record Spec(String repo,
                   String sha,
                   JobKind kind,
                   List<String> args,
                   List<String> tests,
                   List<String> its,
                   Option<Integer> memGiB,
                   int repeat,
                   boolean fresh,
                   List<String> mutantIds) {
    private static final long GIB = 1L<< 30;
    private static final Pattern SHA = Pattern.compile("^[0-9a-f]{40}$");
    private static final Pattern REPO = Pattern.compile("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$");
    private static final Pattern SELECTION = Pattern.compile("^[\\w$.*]+(#[\\w$*]+)?$");

    private static final Set<String> TEST_GOALS = Set.of("test",
                                                         "package",
                                                         "verify",
                                                         "install",
                                                         "integration-test",
                                                         "surefire:test",
                                                         "failsafe:integration-test",
                                                         "failsafe:verify");

    private static final Set<String> SELECTOR_PROPERTIES = Set.of("test", "it.test");
    private static final String REPO_LOCAL_PROPERTY = "maven.repo.local";
    private static final Cause MISSING_PART = Malformed.malformed("spec", "a part is missing");
    private static final String DEFINE_LONG = "--define";
    private static final String DEFINE_LONG_INLINE = "--define=";
    private static final String DEFINE_SHORT = "-D";

    /// The ways a goal is spelled with its plugin: by prefix, by artifactId, with a groupId and a version in front.
    private static final Map<String, String> PLUGINS = Map.of("surefire",
                                                              "surefire",
                                                              "maven-surefire-plugin",
                                                              "surefire",
                                                              "failsafe",
                                                              "failsafe",
                                                              "maven-failsafe-plugin",
                                                              "failsafe");

    public Spec {
        admissible(raw(repo, sha, kind, args, tests, its, memGiB, repeat, fresh, mutantIds)).unwrap();
        args = List.copyOf(args);
        tests = List.copyOf(tests);
        its = List.copyOf(its);
        mutantIds = List.copyOf(mutantIds);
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
                                    List<String> mutantIds) {
        return admissible(raw(repo, sha, kind, args, tests, its, memGiB, repeat, fresh, mutantIds)).map(_ -> new Spec(repo,
                                                                                                                       sha,
                                                                                                                       kind,
                                                                                                                       args,
                                                                                                                       tests,
                                                                                                                       its,
                                                                                                                       memGiB,
                                                                                                                       repeat,
                                                                                                                       fresh,
                                                                                                                       mutantIds));
    }

    /// VR4 and the shape checks. `memTotalBytes` is the target host's `MemTotal`: `--mem` is refused above `0.75·MemTotal`.
    public static Result<Spec> parse(RawSpec raw, long memTotalBytes) {
        return refusals(raw, memTotalBytes).flatMap(Spec::shaped);
    }

    public Selection selection() {
        return Selection.selection(tests, its);
    }

    /// The Maven arguments of the job: the caller's `args`, then the selection of each plugin written by the one writer.
    public List<String> mavenArguments() {
        return Stream.concat(args.stream(),
                             selection().arguments().stream())
                     .toList();
    }

    /// VR8's key: `none` for `--fresh`, `--repeat`, `mutate` and `exec`, which never dedup. The normal form of the spec sorts
    /// and de-duplicates each selection list (their order is not meaning) and keeps `args` in the caller's order.
    public Option<DedupKey> dedupKey(String agentVersion) {
        return Option.option(this)
                     .filter(Spec::dedupable)
                     .map(spec -> DedupKey.dedupKey(spec, agentVersion));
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

    /// The refusals that need nothing from the host, in VR4's order. Every way into a `Spec` makes them.
    private static Result<RawSpec> hostFree(RawSpec raw) {
        return success(raw).filter(refused(RAW_SELECTOR),
                                   r -> noDefinitionOf(r.args(),
                                                       SELECTOR_PROPERTIES))
                           .filter(refused(RAW_REPO_LOCAL),
                                   r -> noDefinitionOf(r.args(),
                                                       Set.of(REPO_LOCAL_PROPERTY)))
                           .filter(refused(REPEATED_TEST_GOAL),
                                   r -> noRepeatedTestGoal(r.args()))
                           .filter(refused(WHITESPACE_ARGUMENT),
                                   Spec::noWhitespace);
    }

    /// A raw spec with a part missing (a null, or a null in a list) is malformed, never a NullPointerException.
    private static Result<RawSpec> complete(RawSpec raw) {
        return Verify.ensure(raw, Verify.Is::notNull, MISSING_PART)
                     .filter(MISSING_PART, Spec::nothingMissing);
    }

    private static boolean nothingMissing(RawSpec raw) {
        return Stream.of(raw.repo(),
                         raw.sha(),
                         raw.kind(),
                         raw.args(),
                         raw.tests(),
                         raw.its(),
                         raw.memGiB(),
                         raw.mutantIds())
                     .allMatch(Objects::nonNull)
               && Stream.of(raw.args(),
                            raw.tests(),
                            raw.its(),
                            raw.mutantIds())
                        .flatMap(List::stream)
                        .noneMatch(Objects::isNull);
    }

    /// True when no argument defines one of the properties, in any of Maven's spellings: `-Dname[=value]`, `-D name[=value]`,
    /// `--define=name[=value]`, `--define name[=value]`. The property is read by its name, never by a prefix of one argument.
    private static boolean noDefinitionOf(List<String> args, Set<String> names) {
        return IntStream.range(0, args.size())
                        .mapToObj(index -> definition(args, index))
                        .flatMap(Option::stream)
                        .map(Spec::propertyName)
                        .noneMatch(names::contains);
    }

    private static Option<String> definition(List<String> args, int index) {
        var arg = args.get(index);

        return arg.startsWith(DEFINE_LONG_INLINE)
               ? some(arg.substring(DEFINE_LONG_INLINE.length()))
               : arg.startsWith(DEFINE_SHORT) && arg.length() > DEFINE_SHORT.length()
                 ? some(arg.substring(DEFINE_SHORT.length()))
                 : separateDefinition(args, index);
    }

    private static Option<String> separateDefinition(List<String> args, int index) {
        var arg = args.get(index);

        return (arg.equals(DEFINE_SHORT) || arg.equals(DEFINE_LONG)) && index + 1 < args.size()
               ? some(args.get(index + 1))
               : Option.none();
    }

    private static String propertyName(String definition) {
        var equals = definition.indexOf('=');

        return equals < 0
               ? definition
               : definition.substring(0, equals);
    }

    private static boolean noRepeatedTestGoal(List<String> args) {
        var goals = args.stream()
                        .flatMap(arg -> testGoal(arg).filter(TEST_GOALS::contains)
                                                     .stream())
                        .toList();

        return goals.size() == goals.stream()
                                    .distinct()
                                    .count();
    }

    /// The goal an argument names, in one spelling whichever way it is written: a phase, or a plugin goal by prefix
    /// (`surefire:test`), by `groupId:artifactId:goal` or by `groupId:artifactId:version:goal`.
    private static Option<String> testGoal(String arg) {
        var parts = arg.split(":");

        return switch (parts.length) {
            case 1 -> some(arg);
            case 2 -> pluginGoal(parts[0], parts[1]);
            case 3, 4 -> pluginGoal(parts[1], parts[parts.length - 1]);
            default -> Option.none();
        };
    }

    private static Option<String> pluginGoal(String plugin, String goal) {
        return Option.option(PLUGINS.get(plugin))
                     .map(canonical -> canonical + ":" + goal);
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

    private static boolean withinScoreBound(Option<Integer> memGiB, long memTotalBytes) {
        return memGiB.map(gib -> gib * GIB * 4 <= memTotalBytes * 3)
                     .or(true);
    }

    private static Result<Spec> shaped(RawSpec raw) {
        return wellFormed(raw).map(kind -> new Spec(raw.repo(),
                                                    raw.sha(),
                                                    kind,
                                                    raw.args(),
                                                    raw.tests(),
                                                    raw.its(),
                                                    raw.memGiB(),
                                                    raw.repeat(),
                                                    raw.fresh(),
                                                    raw.mutantIds()));
    }

    /// Everything `parse` checks but the budget, on the raw parts: what the constructor and `spec` ask of every way in.
    private static Result<JobKind> admissible(RawSpec raw) {
        return complete(raw).flatMap(Spec::hostFree)
                            .flatMap(Spec::wellFormed);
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
                          memory(raw.memGiB()))
                     .flatMap((_, _, kind, _, _, _, _) -> Verify.ensure(raw.mutantIds(),
                                                                        ids -> mutantIdsFit(kind, ids),
                                                                        malformed("mutantIds",
                                                                                  "a mutate spec lists its distinct mutant ids without whitespace; no other kind lists any"))
                                                                .map(_ -> kind));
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
                               List<String> mutantIds) {
        return RawSpec.rawSpec(repo,
                               sha,
                               kind == null
                               ? null
                               : kind.text(),
                               args,
                               tests,
                               its,
                               memGiB,
                               repeat,
                               fresh,
                               mutantIds);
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

    private static Malformed malformed(String field, String reason) {
        return Malformed.malformed(field, reason);
    }
}
