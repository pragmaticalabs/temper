package org.pragmatica.temper.v2.cli;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// S8 N1 (D:1568-1571): `retire-v1.sh` moves v1's shim and its lib dir under `~/.local/lib/temper-v1-retired/`. It moves, never
/// deletes, and a second run changes nothing. A fixture HOME stands for the real one.
class RetireV1Test {
    @TempDir
    Path sandbox;

    private Path home() throws Exception {
        return Files.createDirectories(sandbox.resolve("home"));
    }

    private static Set<String> names(Path root) throws Exception {
        try (var all = PathInstallFixtures.everything(root)) {
            return all.map(path -> root.relativize(path).toString()).collect(Collectors.toSet());
        }
    }

    @Test
    void retire_movesTheShimAndTheLibDir_keepingEveryFile() throws Exception {
        var home = home();

        PathInstallFixtures.fakeV1(home);
        var ran = PathInstallFixtures.retire(home);
        var retired = PathInstallFixtures.retired(home);

        assertThat(ran.code()).isZero();
        assertThat(Files.exists(PathInstallFixtures.v1Shim(home), LinkOption.NOFOLLOW_LINKS)).isFalse();
        assertThat(Files.exists(home.resolve(".local/lib/temper"), LinkOption.NOFOLLOW_LINKS)).isFalse();
        assertThat(retired.resolve("bin/temper")).hasContent(PathInstallFixtures.V1_SHIM);
        assertThat(retired.resolve("lib/temper-cli.jar")).hasBinaryContent(PathInstallFixtures.V1_JAR);
        assertThat(retired.resolve("lib/temper-cli.jar.bak-1")).hasBinaryContent(new byte[]{1});
    }

    @Test
    void retire_twice_changesNothingTheSecondTime() throws Exception {
        var home = home();

        PathInstallFixtures.fakeV1(home);
        PathInstallFixtures.retire(home);
        var after = names(home);
        var again = PathInstallFixtures.retire(home);

        assertThat(again.code()).isZero();
        assertThat(names(home)).isEqualTo(after);
        assertThat(PathInstallFixtures.retired(home).resolve("lib/temper-cli.jar")).hasBinaryContent(PathInstallFixtures.V1_JAR);
    }

    private static Path movesFile(Path home) {
        var moves = PathInstallFixtures.retired(home).resolve("MOVES");

        assertThat(Files.exists(moves)).as("retire-v1 must record its moves in MOVES (%s)", moves).isTrue();
        return moves;
    }

    private static String moves(Path home) throws Exception {
        return Files.readString(movesFile(home));
    }

    private static String expectedMoves(Path home) {
        var retired = PathInstallFixtures.retired(home);

        return PathInstallFixtures.v1Shim(home) + "\t" + retired.resolve("bin/temper") + "\n"
               + home.resolve(".local/lib/temper") + "\t" + retired.resolve("lib") + "\n";
    }

    @Test
    void retire_recordsBothMoves_asAbsoluteOriginalAndRetiredPaths() throws Exception {
        var home = home();

        PathInstallFixtures.fakeV1(home);
        PathInstallFixtures.retire(home);

        assertThat(moves(home)).isEqualTo(expectedMoves(home));
    }

    @Test
    void retire_twice_leavesTheRecordByteIdentical() throws Exception {
        var home = home();

        PathInstallFixtures.fakeV1(home);
        PathInstallFixtures.retire(home);
        var first = Files.readAllBytes(movesFile(home));
        PathInstallFixtures.retire(home);

        assertThat(Files.readAllBytes(movesFile(home))).isEqualTo(first);
    }

    @Test
    void partialEarlierRun_onlyTheShimMoved_endsWithBothMovesListed() throws Exception {
        var home = home();
        var retired = PathInstallFixtures.retired(home);

        PathInstallFixtures.fakeV1(home);
        Files.createDirectories(retired.resolve("bin"));
        Files.move(PathInstallFixtures.v1Shim(home), retired.resolve("bin/temper"));
        var ran = PathInstallFixtures.retire(home);

        assertThat(ran.code()).isZero();
        assertThat(moves(home)).isEqualTo(expectedMoves(home));
    }

    @Test
    void everyListedRetiredPathExists_andEveryListedOriginalIsAbsent() throws Exception {
        var home = home();

        PathInstallFixtures.fakeV1(home);
        PathInstallFixtures.retire(home);
        var lines = moves(home).lines().toList();

        assertThat(lines).hasSize(2);
        for (var line : lines) {
            var parts = line.split("\t");

            assertThat(parts).hasSize(2);
            assertThat(Path.of(parts[0])).isAbsolute();
            assertThat(Files.exists(Path.of(parts[0]), LinkOption.NOFOLLOW_LINKS)).isFalse();
            assertThat(Files.exists(Path.of(parts[1]), LinkOption.NOFOLLOW_LINKS)).isTrue();
        }
    }

    @Test
    void noV1_isAnOk_andCreatesNothing() throws Exception {
        var home = home();
        var ran = PathInstallFixtures.retire(home);

        assertThat(ran.code()).isZero();
        assertThat(names(home)).isEmpty();
    }

    @Test
    void retiredDirAlreadyHoldsTheName_refuses_andOverwritesNothing() throws Exception {
        var home = home();

        PathInstallFixtures.fakeV1(home);
        Files.createDirectories(PathInstallFixtures.retired(home).resolve("bin"));
        Files.writeString(PathInstallFixtures.retired(home).resolve("bin/temper"), "older retired shim");
        var ran = PathInstallFixtures.retire(home);

        assertThat(ran.code()).isEqualTo(31);
        assertThat(PathInstallFixtures.retired(home).resolve("bin/temper")).hasContent("older retired shim");
        assertThat(PathInstallFixtures.v1Shim(home)).hasContent(PathInstallFixtures.V1_SHIM);
        assertThat(PathInstallFixtures.v1Jar(home)).hasBinaryContent(PathInstallFixtures.V1_JAR);
    }

    @Test
    void v2Link_isNeverMovedByRetire() throws Exception {
        var home = home();

        PathInstallFixtures.fakeV1(home);
        PathInstallFixtures.retire(home);
        var link = PathInstallFixtures.v1Shim(home);
        var target = home.resolve(".temper/cli/bin/temper");

        Files.createDirectories(target.getParent());
        Files.writeString(target, "#!/bin/sh\n");
        Files.createSymbolicLink(link, target);
        var ran = PathInstallFixtures.retire(home);

        assertThat(ran.code()).isZero();
        assertThat(Files.readSymbolicLink(link)).isEqualTo(target);
    }
}
