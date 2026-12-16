package org.pragmatica.temper.v2.protocol;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// #414 (C-414-1 parts 2 and 3): `Counts` carries `skipped` per plugin on the wire, a record an older agent sealed (no `skipped`) still reads as
/// zero, and a selection whose testcases all skipped themselves is `EMPTY` by rule 5, like one with no testcase.
class SkippedCountsTest {
    private static final JsonMapper MAPPER = ProtocolJson.mapper();

    private static String decided(Rec rec) {
        return VerdictRules.firstMatch(rec.build()).map(match -> match.rule() + ":" + match.verdict().text()).or("none");
    }

    @Test
    void skipped_survivesTheWireRoundTrip() {
        var wire = "{\"surefire\":{\"testcases\":4,\"failed\":1,\"skipped\":2},\"failsafe\":{\"testcases\":3,\"failed\":0,\"skipped\":3}}";
        var read = MAPPER.readString(wire, Counts.class).unwrap();
        var written = MAPPER.writeAsString(read).unwrap();

        assertThat(written).contains("\"skipped\":2").contains("\"skipped\":3");
        assertThat(MAPPER.readString(written, Counts.class).unwrap()).isEqualTo(read);
    }

    /// Read compatibility alone: a record an older agent sealed has no `skipped`, and it still reads (true before and after #414).
    @Test
    void anOlderAgentsCounts_withoutSkipped_stillRead() {
        var old = "{\"surefire\":{\"testcases\":4,\"failed\":1},\"failsafe\":{\"testcases\":3,\"failed\":0}}";

        assertThat(MAPPER.readString(old, Counts.class).isSuccess()).isTrue();
    }

    /// What is new: the missing `skipped` is zero, and the counts write it.
    @Test
    void anOlderAgentsCounts_readSkippedAsZero() {
        var old = "{\"surefire\":{\"testcases\":4,\"failed\":1},\"failsafe\":{\"testcases\":3,\"failed\":0}}";

        assertThat(MAPPER.writeAsString(MAPPER.readString(old, Counts.class).unwrap()).unwrap()).contains("\"skipped\":0");
    }

    /// Only `skipped` has a default: a count with no `failed` or no `testcases` is still refused.
    @Test
    void aCountMissingAnotherFigure_isStillRefused() {
        assertThat(MAPPER.readString("{\"surefire\":{\"testcases\":4},\"failsafe\":{\"testcases\":0,\"failed\":0}}", Counts.class).isFailure()).isTrue();
        assertThat(MAPPER.readString("{\"surefire\":{\"failed\":0},\"failsafe\":{\"testcases\":0,\"failed\":0}}", Counts.class).isFailure()).isTrue();
    }

    @Test
    void skippedBeyondTheTestcases_isRefusedOnTheRead() {
        var wire = "{\"surefire\":{\"testcases\":0,\"failed\":0},\"failsafe\":{\"testcases\":2,\"failed\":1,\"skipped\":2}}";

        assertThat(MAPPER.readString(wire, Counts.class).isFailure()).isTrue();
    }

    @Test
    void aSelectionThatAllSkipped_sealsEmpty_byRule5() {
        assertThat(decided(Rec.rec().skipped(3, 3).manifest(Set.of("A"), Set.of("A")))).isEqualTo("5:EMPTY");
    }

    @Test
    void aSelectionWithATestcaseThatRan_staysPassed() {
        assertThat(decided(Rec.rec().skipped(3, 2).manifest(Set.of("A"), Set.of("A")))).isEqualTo("9:PASSED");
    }
}
