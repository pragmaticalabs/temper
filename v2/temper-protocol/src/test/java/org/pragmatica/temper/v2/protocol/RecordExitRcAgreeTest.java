package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.Exit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;

/// VR1: `exit = exited(n)` and the build's `rc` must agree; the factory refuses a record where they do not. Another exit
/// leaves `rc` free (a stopped unit still has one, or none).
class RecordExitRcAgreeTest {
    @Test
    void exitedZeroWithAnotherRc_isRefused() {
        assertThat(Rec.rec().exit(Exit.Exited.exited(0)).rc(some(1)).tryBuild().isFailure()).isTrue();
    }

    @Test
    void exitedNonZeroWithRcZero_isRefused() {
        assertThat(Rec.rec().exit(Exit.Exited.exited(2)).rc(some(0)).tryBuild().isFailure()).isTrue();
    }

    @Test
    void exitedWithoutAnRc_isRefused() {
        assertThat(Rec.rec().exit(Exit.Exited.exited(0)).rc(none()).tryBuild().isFailure()).isTrue();
    }

    @Test
    void exitedWithTheSameRc_isAccepted() {
        assertThat(Rec.rec().exit(Exit.Exited.exited(3)).rc(some(3)).tryBuild().isSuccess()).isTrue();
    }

    @Test
    void anotherExit_leavesRcFree() {
        assertThat(Rec.rec().exit(Exit.Timeout.timeout()).rc(some(143)).tryBuild().isSuccess()).isTrue();
        assertThat(Rec.rec().exit(Exit.Oom.oom()).rc(none()).tryBuild().isSuccess()).isTrue();
    }
}
