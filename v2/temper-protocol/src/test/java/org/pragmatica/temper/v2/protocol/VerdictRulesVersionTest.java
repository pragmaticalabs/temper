package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Option.none;

/// A3 L1: `verdict_rules_version` is the literal 4, and FI52's record carries it in the stored verdict.
class VerdictRulesVersionTest {
    @Test
    void version_isTheLiteralThree() {
        assertThat(VerdictRules.VERDICT_RULES_VERSION).isEqualTo(4);
    }

    @Test
    void fi52Record_storedVerdict_isLostSignalAtVersionThree() {
        var stored = VerdictRules.stored(Rec.rec().exit(Exit.Stopped.stopped("SIGKILL").unwrap()).rc(none()).build()).unwrap();

        assertThat(stored.verdict().text()).isEqualTo("LOST(signal)");
        assertThat(stored.verdictRulesVersion()).isEqualTo(4);
    }
}
