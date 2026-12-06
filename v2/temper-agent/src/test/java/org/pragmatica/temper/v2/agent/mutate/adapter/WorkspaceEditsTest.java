package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.mutate.MutantDef;

import static org.assertj.core.api.Assertions.assertThat;

/// MU6 over a real directory: a mutant is applied exactly once, restored byte for byte and checked; a file outside the workspace is
/// never touched.
class WorkspaceEditsTest {
    @TempDir
    Path workspace;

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
}
