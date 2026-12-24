package org.pragmatica.temper.v2.protocol;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// #577: what a finished run reads as, every cell: {own kill, a kill no limit explains (exit 0 only), JVM heap error, neither} x {exit 0, exit not 0} x {no failed test, a failed test} x the four job kinds.
/// A build or a mutate that lost a process to its own limit never reads PASSED; an exec or a script owns its exit code, so its exit 0 stands.
class VerdictTableTest {
    private static final String OWN = "FAILED(oom) oom-own";
    private static final String HOST = "LOST(host-oom) oom";
    private static final String HEAP = "FAILED(oom) oom-jvm";
    private static final String TESTS = "FAILED(tests) product";
    private static final String RC = "FAILED(rc) product";
    private static final String CONTROL = "FAILED(control-red) product";
    private static final String PASSED = "PASSED none";

    /// Event, exit code, failed tests, then the reading of a build, a mutate, an exec and a script.
    static Stream<Arguments> cells() {
        return Stream.of(row("kill", 0, 0, OWN, OWN, PASSED, PASSED),
                         row("kill", 0, 3, OWN, OWN, TESTS, TESTS),
                         row("kill", 1, 0, OWN, OWN, OWN, OWN),
                         row("kill", 1, 3, OWN, OWN, OWN, OWN),
                         row("other", 0, 0, HOST, HOST, PASSED, PASSED),
                         row("other", 0, 3, TESTS, TESTS, TESTS, TESTS),
                         row("heap", 0, 0, PASSED, PASSED, PASSED, PASSED),
                         row("heap", 0, 3, TESTS, TESTS, TESTS, TESTS),
                         row("heap", 1, 0, HEAP, HEAP, HEAP, HEAP),
                         row("heap", 1, 3, HEAP, HEAP, HEAP, HEAP),
                         row("none", 0, 0, PASSED, PASSED, PASSED, PASSED),
                         row("none", 0, 3, TESTS, TESTS, TESTS, TESTS),
                         row("none", 1, 0, RC, RC, RC, RC),
                         row("none", 1, 3, TESTS, TESTS, TESTS, TESTS))
                     .flatMap(cells -> cells);
    }

    private static Stream<Arguments> row(String event, int rc, int failed, String build, String mutate, String exec, String script) {
        return Stream.of(Arguments.of(event, rc, failed, "build", build),
                         Arguments.of(event, rc, failed, "mutate", mutate),
                         Arguments.of(event, rc, failed, "exec", exec),
                         Arguments.of(event, rc, failed, "script", script));
    }

    private static Spec spec(String kind) {
        return switch (kind) {
            case "build" -> Specs.buildVerify();
            case "mutate" -> Specs.mutate();
            case "exec" -> Specs.execVerify();
            default -> Specs.script();
        };
    }

    private static Rec after(String event, Rec rec) {
        return switch (event) {
            case "kill" -> rec.window(WindowKills.OWN).ownOomKill(1);
            case "other" -> rec.window(WindowKills.OTHER).ownOomKill(1);
            case "heap" -> rec.cause("oom-jvm; java.lang.OutOfMemoryError");
            default -> rec;
        };
    }

    private static String read(Rec rec) {
        var record = rec.build();
        var verdict = VerdictRules.verdict(record).unwrap();

        return verdict.text() + " " + CauseTable.cause(record, verdict).text();
    }

    @ParameterizedTest(name = "{0}, exit {1}, {2} failed, {3}: {4}")
    @MethodSource("cells")
    void everyCellOfTheTable(String event, int rc, int failed, String kind, String expected) {
        assertThat(read(after(event, Rec.rec().spec(spec(kind)).exited(rc).testcases(40, failed)))).isEqualTo(expected);
    }

    /// Exit 16 is the mutate driver's own word for a control that is not green; a kill or a heap error in the control comes before it.
    @Test
    void aMutateControlThatIsNotGreen() {
        assertThat(read(after("kill", Rec.rec().spec(Specs.mutate()).exited(16).testcases(40, 0)))).isEqualTo(OWN);
        assertThat(read(after("heap", Rec.rec().spec(Specs.mutate()).exited(16).testcases(40, 0)))).isEqualTo(HEAP);
        assertThat(read(Rec.rec().spec(Specs.mutate()).exited(16).testcases(40, 0))).isEqualTo(CONTROL);
    }

    private static Rec oomRow() {
        return Rec.rec().spec(Specs.mutate()).exited(15).testcases(0, 0).mutate(MutateBlock.mutateBlock(Map.of("m1", MutantOutcome.OOM)));
    }

    /// A mutant that ran out of memory was not checked: the run is neither PASSED nor complete.
    @Test
    void aMutantThatRanOutOfMemory_isNeverPassedNorComplete() {
        assertThat(List.of(read(after("kill", oomRow())), read(oomRow().cause("oom-jvm; m1")), read(oomRow()))).containsExactly(OWN, HEAP, RC);
        assertThat(MutateBlock.completeness(Specs.mutate(), MutateBlock.mutateBlock(Map.of("m1", MutantOutcome.OOM))).unwrap()).isNotInstanceOf(MutateBlock.MutateStatus.Complete.class);
    }
}
