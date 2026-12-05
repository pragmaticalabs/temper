package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostPrograms;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.agent.seam.HostTree;

import static org.assertj.core.api.Assertions.assertThat;

/// The entry points that read through a `HostPath` entry so no caller computes a host path (the ACCESS gate): a per-process
/// file, a per-cgroup `find`, the directories the tree lists, and the programs.
class HostTableEntryPointsTest {
    @Test
    void aPerProcessFileIsReadAtItsPidAndAgainstItsGrammar(@TempDir Path dir) {
        var files = FakeHost.under(dir)
                            .file(HostPath.PROC_STATUS.of(4242), "Uid:\t1\t1\t1\t1\nGid:\t1\t1\t1\t1\nGroups:\t7 8\n")
                            .file(HostPath.PROC_STATUS.of(77), "Uid:\t2\t2\t2\t2\nGid:\t2\t2\t2\t2\nGroups:\n")
                            .files();

        assertThat(HostText.read(files, HostPath.PROC_STATUS, 4242).flatMap(table -> table.tokens("Groups")).unwrap()).containsExactly(7L, 8L);
        assertThat(HostText.read(files, HostPath.PROC_STATUS, 77).flatMap(table -> table.plain("Uid")).unwrap()).isEqualTo(2L);
        assertThat(HostText.read(files, HostPath.PROC_STATUS, 5).isFailure()).as("a pid with no file").isTrue();
    }

    @Test
    void aPerCgroupFileIsFoundAtItsCgroupAbsentIsNoneAndATextThatDoesNotFitIsAFailure(@TempDir Path dir) {
        var files = FakeHost.under(dir)
                            .file(HostPath.CGROUP_OOM_GROUP.in("a.slice").unwrap(), "1\n")
                            .file(HostPath.CGROUP_OOM_GROUP.in("b.slice").unwrap(), "one\n")
                            .files();

        assertThat(HostText.find(files, HostPath.CGROUP_OOM_GROUP, "a.slice").unwrap().map(HostTable::number).unwrap().unwrap()).isEqualTo(1L);
        assertThat(HostText.find(files, HostPath.CGROUP_OOM_GROUP, "none.slice").unwrap().isEmpty()).as("absent is none").isTrue();
        assertThat(HostText.find(files, HostPath.CGROUP_OOM_GROUP, "b.slice").isFailure()).as("not a number").isTrue();
    }

    @Test
    void theTreeListsAListedEntryByItsTablePath() {
        var asked = new ArrayList<String>();
        HostTree tree = path -> record(asked, path);

        tree.children(HostPath.CGROUP_ROOT);
        tree.children(HostPath.CGROUP_DIR, "temper.slice/x.service");
        assertThat(asked).containsExactly(HostPath.CGROUP_ROOT.path(), HostPath.CGROUP_DIR.in("temper.slice/x.service").unwrap());
    }

    private static Result<List<String>> record(List<String> asked, String path) {
        asked.add(path);
        return Result.success(List.of());
    }

    @Test
    void aProgramIsAskedAboutAndRunByItsTablePath(@TempDir Path dir) {
        var host = FakeHost.under(dir);
        var commands = new FakeCommands().on(HostPath.ATQ.path(), 3, "out\n");

        assertThat(HostPrograms.present(host.files(), HostPath.ATQ).unwrap()).as("not installed").isFalse();
        assertThat(HostPrograms.present(host.file(HostPath.ATQ.path(), "#!/bin/sh\n").files(), HostPath.ATQ).unwrap()).as("installed").isTrue();
        assertThat(HostPrograms.run(commands, HostPath.ATQ).unwrap().exit()).as("a non-zero exit is an answer").isEqualTo(3);
        assertThat(commands.calls()).containsExactly(HostPath.ATQ.path());
    }

    @Test
    void aProgramThatCannotBeStartedIsUnreadableAndNamesItsPath() {
        var failure = HostPrograms.run(new FakeCommands().unstartable(HostPath.ATQ.path()), HostPath.ATQ);

        assertThat(failure.isFailure()).isTrue();
        assertThat(ReadKind.message(failure)).startsWith("Cannot read " + HostPath.ATQ.path() + ": ");
    }
}
