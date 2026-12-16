package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;

import java.time.Duration;
import org.pragmatica.lang.Option;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.unit.ExitTable;
import org.pragmatica.temper.v2.agent.unit.UnitStatus;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.Loaded;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.NotLoaded;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.protocol.record.Exit.Exited;
import org.pragmatica.temper.v2.protocol.record.Exit.Lost;
import org.pragmatica.temper.v2.protocol.record.LostReason;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.UnitFixture.causeOf;
import static org.pragmatica.temper.v2.agent.UnitShowFixture.UNIT;
import static org.pragmatica.temper.v2.agent.UnitShowFixture.Showing.showing;

/// The `systemctl show` read: one run of one unit, every property from that run (D:798-808), text that is not exactly a
/// `KEY=value` list is unreadable (a `Malformed` fault) and never an absent property.
class UnitStatusTest {
    @Test
    void theUnitNameOfATicketIsTheNameTheBookAndSystemctlSpell() {
        assertThat(UnitStatus.unitName("t00000000001")).isEqualTo(UNIT);
    }

    private static Loaded loaded(String text) {
        return (Loaded) UnitStatus.read(showing(text), UnitShowFixture.MANAGER, UNIT).unwrap();
    }

    private static void assertMalformed(String text) {
        var result = UnitStatus.read(showing(text), UnitShowFixture.MANAGER, UNIT);

        assertThat(result.isFailure()).as(text).isTrue();
        assertThat(causeOf(result)).as(text).isInstanceOf(HostError.Malformed.class);
    }

    @Test
    void anEndedUnitIsReadWholeFromOneRunOfOneShowThatNamesEveryPropertyAndTheUnit() {
        var runner = showing(UnitShowFixture.ended("success", "exited", 3));
        var status = (Loaded) UnitStatus.read(runner, UnitShowFixture.MANAGER, UNIT).unwrap();

        assertThat(runner.commands).hasSize(1);
        assertThat(runner.commands.getFirst()).containsSequence("systemctl", "--user", "show", "--timestamp=utc").endsWith(UNIT);
        assertThat(String.join(" ", runner.commands.getFirst())).contains(String.join(",", UnitStatus.PROPERTIES));
        assertThat(status.unit()).isEqualTo(UNIT);
        assertThat(status.result()).isEqualTo("success");
        assertThat(status.execMainCode()).isEqualTo("exited");
        assertThat(status.execMainStatus()).isEqualTo(3);
        assertThat(status.execMainStart().isPresent()).isTrue();
        assertThat(status.execMainExit().isPresent()).isTrue();
        assertThat(status.fragmentPath()).endsWith("temper-job-t00000000001.service");
        assertThat(status.invocationId()).isEqualTo("0f1e2d3c4b5a69788796a5b4c3d2e1f0");
    }

    @Test
    void theTimestampsAreTheUnitsOwnInstantsInUtc() {
        var status = loaded(UnitShowFixture.ended("success", "exited", 0));

        assertThat(status.execMainStart().unwrap().toString()).contains("2026-12-04T20:44:59");
        assertThat(status.execMainExit().unwrap().toString()).contains("2026-12-04T20:49:30");
    }

    @Test
    void aMainProcessThatHasNotExitedHasNoExitTimestamp() {
        assertThat(loaded(UnitShowFixture.running()).execMainExit().isPresent()).isFalse();
    }

    @Test
    void aUnitThatIsNotInMemoryIsNotLoadedWhateverDefaultsShowPrints() {
        assertThat(UnitStatus.read(showing(UnitShowFixture.notFound()), UnitShowFixture.MANAGER, UNIT).unwrap()).isInstanceOf(NotLoaded.class);
        assertThat(ExitTable.exit(UnitStatus.read(showing(UnitShowFixture.notFound()), UnitShowFixture.MANAGER, UNIT).unwrap()).unwrap())
                .isEqualTo(Lost.lost(LostReason.UNIT_VANISHED));
    }

    @Test
    void aLoadStateThatIsNeitherLoadedNorNotFoundIsAFailureNeverANotLoadedUnit() {
        var masked = UnitShowFixture.ended("success", "exited", 0).replace("LoadState=loaded", "LoadState=masked");
        var result = UnitStatus.read(showing(masked), UnitShowFixture.MANAGER, UNIT);

        assertThat(causeOf(result)).isInstanceOf(UnitError.Unknown.class);
    }

