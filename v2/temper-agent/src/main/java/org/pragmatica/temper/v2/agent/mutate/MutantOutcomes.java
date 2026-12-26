package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.mutate.Bound.Reading;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;


/// MU3 (D1290-1294), the outcome of one mutant that was built and run: an OOM first (not test evidence), then the CPU/wall bound,
/// then a compile error, then the credit rule, then the test results. `APPLY_INVALID` and a `NOT_RUN` that no build ever
/// started are the driver's, not decided here.
public sealed interface MutantOutcomes {
    static MutantOutcome classify(OwnRun run, List<String> expect, boolean oom, Reading bound) {
        if (oom) {
            return MutantOutcome.OOM;
        }

        return switch (bound) {
            case TIMEOUT -> MutantOutcome.TIMEOUT;
            case TIMEOUT_WALL -> MutantOutcome.TIMEOUT_WALL;
            case WITHIN -> measured(run, expect);
        };
    }

    static MutantOutcome measured(OwnRun run, List<String> expect) {
        if (run.compileError()) {
            return MutantOutcome.COMPILE_ERROR;
        }

        return credited(run, expect)
               ? verdict(run, expect)
               : uncredited(run);
    }

    /// Each expected class has more than 0 testcases in this mutant's own run; no expected class at all credits nothing.
    static boolean credited(OwnRun run, List<String> expect) {
        return ! expect.isEmpty() && expect.stream()
                                           .map(TestId::parse)
                                           .allMatch(expected -> ranTestcases(run, expected));
    }

    /// The classes of the expected entries that ran no testcase, each once: what a red control names when it is not credited.
    static List<String> unran(OwnRun run, List<String> expect) {
        return expect.stream()
                     .map(TestId::parse)
                     .filter(expected -> !ranTestcases(run, expected))
                     .map(TestId::className)
                     .distinct()
                     .toList();
    }

    static boolean ranTestcases(OwnRun run, TestId expected) {
        return run.testcasesByClass()
                  .entrySet()
                  .stream()
                  .anyMatch(entry -> entry.getValue() > 0 && expected.coversClass(entry.getKey()));
    }

    static MutantOutcome uncredited(OwnRun run) {
        return ! run.built() && run.failures()
                                   .isEmpty()
               ? MutantOutcome.BUILD_FAIL
               : MutantOutcome.NOT_RUN;
    }

    static MutantOutcome verdict(OwnRun run, List<String> expect) {
        if (run.failures().isEmpty()) {
            return run.built()
                   ? MutantOutcome.SURVIVED
                   : MutantOutcome.BUILD_FAIL;
        }

        return run.failures()
                  .stream()
                  .anyMatch(failure -> expected(failure, expect))
               ? MutantOutcome.RED
               : MutantOutcome.KILLED_ELSEWHERE;
    }

    static boolean expected(String failure, List<String> expect) {
        var actual = TestId.parse(failure);

        return expect.stream()
                     .map(TestId::parse)
                     .anyMatch(entry -> entry.covers(actual));
    }

    /// #539: the failing tests of a mutant that was killed (`RED` or `KILLED-ELSEWHERE`), for the row's `killers` (the row caps and
    /// orders them); every other outcome has none, so `SURVIVED` and the no-verdict outcomes carry `[]`.
    static List<String> killers(OwnRun run, MutantOutcome outcome) {
        return outcome == MutantOutcome.RED || outcome == MutantOutcome.KILLED_ELSEWHERE
               ? run.failures()
               : List.of();
    }

    /// The text a `KILLED-ELSEWHERE` outcome carries when a failure is in the class of a method-level `expect` entry but not in its
    /// method: `expected C#m(Path); failed C#m(String)`, the first such pair. Nothing when no failure is that close.
    static Option<String> nearMiss(OwnRun run, List<String> expect) {
        var entries = expect.stream().map(TestId::parse).toList();

        return Option.from(run.failures()
                              .stream()
                              .map(TestId::parse)
                              .flatMap(actual -> entries.stream()
                                                        .filter(entry -> entry.nearlyCovers(actual))
                                                        .map(entry -> "expected " + entry.text()
                                                                     + "; failed " + actual.text()))
                              .findFirst());
    }

    record unused() implements MutantOutcomes {}
}
