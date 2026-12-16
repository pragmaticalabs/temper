package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.protocol.spec.MutantDef;

import static org.assertj.core.api.Assertions.assertThat;

/// MU6 over a real directory: a mutant is applied exactly once, restored byte for byte and checked; a file outside the workspace is
/// never touched.
class WorkspaceEditsTest {
    @TempDir
    Path workspace;

    @TempDir
    Path elsewhere;

    private MutantDef def(String file, String old) {
        return MutantDef.mutantDef("m1", file, old, "b", List.of("ATest"));
    }

    @Test
    void applyEditsTheFile_andRestoreWritesTheOriginalBack() throws Exception {
        Files.writeString(workspace.resolve("A.java"), "x a y");
        var edits = WorkspaceEdits.workspaceEdits(workspace);

        var original = edits.apply(def("A.java", "a")).unwrap();

        assertThat(Files.readString(workspace.resolve("A.java"))).isEqualTo("x b y");
        assertThat(edits.restore(original).isSuccess()).isTrue();
        assertThat(Files.readString(workspace.resolve("A.java"))).isEqualTo("x a y");
    }

    @Test
    void aTextThatIsThereTwice_orNotAtAll_isNotApplied_andTheFileIsUntouched() throws Exception {
        Files.writeString(workspace.resolve("A.java"), "a a");
        var edits = WorkspaceEdits.workspaceEdits(workspace);

        assertThat(edits.apply(def("A.java", "a")).isFailure()).isTrue();
        assertThat(edits.apply(def("A.java", "q")).isFailure()).isTrue();
        assertThat(Files.readString(workspace.resolve("A.java"))).isEqualTo("a a");
    }

    @Test
    void aRestoreWhoseBytesAreNotTheOriginals_isAFailure() throws Exception {
        Files.writeString(workspace.resolve("A.java"), "x a y");
        var edits = WorkspaceEdits.workspaceEdits(workspace);
        var original = edits.apply(def("A.java", "a")).unwrap();
        var forged = org.pragmatica.temper.v2.agent.mutate.Edits.Original.original(original.file(), original.text(), "0".repeat(64));

        assertThat(edits.restore(forged).isFailure()).isTrue();
    }

    @Test
    void aFileOutsideTheWorkspace_isRefused() {
        assertThat(WorkspaceEdits.workspaceEdits(workspace).apply(def("../outside.java", "a")).isFailure()).isTrue();
    }

    /// #406: a file under a directory that is not there is absent for `apply` (typed `Absent`, so the mutant is `APPLY-INVALID`), and nothing is created.
    @Test
    void aFileUnderAMissingDirectory_isAbsent_andNothingIsCreated() {
        var failure = WorkspaceEdits.workspaceEdits(workspace).apply(def("no/such/A.java", "a"));

        assertThat(failure.isFailure()).isTrue();
        failure.onFailure(cause -> assertThat(cause).isInstanceOf(HostError.Absent.class));
        assertThat(workspace.resolve("no")).doesNotExist();
    }

    // ---- C-V242-R1 item 3: ONE confinement, checked at the open

    private Path outsideFile() throws Exception {
        return Files.writeString(elsewhere.resolve("A.java"), "x a y");
    }

    @Test
    void aCommittedSymlinkToAFileOutside_isRefused_andTheOutsideFileIsNeverWritten() throws Exception {
        var outside = outsideFile();

        Files.createDirectories(workspace.resolve("src"));
        Files.createSymbolicLink(workspace.resolve("src/A.java"), outside);

        assertThat(WorkspaceEdits.workspaceEdits(workspace).apply(def("src/A.java", "a")).isFailure()).as("apply through a symlink").isTrue();
        assertThat(Files.readString(outside)).isEqualTo("x a y");
    }

    @Test
    void aSymlinkedParentDirectoryLeadingOutside_isRefused_andTheOutsideFileIsNeverWritten() throws Exception {
        var outside = outsideFile();

        Files.createSymbolicLink(workspace.resolve("src"), outside.getParent());

        assertThat(WorkspaceEdits.workspaceEdits(workspace).apply(def("src/A.java", "a")).isFailure()).as("apply below a symlinked directory").isTrue();
        assertThat(Files.readString(outside)).isEqualTo("x a y");
    }

    @Test
    void aSymlinkPlantedAfterTheDefinitionsWereLoaded_isRefusedAtTheEdit() throws Exception {
        var outside = outsideFile();

        Files.writeString(workspace.resolve("A.java"), "x a y");
        Files.writeString(workspace.resolve("mutants.json"),
                          WorkspaceMutants.MAPPER.writeAsString(new WorkspaceMutants.Document(List.of(def("A.java", "a")))).unwrap());
        var definitions = WorkspaceMutants.read(workspace, "mutants.json").unwrap();

        Files.delete(workspace.resolve("A.java"));
        Files.createSymbolicLink(workspace.resolve("A.java"), outside);

        assertThat(WorkspaceEdits.workspaceEdits(workspace).apply(definitions.getFirst()).isFailure()).as("apply after the swap").isTrue();
        assertThat(Files.readString(outside)).isEqualTo("x a y");
    }

    @Test
    void aSymlinkPlantedBetweenTheEditAndTheRestore_isRefused_andTheOutsideFileIsNeverWritten() throws Exception {
        var outside = outsideFile();

        Files.writeString(workspace.resolve("A.java"), "x a y");
        var edits = WorkspaceEdits.workspaceEdits(workspace);
        var original = edits.apply(def("A.java", "a")).unwrap();

        Files.delete(workspace.resolve("A.java"));
        Files.createSymbolicLink(workspace.resolve("A.java"), outside);

        assertThat(edits.restore(original).isFailure()).as("restore through a symlink").isTrue();
        assertThat(Files.readString(outside)).isEqualTo("x a y");
    }
}
