package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;

/// C-V1 / design §15 FI52: `stopped(SIGKILL)`, no cancel, window none, every testcase green, never reads PASSED.
class SignalStopIsLostTest {
    private static Exit sigkill() {
        return Exit.Stopped.stopped("SIGKILL").unwrap();
    }

    private static String verdictOf(Rec rec) {
        return VerdictRules.verdict(rec.build()).unwrap().text();
    }

    @Test
    void fi52_rcAbsent_readsLostSignal() {
        assertThat(verdictOf(Rec.rec().exit(sigkill()).rc(none()))).isEqualTo("LOST(signal)");
    }

    @Test
    void fi52_rcZero_readsLostSignal() {
        assertThat(verdictOf(Rec.rec().exit(sigkill()).rc(some(0)))).isEqualTo("LOST(signal)");
    }

    /// The window clause comes before the signal clause: a stop inside a docker restart is the restart's.
    @Test
    void fi52_withDockerRestartWindow_readsLostDockerRestart() {
        assertThat(verdictOf(Rec.rec().exit(sigkill()).rc(none()).window(WindowKills.DOCKER_RESTART))).isEqualTo("LOST(docker-restart)");
    }

    @Test
    void stopAskedForByCancel_readsCancelled() {
        assertThat(verdictOf(Rec.rec().exit(sigkill()).rc(none()).cancel(true))).isEqualTo("CANCELLED");
    }
}
