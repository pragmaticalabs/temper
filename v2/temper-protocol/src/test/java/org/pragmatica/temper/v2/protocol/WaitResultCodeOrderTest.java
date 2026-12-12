package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.WaitEnd;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;
import org.pragmatica.temper.v2.protocol.wait.WaitSubject;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;

/// §10.3: the code of a finished wait is the first of 14, 25, 10, 11, 15, 12, 13, 23, 0 that any subject reached; at the deadline
/// 24 if any ticket subject is host-silent, else 20; 21 and 22 end the wait at once.
class WaitResultCodeOrderTest {
    private static final List<WaitOutcome> ORDER = List.of(WaitOutcome.LOST, WaitOutcome.OVERDUE, WaitOutcome.FAILED, WaitOutcome.CONTROL_RED, WaitOutcome.EMPTY, WaitOutcome.INCOMPLETE,
                                                           WaitOutcome.REFUSED, WaitOutcome.CANCELLED, WaitOutcome.EJECTED, WaitOutcome.OK);
    private static final List<Integer> CODES = List.of(14, 25, 10, 16, 11, 15, 12, 13, 23, 0);

    private static WaitResult result(WaitEnd end, WaitSubject... subjects) {
        return WaitResult.waitResult(end, List.of(subjects), List.of(), Subjects.READ, Subjects.READ).unwrap();
    }

    @Test
    void subjectsReaching_0_10_14_give14() {
        var result = result(WaitEnd.ALL_TERMINAL,
                            Subjects.terminal("pr:1", WaitOutcome.OK),
                            Subjects.terminal("ticket:a", WaitOutcome.FAILED),
                            Subjects.terminal("ticket:b", WaitOutcome.LOST));

        assertThat(result.code()).isEqualTo(14);
        assertThat(result.outcome()).isEqualTo(WaitOutcome.LOST);
    }

    @Test
    void everyPairInTheFixedOrder_givesTheEarlierCode() {
        for (var i = 0; i < ORDER.size(); i++) {
            for (var j = i + 1; j < ORDER.size(); j++) {
                var forward = result(WaitEnd.ALL_TERMINAL, Subjects.terminal("a", ORDER.get(i)), Subjects.terminal("b", ORDER.get(j)));
                var reverse = result(WaitEnd.ALL_TERMINAL, Subjects.terminal("b", ORDER.get(j)), Subjects.terminal("a", ORDER.get(i)));

                assertThat(forward.code()).as(ORDER.get(i) + " vs " + ORDER.get(j)).isEqualTo(CODES.get(i));
                assertThat(reverse.code()).as(ORDER.get(j) + " vs " + ORDER.get(i)).isEqualTo(CODES.get(i));
            }
        }
    }

    @Test
    void deadline_withAHostSilentTicketSubject_gives24() {
        var result = result(WaitEnd.DEADLINE,
                            Subjects.terminal("pr:1", WaitOutcome.OK),
                            Subjects.unfinished("ticket:a", some(Verdict.Running.running("agent-unreachable"))));

        assertThat(result.code()).isEqualTo(24);
        assertThat(result.outcome()).isEqualTo(WaitOutcome.HOST_SILENT);
    }

    @Test
    void deadline_withNoHostSilentSubject_gives20() {
        var result = result(WaitEnd.DEADLINE, Subjects.unfinished("ticket:a", none()), Subjects.unfinished("pr:2", none()));

        assertThat(result.code()).isEqualTo(20);
    }

    @Test
    void unreachOrphanedAndProtocol_endAtOnce_whateverTheSubjects() {
        var subjects = new WaitSubject[]{Subjects.terminal("ticket:a", WaitOutcome.LOST), Subjects.unfinished("ticket:b", none())};

        assertThat(result(WaitEnd.UNREACH, subjects).code()).isEqualTo(21);
        assertThat(result(WaitEnd.ORPHANED, subjects).code()).isEqualTo(22);
        assertThat(result(WaitEnd.PROTOCOL, subjects).code()).isEqualTo(32);
    }

    @Test
    void finishedWaitWithNoTerminalSubject_isAnError_neverAPass() {
        var result = WaitResult.waitResult(WaitEnd.ALL_TERMINAL, List.of(Subjects.unfinished("ticket:a", none())), List.of(), Subjects.READ, Subjects.READ);

        assertThat(result.isFailure()).isTrue();
    }
}
