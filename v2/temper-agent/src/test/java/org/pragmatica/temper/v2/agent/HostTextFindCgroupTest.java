package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// `HostText.find` for a per-cgroup entry: the file of the named cgroup, read against the entry's grammar; the file's absence
/// is an answer (`none`), a file that does not fit the grammar is a failure.
class HostTextFindCgroupTest {
    private static final String EVENTS = "oom 3\noom_kill 2\n";

    @Test
    void aCgroupsFileIsReadAtTheNamedCgroupsPath(@TempDir Path root) {
        var files = FakeHost.under(root).file(HostPath.CGROUP_MEMORY_EVENTS.in("a.slice").unwrap(),
                                              EVENTS).files();
        var found = HostText.find(files, HostPath.CGROUP_MEMORY_EVENTS, "a.slice").unwrap();

        assertThat(found.isPresent()).isTrue();
        assertThat(found.unwrap().plain("oom_kill").unwrap()).isEqualTo(2L);
    }

    @Test
    void aCgroupWithoutTheFileIsNoneNotAFailure(@TempDir Path root) {
        var files = FakeHost.under(root).file(HostPath.CGROUP_MEMORY_EVENTS.in("a.slice").unwrap(),
                                              EVENTS).files();
        var found = HostText.find(files, HostPath.CGROUP_MEMORY_EVENTS, "b.slice");

        assertThat(found.isSuccess()).isTrue();
        assertThat(found.unwrap().isEmpty()).isTrue();
    }

    @Test
    void aFileThatDoesNotFitItsGrammarIsAFailure(@TempDir Path root) {
        var files = FakeHost.under(root).file(HostPath.CGROUP_MEMORY_EVENTS.in("a.slice").unwrap(),
                                              "oom 3\n").files();

        assertThat(HostText.find(files, HostPath.CGROUP_MEMORY_EVENTS, "a.slice").isFailure()).isTrue();
    }
}
