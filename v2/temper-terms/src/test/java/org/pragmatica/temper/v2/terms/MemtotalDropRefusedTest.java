package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/// r2 §1.2: EVERY derive reads live and refuses 82 memtotal-drop when live total < the file's memtotal; so does `check`.
/// File memtotal = 67108864000 = 65536000 kB. Live at or above the file holds (G3 §5: only a drop is unsafe).
/// Failure input: a derive that skips the drop check prints a number built on memory the host no longer has.
class MemtotalDropRefusedTest {
    private static final long FILE_KB = 65_536_000L;

    static Stream<String> checkedCommands() {
        return Stream.concat(Commands.deriveCommands().stream(), Stream.of("check"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("checkedCommands")
    void liveBelowFile_byOneKilobyte_isRefused82(String command, @TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.meminfo(FILE_KB - 1, 1, 1));

        Asserts.refused(Commands.run(command, terms, meminfo), 82, "memtotal-drop", command);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("checkedCommands")
    void liveEqualToFile_isNotADrop(String command, @TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.meminfo(FILE_KB, 1, 1));

        Asserts.oneInteger(Commands.run(command, terms, meminfo), command);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("checkedCommands")
    void liveAboveFile_theFileHolds(String command, @TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.meminfo(FILE_KB + 8_388_608L, 1, 1));

        Asserts.oneInteger(Commands.run(command, terms, meminfo), command);
    }

    @Test
    void deriveAboveLive_usesTheFilesMemtotal_notLives(@TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.meminfo(FILE_KB + 8_388_608L, 1, 1));

        assertThat(Commands.run("derive q", terms, meminfo).stdout()).isEqualTo("46472888320\n");
        assertThat(Commands.run("derive bmax", terms, meminfo).stdout()).isEqualTo("50331648000\n");
        assertThat(Commands.run("derive h_nominal", terms, meminfo).stdout()).isEqualTo("44862263239\n");
        assertThat(Commands.run("derive headroom_base", terms, meminfo).stdout()).isEqualTo("64894271488\n");
    }

    @Test
    void get_doesNotReadLive_soADropDoesNotRefuseIt(@TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);

        assertThat(Commands.run("get memtotal", terms, dir.resolve("no-meminfo")).stdout()).isEqualTo("67108864000\n");
    }

    @Test
    void live_reportsTheDroppedValue_itIsTheMeasurement(@TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.meminfo(FILE_KB - 1, 1, 1));

        assertThat(Commands.run("live total", terms, meminfo).stdout()).isEqualTo("67108862976\n");
    }
}
