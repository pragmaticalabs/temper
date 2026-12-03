package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;

import static org.assertj.core.api.Assertions.assertThat;

/// A cgroup is named by names under `/sys/fs/cgroup` and nothing else (S2 fix list, item 2): a name that is empty, holds a `.` or
/// `..` component, an empty component or a NUL is `Unreadable`, and no file outside the cgroup root is read through it.
class CgroupNameConfinementTest {
    private static final String OUTSIDE = "/tmp/outside/memory.max";

    private static boolean isUnreadable(Result<Long> read) {
        return read.fold(cause -> cause instanceof Unreadable, _ -> false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"../../../tmp/outside", "temper.slice/../../../../tmp/outside", "/../../../tmp/outside", "a/./../../../../tmp/outside"})
    void aNameThatClimbsOutOfTheCgroupRootReadsNothingOutsideIt(String name, @TempDir Path root) {
        var host = FakeHost.under(root).file(OUTSIDE, "100\n");

        var read = Cgroups.cgroups(host.files()).memoryMax(name);

        assertThat(isUnreadable(read)).as("memory.max read through " + name + ", refused as Unreadable").isTrue();
    }

    /// Valid cgroups sit where each odd spelling would still land (the root, and `a/b`), so a name that is read anyway is seen.
    private static FakeHost cgroupsAt(Path root) {
        var host = FakeHost.under(root);

        for (var at : List.of("/sys/fs/cgroup", "/sys/fs/cgroup/a", "/sys/fs/cgroup/a/b")) {
            host.file(at + "/memory.max", "100\n")
                .file(at + "/memory.current", "10\n")
                .file(at + "/memory.stat", FakeHost.statText(FakeHost.stat(1, 1, 1, 1, 1)));
        }
        return host;
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/", "..", ".", "a/./b", "a//b", "a/", "x/..", "a/b/..", "a\u0000b", "temper.slice/..", "a/../a/b"})
    void aNameThatIsNotAPathOfNamesIsUnreadableForEveryPerCgroupEntry(String name, @TempDir Path root) {
        var cgroups = Cgroups.cgroups(cgroupsAt(root).files());

        assertThat(cgroups.memoryMax(name).isFailure()).as("memory.max of " + name).isTrue();
        assertThat(cgroups.pinned(name).isFailure()).as("pinned of " + name).isTrue();
    }

    @Test
    void aNestedNameAndTheSystemctlSpellingWithALeadingSlashAreStillRead(@TempDir Path root) {
        var nested = "temper.slice/temper-job-7.service";
        var docker = "user.slice/user-1001.slice/user@1001.service/app.slice/temper-docker.service";
        var host = FakeHost.under(root)
                           .file("/sys/fs/cgroup/" + nested + "/memory.max", "100\n")
                           .file("/sys/fs/cgroup/" + docker + "/memory.max", "200\n");

        assertThat(Cgroups.cgroups(host.files()).memoryMax(nested).unwrap()).isEqualTo(100L);
        assertThat(Cgroups.cgroups(host.files()).memoryMax("/" + docker).unwrap()).isEqualTo(200L);
    }
}