    @Test
    void aStrayStandardErrorLineMeansUnreadableNotAbsent() {
        assertMalformed("Failed to connect to bus: No medium found\n" + UnitShowFixture.ended("success", "exited", 0));
        assertMalformed(UnitShowFixture.ended("success", "exited", 0) + "Warning: unit changed on disk\n");
    }

    @Test
    void aRepeatedKeyMeansUnreadable() {
        assertMalformed(UnitShowFixture.ended("success", "exited", 0) + "Result=exit-code\n");
    }

    @Test
    void aCutShortLastLineMeansUnreadable() {
        var whole = UnitShowFixture.ended("success", "exited", 0);

        assertMalformed(whole.substring(0, whole.length() - 1));
        assertMalformed(whole.substring(0, whole.length() - 20));
    }

    @Test
    void aCutShortLastLineThatNoRequestedPropertyDependsOnMeansUnreadable() {
        assertMalformed(UnitShowFixture.ended("success", "exited", 0) + "Description=a job");
    }

    @Test
    void aLineWhoseTextBeforeTheEqualsSignIsNotAPropertyNameMeansUnreadable() {
        assertMalformed(UnitShowFixture.ended("success", "exited", 0) + "Warning: unit a=b\n");
        assertMalformed("a b=c\n" + UnitShowFixture.ended("success", "exited", 0));
    }

    @Test
    void anEmptyOutputMeansUnreadable() {
        assertMalformed("");
    }

    @Test
    void aRequestedKeyThatIsMissingMeansUnreadable() {
        assertMalformed(UnitShowFixture.ended("success", "exited", 0).replace("InvocationID=0f1e2d3c4b5a69788796a5b4c3d2e1f0\n", ""));
    }

    @Test
    void aStatusThatIsNotANumberOrATimestampThatIsNotUtcMeansUnreadable() {
        assertMalformed(UnitShowFixture.ended("success", "exited", 0).replace("ExecMainStatus=0", "ExecMainStatus=zero"));
        assertMalformed(UnitShowFixture.ended("success", "exited", 0).replace("20:49:30 UTC", "20:49:30 CET"));
    }

    @Test
    void aFailedShowRunIsAFailureNotAStatus() {
        var failing = new UnitShowFixture.Showing(1, "Failed to connect to bus\n");

        assertThat(UnitStatus.read(failing, UnitShowFixture.MANAGER, UNIT).isFailure()).isTrue();
    }

    @Test
    void aValueMayBeEmptyAndIsThenTheValue() {
        var status = loaded(UnitShowFixture.ended("success", "exited", 0).replaceAll("ControlGroup=.*", "ControlGroup="));

        assertThat(status.controlGroup()).isEmpty();
    }

    @Test
    void theExitComesFromTheUnitStatusAloneNeverFromARcFileInAWorkspace(@TempDir Path workspace) throws Exception {
        Files.writeString(workspace.resolve("rc"), "7\n");
        Files.writeString(workspace.resolve("exit-code"), "7\n");

        var exit = ExitTable.exit(UnitStatus.read(showing(UnitShowFixture.ended("success", "exited", 0)), UnitShowFixture.MANAGER, UNIT).unwrap()).unwrap();

        assertThat(exit).isEqualTo(Exited.exited(0));
    }

    /// C-398c: the unit's own stop bound is read from the one `show` (`TimeoutStopUSec`, which is where `TimeoutStopSec=` of the unit file shows), as the span `systemctl` prints.
    @Test
    void theStopBoundIsTheUnitsOwnAsASpan() {
        assertThat(loaded(UnitShowFixture.ended("success", "exited", 0)).timeoutStop()).isEqualTo(Option.some(Duration.ofSeconds(30)));
        assertThat(loaded(UnitShowFixture.ended("success", "exited", 0).replace("TimeoutStopUSec=30s", "TimeoutStopUSec=1min 30s")).timeoutStop()).isEqualTo(Option.some(Duration.ofSeconds(90)));
        assertThat(loaded(UnitShowFixture.ended("success", "exited", 0).replace("TimeoutStopUSec=30s", "TimeoutStopUSec=infinity")).timeoutStop()).isEqualTo(Option.none());
    }

    @Test
    void aStopBoundThatIsMissingOrNotASpanIsMalformedNeverADefault() {
        assertMalformed(UnitShowFixture.ended("success", "exited", 0).replace("TimeoutStopUSec=30s\n", ""));
        assertMalformed(UnitShowFixture.ended("success", "exited", 0).replace("TimeoutStopUSec=30s", "TimeoutStopUSec=thirty"));
    }
}
