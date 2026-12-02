package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Option.some;

/// C-V1: rule 9's predicate alone is false for every exit but exited(0), whatever else the record says (rc 0, green
/// testcases, no window), so PASSED is earned by a named exit, never by fall-through.
class PassedRequiresExitedZeroTest {
    private static final List<Exit> OTHER_EXITS = List.of(Exit.Exited.exited(1),
                                                          Exit.Oom.oom(),
                                                          Exit.Timeout.timeout(),
                                                          Exit.Stopped.stopped("SIGKILL").unwrap(),
                                                          Exit.Stopped.stopped("SIGTERM").unwrap(),
                                                          Exit.Refused.refused(RefusalReason.RAW_SELECTOR),
                                                          Exit.Lost.lost(LostReason.UNIT_VANISHED));

    @Test
    void rule9Predicate_isTrueOnlyForExitedZero() {
        assertThat(VerdictRules.passedRule(Rec.rec().build())).isTrue();
        for (var exit : OTHER_EXITS) {
            assertThat(VerdictRules.passedRule(Rec.rec().exit(exit).rc(some(0)).build())).as(exit.toString()).isFalse();
        }
    }

    @Test
    void noOtherExit_readsPassed() {
        for (var exit : OTHER_EXITS) {
            assertThat(VerdictRules.verdict(Rec.rec().exit(exit).rc(some(0)).build()).unwrap().text()).as(exit.toString())
                                                                                                    .isNotEqualTo("PASSED");
        }
    }
}
