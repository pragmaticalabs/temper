package org.pragmatica.temper.v2.cli.wait;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.wait.WaitFixtures.*;

/// S5 WaitMultiSubjectOrderTest (S5:52, D:1394-1405): over several tickets the wait's code is the first outcome in the fixed
/// order 14, 10, 11, 15, 12, 13, 23, 0 that any subject reached, whatever order the tickets were named in. The tickets here
/// are the ones a ticket verdict can be; 15 and 23 belong to other subjects.
class WaitMultiSubjectOrderTest {
    private record Kind(String id, Verdict verdict, int code) {}

    private static final List<Kind> BY_SEVERITY = List.of(new Kind("lost", Verdict.Lost.lost(LostReason.HOST_OOM), 14),
                                                          new Kind("failed", Verdict.Failed.failed(FailureKind.TESTS), 10),
                                                          new Kind("empty", Verdict.Empty.empty(), 11),
                                                          new Kind("refused", Verdict.Refused.refused(RefusalReason.RAW_SELECTOR), 12),
                                                          new Kind("cancelled", Verdict.Cancelled.cancelled(), 13),
                                                          new Kind("passed", Verdict.Passed.passed(), 0));

    private static WaitResult waitOver(List<Kind> kinds) {
        var time = new FakeTime();
        var reads = new ScriptedReads(time);

        kinds.forEach(kind -> reads.ticket(kind.id(), at -> served(kind.verdict())));
        var ids = kinds.stream().map(Kind::id).toArray(String[]::new);

        return run(spec(MINUTE.multipliedBy(10), ids), time, reads);
    }

    @Test
    void firstOutcomeInTheFixedOrder_winsWhateverTheNamingOrder() {
        for (var from = 0; from < BY_SEVERITY.size(); from++) {
            var kinds = new ArrayList<>(BY_SEVERITY.subList(from, BY_SEVERITY.size()));
            var named = new ArrayList<>(kinds.reversed());

            assertThat(waitOver(kinds).code()).as("kinds from %s", kinds.getFirst().id()).isEqualTo(BY_SEVERITY.get(from).code());
            assertThat(waitOver(named).code()).as("reversed from %s", kinds.getFirst().id()).isEqualTo(BY_SEVERITY.get(from).code());
        }
    }

    @Test
    void everySubject_isInTheResult_inTheNamedOrder() {
        var named = BY_SEVERITY.reversed();
        var result = waitOver(named);

        assertThat(result.subjects().stream().map(subject -> subject.subject()).toList())
            .containsExactlyElementsOf(named.stream().map(kind -> "ticket:" + kind.id()).toList());
        assertThat(result.subjects().stream().map(subject -> subject.code()).toList())
            .containsExactlyElementsOf(named.stream().map(Kind::code).toList());
    }
}
