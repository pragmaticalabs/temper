package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// The three-way presence read for a file that is not read as text (C-S2-HOSTREAD M2, lead's decision for the program `atq`):
/// `true` when the host answers the file's attributes, `false` on no such file or directory, `Unreadable` for every other way the
/// question can end. Nothing is decoded (a binary is present though its text cannot be decoded) and nothing is probed (a
/// directory that cannot be entered is `Unreadable`, never "not there").
class HostPresenceTest {
    private static String answer(Result<Boolean> result) {
        return result.fold(cause -> cause.getClass().getSimpleName(), there -> "present=" + there);
    }

    @Test
    void aFileThereIsPresent(@TempDir Path root) {
        var files = FakeHost.under(root).file("/work/tool", "text").files();

        assertThat(answer(files.present("/work/tool"))).isEqualTo("present=true");
    }

    @Test
    void aFileThatIsNotThereIsNotPresent(@TempDir Path root) {
        assertThat(answer(FakeHost.under(root).files().present("/work/tool"))).isEqualTo("present=false");
    }

    @Test
    void aBinaryIsPresentThoughItsTextCannotBeDecoded(@TempDir Path root) throws IOException {
        var shell = Path.of("/bin/sh");
        assumeTrue(Files.isReadable(shell), "no /bin/sh on this host");
        Files.createDirectories(root.resolve("./work"));
        Files.copy(shell.toRealPath(), root.resolve("./work/tool"), StandardCopyOption.COPY_ATTRIBUTES);
        var files = HostAdapters.rootedFiles(root);

        assertThat(answer(files.present("/work/tool"))).isEqualTo("present=true");
        assertThat(files.find("/work/tool").isFailure()).as("the text read of a binary is a failure, which is why presence is its own read").isTrue();
    }

    @Test
    void aFileWithMode000IsPresentItsAttributesAreStillRead(@TempDir Path root) throws IOException {
        var files = FakeHost.under(root).file("/work/tool", "text").files();
        var file = root.resolve("./work/tool");

        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));

        assertThat(answer(files.present("/work/tool"))).isEqualTo("present=true");
    }

    @Test
    void aFileUnderADirectoryThatCannotBeEnteredIsUnreadableNeverNotThere(@TempDir Path root) throws IOException {
        var files = FakeHost.under(root).file("/work/tool", "text").files();
        var dir = root.resolve("./work");
        var file = dir.resolve("tool");

        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("---------"));
        try {
            assumeTrue(!Files.isReadable(file) && cannotStat(file), "mode 000 does not stop this user from examining " + file);
            assertThat(answer(files.present("/work/tool"))).isEqualTo("Unreadable");
        } finally {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    @Test
    void aPathBelowAFileIsNotThere(@TempDir Path root) {
        var files = FakeHost.under(root).file("/work", "a file where a directory should be").files();

        assertThat(answer(files.present("/work/tool"))).isEqualTo("present=false");
    }

    @Test
    void aPathLeavingTheRootIsRefused(@TempDir Path root) {
        assertThat(answer(HostAdapters.rootedFiles(root).present("/../outside"))).isEqualTo("Malformed");
    }

    @Test
    void aRootThatIsNullIsRefusedWhereTheSeamIsBuilt() {
        assertThatThrownBy(() -> HostAdapters.rootedFiles(null)).hasMessageContaining("Rooted.root");
    }

    private static boolean cannotStat(Path file) {
        try {
            Files.readAttributes(file, BasicFileAttributes.class);
            return false;
        } catch (IOException e) {
            return true;
        }
    }
}
