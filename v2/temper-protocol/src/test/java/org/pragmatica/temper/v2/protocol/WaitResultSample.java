package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.WaitEnd;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;

/// Test fixture: a finished wait whose first outcome is LOST (code 14).
final class WaitResultSample {
    private WaitResultSample() {}

    static WaitResult sample() {
        return WaitResult.waitResult(WaitEnd.ALL_TERMINAL,
                                     List.of(Subjects.ticket("t00000000001", WaitOutcome.LOST, Verdict.Lost.lost(LostReason.HOST_OOM)), Subjects.terminal("pr:7", WaitOutcome.OK)),
                                     List.of("disk-low"), Subjects.ENDED, Subjects.READ)
                         .unwrap();
    }
}
