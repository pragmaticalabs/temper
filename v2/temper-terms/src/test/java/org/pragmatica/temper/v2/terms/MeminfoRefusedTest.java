package org.pragmatica.temper.v2.terms;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// The live reader is the one /proc/meminfo reader (r4 §0 claim 4). A meminfo it cannot read as bytes is refused
/// (meminfo-parse, 83), never read as 0: a missing MemTotal would otherwise read as a drop or as no drop.
class MeminfoRefusedTest {
    static Stream<Arguments> unreadableMeminfo() {
        var ok = Fixtures.liveMeminfo();
        return Stream.of(Arguments.of("empty", ""),
                         Arguments.of("no MemTotal", ok.replace("MemTotal:       65536000 kB\n", "")),
                         Arguments.of("no MemFree", ok.replace("MemFree:        12345678 kB\n", "")),
                         Arguments.of("no KReclaimable", ok.replace("KReclaimable:   2345 kB\n", "")),
                         Arguments.of("MB unit", ok.replace("MemTotal:       65536000 kB", "MemTotal:       65536 MB")),
                         Arguments.of("no unit", ok.replace("MemTotal:       65536000 kB", "MemTotal:       65536000")),
                         Arguments.of("negative", ok.replace("MemFree:        12345678 kB", "MemFree:        -5 kB")),
                         Arguments.of("not a number", ok.replace("MemFree:        12345678 kB", "MemFree:        lots kB")),
                         Arguments.of("duplicate field", ok + "MemFree:        1 kB\n"),
                         Arguments.of("float", ok.replace("MemFree:        12345678 kB", "MemFree:        1.5 kB")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unreadableMeminfo")
    void unreadableMeminfo_isRefused83MeminfoParse_byEveryLiveReader(String name, String content, @TempDir Path dir) {
        var meminfo = Fixtures.write(dir, "meminfo", content);
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);

        for (var command : List.of("live total", "live free", "live kreclaimable", "derive q", "check")) {
            Asserts.refused(Commands.run(command, terms, meminfo), 83, "meminfo-parse", name + " / " + command);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"live total", "derive q", "check"})
    void invalidUtf8Meminfo_isRefused83MeminfoParse(String command, @TempDir Path dir) throws IOException {
        var meminfo = dir.resolve("meminfo");
        Files.write(meminfo, new byte[]{'M', 'e', 'm', 'T', 'o', 't', 'a', 'l', ':', ' ', (byte) 0xff, (byte) 0xfe, '\n'});
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);

        Asserts.refused(Commands.run(command, terms, meminfo), 83, "meminfo-parse", command);
    }

    @Test
    void missingMeminfoFile_isRefused83MeminfoParse(@TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);

        Asserts.refused(Commands.run("live total", terms, dir.resolve("absent")), 83, "meminfo-parse", "live total");
    }

    @Test
    void linesOfOtherFields_areNotRead_soTheirGarbageDoesNotRefuse(@TempDir Path dir) {
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo() + "HugePages_Total:       lots\nBogus: x y z\n");
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);

        assertThat(Commands.run("live total", terms, meminfo).stdout()).isEqualTo("67108864000\n");
    }
}
