package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.Exit.Lost;
import org.pragmatica.temper.v2.protocol.record.Exit.Stopped;
import org.pragmatica.temper.v2.protocol.record.Exit.Timeout;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;

import static org.assertj.core.api.Assertions.assertThat;

/// C-FAST-P3A: a sealed PASS comes only from a unit whose main process exited by itself with status 0 while the unit was active
/// (no stop job ran). The Sealer reads ONE `show` and the record's exit is `exited(0)` only when ALL of `ActiveState=active`,
/// `SubState=exited`, `Result=success`, `ExecMainCode=exited` and `ExecMainStatus=0` hold. Each row below seals a record (or fails the
/// seal) whose exit is never `exited(0)`: the one exit rule 9 turns into PASSED (`Exit.exitedZero`).
class PassOnlyFromAnActiveExitedUnitTest {
    private static final String ACTIVE = "active";
    private static final String EXITED = "exited";
    /// The main exit of `UnitShowFixture.shown` plus three times the unit's 30 s stop bound.
    private static final java.time.Instant PAST_THE_GUARD = java.time.Instant.parse("2026-12-04T20:49:30Z").plus(java.time.Duration.ofSeconds(30).multipliedBy(org.pragmatica.temper.v2.agent.unit.UnitSettle.GUARD_FACTOR));

    /// The exit sealed for the show text, or `none` of it when the seal failed and no record was written (also never a PASS).
    private static boolean sealedAsPass(Path root, String show) {
        var fixture = SealFixture.of(root, show);

        fixture.sealer().seal(fixture.job(false));
        return !fixture.written.isEmpty() && exitOf(fixture).exitedZero();
    }

    private static Exit exitOf(SealFixture fixture) {
        return recordOf(fixture).exit();
    }

    private static TicketRecord recordOf(SealFixture fixture) {
        return BookStores.MAPPER.readString(new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
    }

    // ---- control: the instrument can pass

    @Test
    void anActiveExitedUnitWithResultSuccessAndStatusZeroSealsPass(@TempDir Path root) {
        assertThat(sealedAsPass(root, UnitShowFixture.shown(ACTIVE, EXITED, "success", EXITED, 0))).isTrue();
    }

    // ---- input 1: a job.sh that traps TERM and exits 0 when RuntimeMaxSec fires

    @Test
    void aTrapThatExitsZeroWhenTheRunDeadlineFiresSealsTimeoutNotPass(@TempDir Path root) {
        var fixture = SealFixture.of(root, UnitShowFixture.shown(ACTIVE, EXITED, "timeout", EXITED, 0));

        fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(exitOf(fixture)).isEqualTo(Timeout.timeout());
    }

    // ---- input 2: the same job.sh under an external stop, and the agent's own cancel

    @Test
    void aTrapThatExitsZeroUnderAStopJobSealsAStoppedExitNotPass(@TempDir Path root) {
        for (var shown : List.of(UnitShowFixture.shown("inactive", "dead", "success", EXITED, 0),
                                 UnitShowFixture.shown("deactivating", "stop-sigterm", "success", EXITED, 0))) {
            // C-398: a unit still stopping (`deactivating`) is waited for, so its exit is sealed once the hang guard has passed (`NOT_SETTLED`, window unreadable); the exit itself does not change.
            var fixture = SealFixture.of(root.resolve(Integer.toString(shown.hashCode())), shown).settlingAt(PAST_THE_GUARD);

            fixture.sealer().seal(fixture.job(false)).unwrap();

            assertThat(exitOf(fixture)).as(shown).isEqualTo(Stopped.stopped("SIGTERM").unwrap());
        }
    }

    @Test
    void theSameStopRequestedByTheAgentsOwnCancelSealsTheSameStoppedExit(@TempDir Path root) {
        var fixture = SealFixture.of(root, UnitShowFixture.shown("inactive", "dead", "success", EXITED, 0));

        fixture.sealer().seal(fixture.job(true)).unwrap();

        assertThat(exitOf(fixture)).isEqualTo(Stopped.stopped("SIGTERM").unwrap());
        assertThat(recordOf(fixture).cancelRequested()).isTrue();
    }

    // ---- input 3: a unit that is gone after a reboot (not loaded)

    @Test
    void aUnitThatIsNotLoadedSealsLostUnitVanished(@TempDir Path root) {
        var fixture = SealFixture.of(root, UnitShowFixture.notFound()).ownGone();

        fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(exitOf(fixture)).isEqualTo(Lost.lost(LostReason.UNIT_VANISHED));
    }

    // ---- input 4: a job killed by a signal

    @Test
    void aJobKilledBySigkillSealsStoppedSigkillNotPass(@TempDir Path root) {
        var fixture = SealFixture.of(root, UnitShowFixture.shown(ACTIVE, EXITED, "signal", "killed", 9));

        fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(exitOf(fixture)).isEqualTo(Stopped.stopped("SIGKILL").unwrap());
    }

    // ---- input 5: every field of the predicate alone (all others passing)

    @Test
    void activeStateAloneNotActiveIsNeverPass(@TempDir Path root) {
        for (var state : List.of("inactive", "deactivating", "activating", "failed", "reloading")) {
            assertThat(sealedAsPass(root.resolve(state), UnitShowFixture.shown(state, EXITED, "success", EXITED, 0))).as("ActiveState=" + state).isFalse();
        }
    }

    @Test
    void subStateAloneNotExitedIsNeverPass(@TempDir Path root) {
        for (var state : List.of("dead", "running", "start", "stop-sigterm", "failed", "auto-restart")) {
            assertThat(sealedAsPass(root.resolve(state), UnitShowFixture.shown(ACTIVE, state, "success", EXITED, 0))).as("SubState=" + state).isFalse();
        }
    }

    @Test
    void resultAloneNotSuccessIsNeverPass(@TempDir Path root) {
        for (var result : List.of("exit-code", "signal", "core-dump", "resources", "watchdog", "start-limit-hit", "timeout", "oom-kill", "protocol")) {
            assertThat(sealedAsPass(root.resolve(result), UnitShowFixture.shown(ACTIVE, EXITED, result, EXITED, 0))).as("Result=" + result).isFalse();
        }
    }

    @Test
    void execMainCodeAloneNotExitedIsNeverPass(@TempDir Path root) {
        for (var code : List.of("killed", "dumped", "2", "3", "0")) {
            assertThat(sealedAsPass(root.resolve(code), UnitShowFixture.shown(ACTIVE, EXITED, "success", code, 0))).as("ExecMainCode=" + code).isFalse();
        }
    }

    @Test
    void execMainStatusAloneNotZeroIsNeverPass(@TempDir Path root) {
        for (var status : List.of(1, 2, 126, 127, 143, 255)) {
            assertThat(sealedAsPass(root.resolve(Integer.toString(status)), UnitShowFixture.shown(ACTIVE, EXITED, "success", EXITED, status))).as("ExecMainStatus=" + status).isFalse();
        }
    }
}
