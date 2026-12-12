package org.pragmatica.temper.v2.protocol;

import java.util.Arrays;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;

import static org.assertj.core.api.Assertions.assertThat;

/// §10.2: one exit code per meaning. Every WaitOutcome has the table's code, no two share one, every verdict maps to the
/// table's code for its class (`FAILED(control-red)` is a failed reason with its own code, 16: C-S6-SPLIT G6, L2), and HOST-SILENT is 24.
class ExitTableTest {
    private static final Map<WaitOutcome, Integer> TABLE = Map.ofEntries(Map.entry(WaitOutcome.OK, 0),
                                                                          Map.entry(WaitOutcome.FAILED, 10),
                                                                          Map.entry(WaitOutcome.EMPTY, 11),
                                                                          Map.entry(WaitOutcome.REFUSED, 12),
                                                                          Map.entry(WaitOutcome.CANCELLED, 13),
                                                                          Map.entry(WaitOutcome.LOST, 14),
                                                                          Map.entry(WaitOutcome.INCOMPLETE, 15),
                                                                          Map.entry(WaitOutcome.CONTROL_RED, 16),
                                                                          Map.entry(WaitOutcome.DEADLINE, 20),
                                                                          Map.entry(WaitOutcome.UNREACH, 21),
                                                                          Map.entry(WaitOutcome.ORPHANED, 22),
                                                                          Map.entry(WaitOutcome.EJECTED, 23),
                                                                          Map.entry(WaitOutcome.HOST_SILENT, 24),
                                                                          Map.entry(WaitOutcome.OVERDUE, 25),
                                                                          Map.entry(WaitOutcome.PROTOCOL, 32),
                                                                          Map.entry(WaitOutcome.USAGE, 30),
                                                                          Map.entry(WaitOutcome.AUTH, 31));

    @Test
    void everyOutcome_hasItsTableCode() {
        for (var outcome : WaitOutcome.values()) {
            assertThat(ExitCodes.exitCode(outcome)).as(outcome.text()).isEqualTo(TABLE.get(outcome));
        }
        assertThat(TABLE).hasSize(WaitOutcome.values().length);
    }

    @Test
    void hostSilent_is24_notDeadline20() {
        assertThat(ExitCodes.exitCode(WaitOutcome.HOST_SILENT)).isEqualTo(24);
        assertThat(ExitCodes.exitCode(WaitOutcome.DEADLINE)).isEqualTo(20);
    }

    @Test
    void noTwoOutcomesShareACode() {
        var codes = Arrays.stream(WaitOutcome.values()).map(ExitCodes::exitCode).distinct().toList();

        assertThat(codes).hasSize(WaitOutcome.values().length);
    }

    @Test
    void cliCodes_areOutsideTheWaitTable() {
        assertThat(new int[]{ExitCodes.USAGE, ExitCodes.AUTH, ExitCodes.PROTOCOL, ExitCodes.GATE_NO}).containsExactly(30, 31, 32, 40);
    }

    @Test
    void everyVerdict_mapsToItsClassCode() {
        assertThat(ExitCodes.exitCode(Verdict.Passed.passed())).isEqualTo(0);
        // control-red is a FAILED reason with its own code (C-S6-SPLIT G6, L2): the wait table must tell it from every other failure.
        for (var kind : FailureKind.values()) {
            assertThat(ExitCodes.exitCode(Verdict.Failed.failed(kind))).as(kind.text()).isEqualTo(kind == FailureKind.CONTROL_RED ? 16 : 10);
        }
        assertThat(ExitCodes.exitCode(Verdict.Empty.empty())).isEqualTo(11);
        for (var reason : RefusalReason.values()) {
            assertThat(ExitCodes.exitCode(Verdict.Refused.refused(reason))).as(reason.text()).isEqualTo(12);
        }
        assertThat(ExitCodes.exitCode(Verdict.Cancelled.cancelled())).isEqualTo(13);
        assertThat(ExitCodes.exitCode(Verdict.Expired.expired())).isEqualTo(13);
        for (var reason : LostReason.values()) {
            assertThat(ExitCodes.exitCode(Verdict.Lost.lost(reason))).as(reason.text()).isEqualTo(14);
        }
        assertThat(ExitCodes.exitCode(Verdict.Running.running("docker"))).isEqualTo(24);
        assertThat(ExitCodes.exitCode(Verdict.Overdue.overdue())).as("OVERDUE(host-silent) ends a wait by name: 25").isEqualTo(25);
    }
}
