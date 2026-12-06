package org.pragmatica.temper.v2.agent;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.unit.ExitTable;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.agent.unit.UnitStatus;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.Exit.Exited;
import org.pragmatica.temper.v2.protocol.record.Exit.Lost;
import org.pragmatica.temper.v2.protocol.record.Exit.Oom;
import org.pragmatica.temper.v2.protocol.record.Exit.Timeout;
import org.pragmatica.temper.v2.protocol.record.LostReason;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.UnitFixture.causeOf;
import static org.pragmatica.temper.v2.agent.UnitShowFixture.loaded;

/// AD5's exit rule (D:798-808), every row. `ExecMainCode` is read as the siginfo number and as the word (marked guess G5).
class ExitTableTest {
    private static final List<String> EXITED_CODES = List.of("exited", "1");
    private static final List<String> KILLED_CODES = List.of("killed", "dumped", "2", "3");
    private static final List<String> OTHER_RESULTS = List.of("success", "exit-code", "signal", "core-dump", "resources", "watchdog", "start-limit-hit");

    private static Exit exit(UnitStatus status) {
        return ExitTable.exit(status).unwrap();
    }

    @Test
    void oomKillIsOomWhateverTheMainCodeAndItCarriesNoScope() {
        for (var code : List.of("exited", "killed", "dumped", "1", "2", "3")) {
            assertThat(exit(loaded("oom-kill", code, 9, true))).as(code).isEqualTo(Oom.oom());
        }
    }

    @Test
    void anyOtherResultThatExitedIsExitedWithTheMainStatus() {
        for (var result : OTHER_RESULTS) {
            for (var code : EXITED_CODES) {
                assertThat(exit(loaded(result, code, 3, true))).as(result + "/" + code).isEqualTo(Exited.exited(3));
            }
        }
    }

    @Test
    void exitedZeroIsTheOnlyExitThatIsPassedMaterial() {
        assertThat(exit(loaded("success", "exited", 0, true)).exitedZero()).isTrue();
        assertThat(exit(loaded("success", "exited", 1, true)).exitedZero()).isFalse();
    }

    @Test
    void aTimeoutResultIsTimeoutWhateverTheMainCodeSays() {
        // D:798-808 row 3 (`timeout` -> `timeout`), ruling C-V211: a process the deadline killed is not "exited", even when it
        // answered the SIGTERM with an exit code (a JVM exits 143)
        for (var code : List.of("exited", "1", "killed", "dumped", "2", "3")) {
            assertThat(exit(loaded("timeout", code, 143, true))).as(code).isEqualTo(Timeout.timeout());
        }
    }

    @Test
    void aUnitThatFailedBeforeItsMainProcessRanIsALostUnitNotAnEndlessNotEnded() {
        var status = UnitStatus.read(UnitShowFixture.Showing.showing(UnitShowFixture.failedToStart()), UnitShowFixture.MANAGER, UnitShowFixture.UNIT).unwrap();

        assertThat(exit(status)).isEqualTo(Lost.lost(LostReason.UNIT_VANISHED));
    }

    @Test
    void aTimeoutResultOfAKilledOrDumpedMainProcessIsTimeout() {
        for (var code : KILLED_CODES) {
            assertThat(exit(loaded("timeout", code, 15, true))).as(code).isEqualTo(Timeout.timeout());
        }
    }

    @Test
    void anyOtherResultOfAKilledOrDumpedMainProcessIsStoppedWithTheSignalName() {
        for (var result : OTHER_RESULTS) {
            for (var code : KILLED_CODES) {
                assertThat(exit(loaded(result, code, 9, true))).as(result + "/" + code).isEqualTo(Exit.Stopped.stopped("SIGKILL").unwrap());
            }
        }
    }

    @Test
    void theSignalTableNamesTheNumbersAtItsEdgesAndInTheMiddle() {
        var expected = List.of(List.of(1, "SIGHUP"), List.of(2, "SIGINT"), List.of(6, "SIGABRT"), List.of(11, "SIGSEGV"), List.of(15, "SIGTERM"),
                               List.of(19, "SIGSTOP"), List.of(31, "SIGSYS"));

        for (var row : expected) {
            var status = loaded("signal", "killed", (Integer) row.get(0), true);

            assertThat(exit(status)).as(row.toString()).isEqualTo(Exit.Stopped.stopped((String) row.get(1)).unwrap());
        }
    }

    @Test
    void aSignalNumberTheTableHasNoRowForIsAFailureNeverAMadeUpName() {
        for (var number : List.of(0, 32, 64, 99, -1)) {
            var result = ExitTable.exit(loaded("signal", "killed", number, true));

            assertThat(result.isFailure()).as("signal " + number).isTrue();
            assertThat(causeOf(result)).as("signal " + number).isInstanceOf(UnitError.Unknown.class);
        }
    }

    @Test
    void aMainCodeTheTableHasNoRowForIsAFailureNeverAMadeUpExit() {
        for (var code : List.of("0", "4", "banana", "")) {
            var result = ExitTable.exit(loaded("success", code, 0, true));

            assertThat(result.isFailure()).as("code '" + code + "'").isTrue();
            assertThat(causeOf(result)).as("code '" + code + "'").isInstanceOf(UnitError.Unknown.class);
        }
    }

    @Test
    void aLoadedUnitWhoseMainProcessHasNotExitedHasNoExitYet() {
        var result = ExitTable.exit(loaded("success", "exited", 0, false));

        assertThat(result.isFailure()).isTrue();
        assertThat(causeOf(result)).isInstanceOf(UnitError.NotEnded.class);
    }

    @Test
    void aUnitThatIsNotLoadedIsLostUnitVanished() {
        assertThat(exit(new UnitStatus.NotLoaded(UnitShowFixture.UNIT, "not-found"))).isEqualTo(Lost.lost(LostReason.UNIT_VANISHED));
    }
}
