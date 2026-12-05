package org.pragmatica.temper.v2.arch;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The ratchet of `NoUnwiredSeamsArchTest` (C-SSTART-RATCHET), run on synthetic inputs, not on the live classpath: the rule is red on an
/// unreached entry the baseline does not hold (a new unwired public entry) and on a baseline entry that is now reached (the wiring PR
/// shrinks the baseline in the same PR), and green when the baseline is exactly the unreached set. The same three for the REQUIRED
/// register rows, and for EVERY register row of any tag (C-V229-R1). A ratchet that cannot go red on both inputs proves nothing about the
/// baseline staying honest.
class WiringRatchetTest {
    private static final String ENTRY = "adapter.Fresh#entry(String)";
    private static final String KEPT = "adapter.Kept#entry()";
    private static final String NOW_REACHED = "adapter.Now#reached(Path)";

    @Test
    void unwired_anExtraUnreachedEntry_isRed_namingIt() {
        assertThat(NoUnwiredSeamsArchTest.unwiredRatchet(List.of(KEPT, ENTRY), Set.of(KEPT)))
                .containsExactly(ENTRY + ": unwired and not in unwired-baseline.txt: wire it from AgentMain.main, a new line in the baseline is never the fix");
    }

    @Test
    void unwired_aBaselineEntryNowReached_isRed_namingIt() {
        assertThat(NoUnwiredSeamsArchTest.unwiredRatchet(List.of(KEPT), Set.of(KEPT, NOW_REACHED)))
                .containsExactly(NOW_REACHED + ": reached from AgentMain.main and still in unwired-baseline.txt: delete the line, the wiring PR shrinks the baseline");
    }

    @Test
    void unwired_aBaselineEqualToTheUnreachedSet_isGreen() {
        assertThat(NoUnwiredSeamsArchTest.unwiredRatchet(List.of(KEPT, NOW_REACHED), Set.of(NOW_REACHED, KEPT))).isEmpty();
    }

    @Test
    void unwired_bothInputsAtOnce_areBothNamed() {
        assertThat(NoUnwiredSeamsArchTest.unwiredRatchet(List.of(ENTRY), Set.of(NOW_REACHED))).hasSize(2)
                                                                                           .anyMatch(line -> line.startsWith(ENTRY + ": "))
                                                                                           .anyMatch(line -> line.startsWith(NOW_REACHED + ": "));
    }

    @Test
    void required_anExtraRequiredRow_isRed_namingIt() {
        assertThat(NoUnwiredSeamsArchTest.requiredRatchet(List.of("Drift.read", "Fresh.row"), Set.of("Drift.read")))
                .containsExactly("Fresh.row: a REQUIRED register row not in required-baseline.txt: wire the seam, a new REQUIRED row is a new unwired seam");
    }

    @Test
    void required_aBaselineRowNoLongerRequired_isRed_namingIt() {
        assertThat(NoUnwiredSeamsArchTest.requiredRatchet(List.of("Drift.read"), Set.of("Drift.read", "Gone.row")))
                .containsExactly("Gone.row: in required-baseline.txt and no longer a REQUIRED register row: delete the line, the wiring PR shrinks the baseline");
    }

    @Test
    void required_aBaselineEqualToTheRequiredRows_isGreen() {
        assertThat(NoUnwiredSeamsArchTest.requiredRatchet(List.of("Drift.read", "SourceGate.run"), Set.of("SourceGate.run", "Drift.read"))).isEmpty();
    }

    private static final String REGISTER_HEAD = "Drift.read\tREQUIRED\t-\t-\tthe drift read\n";
    private static final String NEVER_SENT_ROW = "Fresh.standIn\tNEVER-SENT\tacks\tPollTransaction.java:196\ta stand-in for an ack\n";

    private static List<String> seams(String registerText) {
        return NoUnwiredSeamsArchTest.register(registerText).stream().map(NoUnwiredSeamsArchTest.Entry::seam).toList();
    }

    /// C-V229-R1 item 1: the register itself is ratcheted. A register row exempts its method from the wiring ratchet (`AgentWiring`), so a
    /// NEVER-SENT stand-in added with its row left both ratchets green. A new row of ANY tag is red until its baseline line is added.
    @Test
    void register_aNewNeverSentRow_isRed_namingIt() {
        assertThat(NoUnwiredSeamsArchTest.registerRatchet(seams(REGISTER_HEAD + NEVER_SENT_ROW), Set.of("Drift.read")))
                .containsExactly("Fresh.standIn: a register row not in register-baseline.txt: add its line in this PR, a new row is a deliberate, reviewable act");
    }

    @Test
    void register_aNewRequiredRow_isRed_namingIt() {
        assertThat(NoUnwiredSeamsArchTest.registerRatchet(seams(REGISTER_HEAD + "Fresh.seam\tREQUIRED\t-\t-\tpending\n"), Set.of("Drift.read")))
                .containsExactly("Fresh.seam: a register row not in register-baseline.txt: add its line in this PR, a new row is a deliberate, reviewable act");
    }

    @Test
    void register_theBaselineUpdated_isGreen() {
        assertThat(NoUnwiredSeamsArchTest.registerRatchet(seams(REGISTER_HEAD + NEVER_SENT_ROW), Set.of("Drift.read", "Fresh.standIn"))).isEmpty();
    }

    @Test
    void register_aBaselineRowNoLongerARegisterRow_isRed_namingIt() {
        assertThat(NoUnwiredSeamsArchTest.registerRatchet(seams(REGISTER_HEAD), Set.of("Drift.read", "Gone.row")))
                .containsExactly("Gone.row: in register-baseline.txt and no longer a register row: delete the line, finishing a stand-in shrinks the baseline");
    }
}
