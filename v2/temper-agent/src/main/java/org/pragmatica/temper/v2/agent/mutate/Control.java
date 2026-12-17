package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;


/// C-S6-SPLIT G6: the control run decides whether any mutant is built. A control that is not green is `control-red`: no kill is
/// recorded and the ticket's result is that outcome, with its own CLI exit code (S1's table), not `INCOMPLETE`. Green means the
/// build passed, nothing failed and every expected class ran testcases, since a control that does not show the tests ran is no
/// baseline for a SURVIVED (marked guess: legacy bb-mutate refused such a control the same way).
///
/// #457: a red control is one of four legs, and the leg is the cause the record carries (`cause()`): the build did not run
/// (`NotBuilt`, the first Maven error quoted), it did not compile (`Compile`, the first compiler error quoted), a testcase
/// failed (`Failures`, the testcases named), or the build is green but an expected class ran no testcase (`Uncredited`, the
/// classes named: the spec selected nothing there). The verdict and the exit code are the same for all four.
public sealed interface Control {
    Control GREEN = Green.green();
    String SEPARATOR = "; ";
    String NO_QUOTE = "the build log holds no [ERROR] line";
    int NAMED_LIMIT = 10;

    /// The control is the baseline.
    record Green() implements Control {
        public static Green green() {
            return new Green();
        }
    }

    /// The build did not run to its end and compiled nothing wrong: `firstError` is the first Maven error.
    record NotBuilt(String firstError) implements Control {
        public NotBuilt(String firstError) {
            this.firstError = firstError;
            Components.nonNull(this);
        }

        public static NotBuilt notBuilt(String firstError) {
            return new NotBuilt(firstError);
        }
    }

    /// The build stopped at a compiler error: `firstError` is the compiler's first.
    record Compile(String firstError) implements Control {
        public Compile(String firstError) {
            this.firstError = firstError;
            Components.nonNull(this);
        }

        public static Compile compile(String firstError) {
            return new Compile(firstError);
        }
    }

    /// Testcases failed in the control: the `<classname>#<name>` of each.
    record Failures(List<String> testcases) implements Control {
        public Failures(List<String> testcases) {
            this.testcases = List.copyOf(testcases);
            Components.nonNull(this);
        }

        public static Failures failures(List<String> testcases) {
            return new Failures(testcases);
        }
    }

    /// The build is green and nothing failed, but these expected classes ran 0 testcases.
    record Uncredited(List<String> classes) implements Control {
        public Uncredited(List<String> classes) {
            this.classes = List.copyOf(classes);
            Components.nonNull(this);
        }

        public static Uncredited uncredited(List<String> classes) {
            return new Uncredited(classes);
        }
    }

    /// The rows the record may hold: a red control voids every verdict of its run, so none is recorded and each mutant reads as
    /// `NOT-RUN` (MU4). The exit code of that result is S1's table (`ExitCodes`), wired by WP3; this WP pins the outcome and the empty record.
    default List<MutantRow> recordable(List<MutantRow> rows) {
        return switch (this) {
            case Green _ -> rows;
            case NotBuilt _, Compile _, Failures _, Uncredited _ -> List.of();
        };
    }

    /// The cause the record carries: the leg's name first, then `; ` and what it quotes or names (`CauseTable` reads the leading reason). None for a green control.
    default Option<String> cause() {
        return switch (this) {
            case Green _ -> Option.none();
            case NotBuilt notBuilt -> Option.some(TicketCause.CONTROL_NOT_BUILT.text() + SEPARATOR + notBuilt.firstError());
            case Compile compile -> Option.some(TicketCause.CONTROL_COMPILE.text() + SEPARATOR + compile.firstError());
            case Failures failures -> Option.some(TicketCause.CONTROL_FAILURES.text() + SEPARATOR + named(failures.testcases()));
            case Uncredited uncredited -> Option.some(TicketCause.CONTROL_UNCREDITED.text() + SEPARATOR + named(uncredited.classes()));
        };
    }

    private static String named(List<String> names) {
        return names.size() > NAMED_LIMIT
               ? String.join(", ", names.subList(0, NAMED_LIMIT)) + " and " + (names.size() - NAMED_LIMIT) + " more"
               : String.join(", ", names);
    }

    /// The leg of this control run; `log` is read only when the build itself failed. A failing testcase is `Failures` whatever the exit code
    /// (a failed build with failing testcases is a failure of those testcases); a build that failed with none is `Compile` when the log holds a
    /// compiler error and `NotBuilt` otherwise; a green build in which an expected class ran 0 testcases is `Uncredited`.
    static Control of(OwnRun run, List<String> expect, BuildLog log) {
        return ! run.failures()
                    .isEmpty()
               ? Failures.failures(run.failures())
               : unbuilt(run)
                 ? afterBuild(log.errors(), run)
                 : credited(run, expect);
    }

    private static boolean unbuilt(OwnRun run) {
        return ! run.built() || run.compileError();
    }

    private static Control afterBuild(BuildLog.LogErrors errors, OwnRun run) {
        return errors.compile()
                     .isPresent() || run.compileError()
               ? Compile.compile(errors.compile().orElse(errors.first()).or(NO_QUOTE))
               : NotBuilt.notBuilt(errors.first().or(NO_QUOTE));
    }

    private static Control credited(OwnRun run, List<String> expect) {
        return MutantOutcomes.credited(run, expect)
               ? GREEN
               : Uncredited.uncredited(MutantOutcomes.unran(run, expect));
    }
}
