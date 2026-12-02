package org.pragmatica.temper.v2.protocol.spec;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.protocol.spec.SpecError.Malformed;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.BUDGET_OVER_SCORE_BOUND;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.RAW_REPO_LOCAL;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.RAW_SELECTOR;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.REPEATED_TEST_GOAL;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.WHITESPACE_ARGUMENT;
import static org.pragmatica.temper.v2.protocol.spec.SpecError.Refused.refused;


/// The parsed, immutable spec of a ticket (VR1: immutable since submit). `parse` is the only way in: it applies VR4's
/// refusals in one fixed order (raw selector, raw repo-local, repeated test goal, whitespace, budget), then checks the shape.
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
    private static final long GIB = 1L << 30;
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

    private static final List<String> RAW_SELECTOR_PREFIXES = List.of("-Dtest=", "-Dit.test=");
    private static final String RAW_REPO_LOCAL_PREFIX = "-Dmaven.repo.local";

    public Spec {
        args = List.copyOf(args);
        tests = List.copyOf(tests);
        its = List.copyOf(its);
        mutantIds = List.copyOf(mutantIds);
    }

    /// A spec that has passed every check `parse` makes; the factory for a spec whose parts are already typed.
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
        return Verify.ensure(mutantIds,
                             ids -> mutantIdsFit(kind, ids),
                             malformed("mutantIds",
                                       "a mutate spec lists its distinct mutant ids; no other kind lists any")).map(ids -> new Spec(repo,
                                                                                                                                    sha,
                                                                                                                                    kind,
                                                                                                                                    args,
                                                                                                                                    tests,
                                                                                                                                    its,
                                                                                                                                    memGiB,
                                                                                                                                    repeat,
                                                                                                                                    fresh,
                                                                                                                                    ids));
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
                       .noneMatch(String::isBlank)
               : ids.isEmpty();
    }

    private static Result<RawSpec> refusals(RawSpec raw, long memTotalBytes) {
        return success(raw).filter(refused(RAW_SELECTOR),
                                   r -> noArgStartsWith(r.args(),
                                                        RAW_SELECTOR_PREFIXES))
                      .filter(refused(RAW_REPO_LOCAL),
                              r -> noArgStartsWith(r.args(),
                                                   List.of(RAW_REPO_LOCAL_PREFIX)))
                      .filter(refused(REPEATED_TEST_GOAL),
                              r -> noRepeatedTestGoal(r.args()))
                      .filter(refused(WHITESPACE_ARGUMENT),
                              Spec::noWhitespace)
                      .filter(refused(BUDGET_OVER_SCORE_BOUND),
                              r -> withinScoreBound(r.memGiB(),
                                                    memTotalBytes));
    }

    private static boolean noArgStartsWith(List<String> args, List<String> prefixes) {
        return args.stream()
                   .noneMatch(arg -> prefixes.stream()
                                             .anyMatch(arg::startsWith));
    }

    private static boolean noRepeatedTestGoal(List<String> args) {
        return args.stream()
                   .filter(TEST_GOALS::contains)
                   .count() == args.stream()
                                   .filter(TEST_GOALS::contains)
                                   .distinct()
                                   .count();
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
                     .flatMap((repo, sha, kind, tests, its, repeat, mem) -> spec(repo,
                                                                                 sha,
                                                                                 kind,
                                                                                 raw.args(),
                                                                                 tests,
                                                                                 its,
                                                                                 mem,
                                                                                 repeat,
                                                                                 raw.fresh(),
                                                                                 raw.mutantIds()));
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
