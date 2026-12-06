package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// GAP-4 under C-S2-HOSTREAD's three-way read, in the lead's form (no text of a start failure is ever parsed): `atq` is asked about
/// first (`HostFiles.present`). Not there is the fence by absence, quiet, and it is never run. There, it is run, and ANY start
/// failure is `unreadable`, which fails the read (WP5 turns that into `H=0` plus an alarm), never the fence and never quiet. The
/// fake runner stands for a start failure; the real-runner tests use files of their own, run through the production `boundedRunner`:
/// a healthy binary, a file with mode 000, and a file there that is not executable.
class AtqStartFailureDriftUnitTest {
    private static Path onDisk(Path dir) {
        return dir.resolve("." + HostPath.ATQ.path());
    }

    private static Path installAs(Path dir, String mode, String text) throws IOException {
        var file = onDisk(dir);

        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString(mode));
        return file;
    }

    @Test
    void anInstalledAtqThatCannotBeStartedIsUnreadableNotTheFence(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir).atqInstalled();

        fixture.commands.unstartable(DriftFixture.ATQ);

        assertThat(ReadKind.of(fixture.read())).isEqualTo("unreadable");
        assertThat(ReadKind.message(fixture.read())).contains("Cannot read " + HostPath.ATQ.path() + ": ");
    }

    @Test
    void anAtqThatIsNotInstalledIsTheFenceByAbsenceAndIsNeverRun(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        assertThat(fixture.readOk().headroomZero()).isFalse();
        assertThat(fixture.commands.calls()).doesNotContain(DriftFixture.ATQ);
    }

    @Test
    void aRealAtqWithMode000IsPresentAndItsStartFailureIsUnreadable(@TempDir Path dir) throws IOException {
        var fixture = DriftFixture.clean(dir);
        var file = installAs(dir, "---------", "#!/bin/sh\nexit 0\n");

        fixture.commands.via(DriftFixture.ATQ, HostAdapters.boundedRunner(java.time.Duration.ofSeconds(30)), List.of(file.toString()));

        assertThat(ReadKind.of(fixture.read())).isEqualTo("unreadable");
    }

    @Test
    void aRealAtqThatIsThereButNotExecutableIsUnreadable(@TempDir Path dir) throws IOException {
        var fixture = DriftFixture.clean(dir);
        var file = installAs(dir, "rw-r--r--", "#!/bin/sh\nexit 0\n");

        fixture.commands.via(DriftFixture.ATQ, HostAdapters.boundedRunner(java.time.Duration.ofSeconds(30)), List.of(file.toString()));

        assertThat(ReadKind.of(fixture.read())).isEqualTo("unreadable");
    }

    @Test
    void aHealthyBinaryAtqThatRefusesIsQuietAndOneThatListsIsDrift(@TempDir Path dir) throws IOException {
        var shell = Path.of("/bin/sh");
        assumeTrue(Files.isExecutable(shell), "no /bin/sh on this host");
        var fixture = DriftFixture.clean(dir);
        var file = onDisk(dir);

        Files.createDirectories(file.getParent());
        Files.copy(shell.toRealPath(), file, StandardCopyOption.COPY_ATTRIBUTES);

        fixture.commands.via(DriftFixture.ATQ, HostAdapters.boundedRunner(java.time.Duration.ofSeconds(30)), List.of(file.toString(), "-c", "exit 1"));
        assertThat(fixture.readOk().headroomZero()).isFalse();

        fixture.commands.via(DriftFixture.ATQ, HostAdapters.boundedRunner(java.time.Duration.ofSeconds(30)), List.of(file.toString(), "-c", "exit 0"));
        assertThat(fixture.readOk().headroomZero()).isTrue();
    }

    @Test
    void anAtqUnderADirectoryThatCannotBeEnteredIsUnreadableNeverTheFence(@TempDir Path dir) throws IOException {
        var fixture = DriftFixture.clean(dir);
        var parent = installAs(dir, "rwxr-xr-x", "#!/bin/sh\n").getParent();

        Files.setPosixFilePermissions(parent, PosixFilePermissions.fromString("---------"));
        try {
            assumeTrue(!Files.isReadable(onDisk(dir)) && !Files.isExecutable(parent), "mode 000 does not stop this user from entering " + parent);
            assertThat(ReadKind.of(fixture.read())).isEqualTo("unreadable");
            assertThat(fixture.commands.calls()).doesNotContain(DriftFixture.ATQ);
        } finally {
            Files.setPosixFilePermissions(parent, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }
}
