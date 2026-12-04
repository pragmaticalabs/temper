package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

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
                                           .map(MutantOutcomes::classPart)
                                           .allMatch(expected -> ranTestcases(run, expected));
    }

    static boolean ranTestcases(OwnRun run, String expected) {
        return run.testcasesByClass()
                  .entrySet()
                  .stream()
                  .anyMatch(entry -> entry.getValue() > 0 && named(entry.getKey(),
                                                                   expected));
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
        return expect.stream()
                     .anyMatch(entry -> entry.contains("#")
                                        ? named(failure, entry)
                                        : named(classPart(failure),
                                                entry));
    }

    static String classPart(String entry) {
        return entry.chars()
                    .takeWhile(character -> character != '#')
                    .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                    .toString();
    }

    /// `name` is `expected` or ends in `.expected`: a simple name matches its fully qualified spelling, never a longer simple
    /// name that merely ends the same way.
    static boolean named(String name, String expected) {
        return name.equals(expected) || name.endsWith("." + expected);
    }

    record unused() implements MutantOutcomes {}
}
