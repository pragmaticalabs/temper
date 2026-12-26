package org.pragmatica.temper.v2.protocol;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;

import static org.assertj.core.api.Assertions.assertThat;

/// #539: the block's `killers` is additive evidence. An older record without it still reads (empty killers), a mutant keeps five
/// killers, the expected ones first and never cut, and no verdict rule reads it.
class MutantKillersTest {
    private static final JsonMapper MAPPER = ProtocolJson.mapper();

    @Test
    void aBlockWithoutKillers_stillReads_andItsKillersAreEmpty() {
        var block = MAPPER.readString("{\"rows\":{\"m1\":\"RED\",\"m2\":\"SURVIVED\"}}", MutateBlock.class).unwrap();

        assertThat(block.rows()).containsOnlyKeys("m1", "m2");
        assertThat(block.killers().isPresent()).isFalse();
        assertThat(block.killersOf("m1")).isEmpty();
    }

    @Test
    void aBlockWithKillers_isWrittenAndReadBack() {
        var block = MutateBlock.mutateBlock(List.of(MutantRow.sealedRow("m1", MutantOutcome.RED, List.of("a.A#t")),
                                                    MutantRow.mutantRow("m2", MutantOutcome.SURVIVED))).unwrap();
        var json = MAPPER.writeAsString(block).unwrap();

        assertThat(json).contains("\"killers\":");
        assertThat(MAPPER.readString(json, MutateBlock.class).unwrap().killersOf("m1")).containsExactly("a.A#t");
        assertThat(block.killersOf("m2")).as("a survivor carries []").isEmpty();
    }

    /// Order marked: the failures distinct and sorted lexicographically, then the first five, so the same failures always keep the same five.
    @Test
    void aMutantWithSevenFailures_keepsTheFirstFiveInLexicographicOrder() {
        var failures = IntStream.rangeClosed(1, 7).mapToObj(i -> "a.T#m" + (8 - i)).toList();
        var row = MutantRow.mutantRow("m1", MutantOutcome.RED, failures, _ -> false);

        assertThat(row.killers()).containsExactly("a.T#m1", "a.T#m2", "a.T#m3", "a.T#m4", "a.T#m5");
        assertThat(MutantRow.mutantRow("m1", MutantOutcome.RED, List.of("a.T#x", "a.T#x"), _ -> false).killers()).containsExactly("a.T#x");
    }

    @Test
    void theExpectedFailures_comeFirst_andTheOthersFillTheRest() {
        var failures = List.of("a.T#m1", "a.T#m2", "a.T#m3", "a.T#m4", "a.T#m5", "a.T#m6", "z.T#wanted");
        var row = MutantRow.mutantRow("m1", MutantOutcome.RED, failures, "z.T#wanted"::equals);

        assertThat(row.killers()).containsExactly("z.T#wanted", "a.T#m1", "a.T#m2", "a.T#m3", "a.T#m4");
    }

    @Test
    void moreExpectedFailuresThanTheLimit_areAllKept() {
        var expected = IntStream.rangeClosed(1, 7).mapToObj(i -> "z.T#w" + i).toList();
        var failures = Stream.concat(Stream.of("a.T#other"), expected.stream()).toList();
        var row = MutantRow.mutantRow("m1", MutantOutcome.RED, failures, expected::contains);

        assertThat(row.killers()).containsExactlyElementsOf(expected);
    }

    @Test
    void noVerdictOrExitCode_dependsOnKillers() {
        var rows = Map.of("m1", MutantOutcome.RED, "m2", MutantOutcome.SURVIVED);
        var bare = MutateBlock.mutateBlock(rows);
        var loaded = new MutateBlock(rows, Option.some(Map.of("m1", List.of("a.A#t"), "m2", List.of("b.B#u"))));

        for (var exit : List.of(0, 12, 16)) {
            var plain = VerdictRules.verdict(Rec.rec().spec(Specs.mutate()).exited(exit).mutate(bare).build()).unwrap();
            var withKillers = VerdictRules.verdict(Rec.rec().spec(Specs.mutate()).exited(exit).mutate(loaded).build()).unwrap();

            assertThat(withKillers.text()).as("verdict at exit " + exit).isEqualTo(plain.text());
            assertThat(ExitCodes.exitCode(withKillers)).isEqualTo(ExitCodes.exitCode(plain));
        }
    }
}
