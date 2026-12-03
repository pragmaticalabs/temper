package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;

import static org.assertj.core.api.Assertions.assertThat;

/// GAP-4 under C-S2-HOSTREAD's three-way read: `atq` is "absent" (the fence by absence, quiet) only when the host answers no such file
/// or directory (ENOENT); a program that is there and cannot be started is `unreadable`, which fails the read (WP5 turns that into
/// `H=0` plus an alarm), never the fence and never quiet. The fake answers in the JDK's own spelling of each errno (JDK 25: `Exec failed, error: 2 (No such file
/// or directory)`; JDK 17 to 21 spelt `error=2, No such file or directory`), and the last three tests pin that spelling against the real
/// process runner, so the fake cannot drift from what the adapter reports.
class AtqStartFailureDriftUnitTest {
    private static String how(Result<?> result) {
        return result.fold(cause -> cause.getClass().getSimpleName(), reading -> "read");
    }

    private static String message(Result<?> result) {
        return result.fold(cause -> cause.message(), reading -> "read");
    }

    private static Path denied(Path dir) throws IOException {
        var script = dir.resolve("atq");

        Files.writeString(script, "#!/bin/sh\nexit 0\n");
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("---------"));
        return script;
    }

    @Test
    void anAtqThatIsThereButCannotBeStartedIsUnreadableNotTheFence(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.unreadable(DriftFixture.ATQ);

        assertThat(how(fixture.read())).isEqualTo("Unreadable");
        assertThat(message(fixture.read())).contains(DriftFixture.ATQ);
    }

    @Test
    void anErrnoThatMerelyStartsWithTwoIsNotAbsence(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.notStarted(DriftFixture.ATQ, "Exec failed, error: 20 (Not a directory)");

        assertThat(how(fixture.read())).isEqualTo("Unreadable");
    }

    @Test
    void anAtqThatIsNotInstalledIsStillTheFenceByAbsence(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.absent(DriftFixture.ATQ);

        assertThat(fixture.readOk().headroomZero()).isFalse();
    }

    @Test
    void aRealAtqWithNoPermissionToRunIsUnreadableNotTheFence(@TempDir Path dir) throws IOException {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.via(DriftFixture.ATQ, HostAdapters.processRunner(), List.of(denied(dir).toString()));

        assertThat(how(fixture.read())).isEqualTo("Unreadable");
    }

    @Test
    void aRealAtqThatIsNotThereIsTheFenceByAbsence(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.via(DriftFixture.ATQ, HostAdapters.processRunner(), List.of(dir.resolve("no-such-atq").toString()));

        assertThat(fixture.readOk().headroomZero()).isFalse();
    }

    @Test
    void theJdkSpellsAMissingProgramAsErrorTwoAndAProgramItMayNotRunAsErrorThirteen(@TempDir Path dir) throws IOException {
        var runner = HostAdapters.processRunner();

        assertThat(message(runner.run(List.of(dir.resolve("no-such-atq").toString())))).contains("error: 2 (No such file or directory)");
        assertThat(message(runner.run(List.of(denied(dir).toString())))).contains("error: 13 (Permission denied)");
    }
}
