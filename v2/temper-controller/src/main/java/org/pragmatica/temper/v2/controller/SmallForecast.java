package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.Arguments;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.Spec;


/// Whether a ticket is expected to be small and short enough for the extra slot of a host (temper#624).
public sealed interface SmallForecast {
    /// The largest booked budget the slot takes.
    long BUDGET_LIMIT = 6L<< 30;
    /// A shape whose median run is shorter than this is short.
    int SHORT_SECONDS = 300;
    /// The most test classes a build without a history may name and still be expected to be short.
    int FEW_TESTS = 3;
    /// The runs of a shape the median is taken over.
    int RUNS = 20;

    /// `medianSeconds` is the median run time of the shape's newest runs, none when the shape has no run: then the spec alone decides.
    static boolean small(Spec spec, long budget, Option<Double> medianSeconds) {
        return eligible(spec, budget) && medianSeconds.map(seconds -> seconds < SHORT_SECONDS)
                                                      .or(() -> shortBySpec(spec));
    }

    private static boolean eligible(Spec spec, long budget) {
        return budget <= BUDGET_LIMIT
               && !spec.exclusive()
               && (spec.kind() == JobKind.BUILD || spec.kind() == JobKind.MUTATE);
    }

    private static boolean shortBySpec(Spec spec) {
        return spec.kind() == JobKind.BUILD
               && spec.its()
                      .isEmpty()
               && (fewTests(spec) || bareTestCompile(spec));
    }

    private static boolean fewTests(Spec spec) {
        return ! spec.tests()
                     .isEmpty() && spec.tests()
                                       .size() <= FEW_TESTS;
    }

    private static boolean bareTestCompile(Spec spec) {
        var arguments = Arguments.arguments(spec.args());

        return spec.tests()
                   .isEmpty()
               && arguments.phases()
                           .equals(List.of("test-compile"))
               && arguments.goals()
                           .isEmpty();
    }

    record unused() implements SmallForecast {}
}
