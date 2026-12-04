package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// A cgroup is named by names under `/sys/fs/cgroup` and nothing else (S2 fix list, item 2): a name that is empty, holds a `.` or
/// `..` component, an empty component or a NUL is `Unreadable`, and no file outside the cgroup root is read through it.
class CgroupNameConfinementTest {
    private static final String OUTSIDE = "/tmp/outside/memory.max";

    @ParameterizedTest
    @ValueSource(strings = {"../../../tmp/outside", "temper.slice/../../../../tmp/outside", "/../../../tmp/outside", "a/./../../../../tmp/outside"})
    void aNameThatClimbsOutOfTheCgroupRootReadsNothingOutsideIt(String name, @TempDir Path root) {
        var host = FakeHost.under(root).file(OUTSIDE, "100\n");

        var read = Cgroups.cgroups(host.files()).memoryMax(name);

        assertThat(FakeHost.isUnreadable(read)).as("memory.max read through " + name + ", refused as Unreadable").isTrue();
    }

    /// Valid cgroups sit where each odd spelling would still land (the root, and `a/b`), so a name that is read anyway is seen.
    private static FakeHost cgroupsAt(Path root) {
        var host = FakeHost.under(root);
        var cgroupRoot = Path.of(HostPath.ROOT_MEMORY_STAT.path()).getParent();

        for (var at : List.of(cgroupRoot, cgroupRoot.resolve("a"), cgroupRoot.resolve("a/b"))) {
            host.file(at.resolve("memory.max").toString(), "100\n")
                .file(at.resolve("memory.current").toString(), "10\n")
                .file(at.resolve("memory.stat").toString(), FakeHost.statText(FakeHost.stat(1, 1, 1, 1, 1)));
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
                           .file(HostPath.CGROUP_MEMORY_MAX.in(nested).unwrap(), "100\n")
                           .file(HostPath.CGROUP_MEMORY_MAX.in(docker).unwrap(), "200\n");

        assertThat(Cgroups.cgroups(host.files()).memoryMax(nested).unwrap()).isEqualTo(100L);
        assertThat(Cgroups.cgroups(host.files()).memoryMax("/" + docker).unwrap()).isEqualTo(200L);
    }
}
