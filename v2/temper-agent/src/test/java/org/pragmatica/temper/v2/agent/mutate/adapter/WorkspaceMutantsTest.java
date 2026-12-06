package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S6-DEFS: the driver reads the mutant definitions ONLY from the prepared workspace. Failure inputs: a path that escapes it (`..`,
/// absolute, a symlink pointing out) and a file that is not there are each `REFUSED(preflight-undecided)`; the outside file is never read.
class WorkspaceMutantsTest {
    private static final String JSON = "{\"mutants\":[{\"id\":\"m1\",\"file\":\"a/B.java\",\"oldText\":\"x\",\"newText\":\"y\",\"expect\":[\"BTest\"]}]}";

    @TempDir
    Path root;

    private Path workspace() throws Exception {
        return Files.createDirectories(root.resolve("ws"));
    }

    private Path outside() throws Exception {
        return Files.writeString(root.resolve("outside.json"), JSON);
    }

    @Test
    void aFileOfTheWorkspace_readsItsDefinitions() throws Exception {
        var workspace = workspace();
        Files.createDirectories(workspace.resolve(".temper"));
        Files.writeString(workspace.resolve(".temper/mutants.json"), JSON);

        var defs = WorkspaceMutants.read(workspace, ".temper/mutants.json").unwrap();

        assertThat(defs).singleElement().satisfies(def -> {
            assertThat(def.id()).isEqualTo("m1");
            assertThat(def.file()).isEqualTo("a/B.java");
            assertThat(def.oldText()).isEqualTo("x");
            assertThat(def.newText()).isEqualTo("y");
            assertThat(def.expect()).containsExactly("BTest");
        });
    }

    @Test
    void aFileThatIsNotThere_isRefusedPreflightUndecided() throws Exception {
        var refused = WorkspaceMutants.read(workspace(), ".temper/mutants.json");

        assertThat(refused.isFailure()).isTrue();
        refused.onFailure(cause -> assertThat(cause).isInstanceOf(WorkspaceMutants.Refused.class)
                                                    .extracting(found -> found.message())
                                                    .asString()
                                                    .contains("preflight-undecided"));
    }

    @Test
    void aDotDotPathOutOfTheWorkspace_isRefused() throws Exception {
        outside();

        assertThat(WorkspaceMutants.read(workspace(), "../outside.json").isFailure()).isTrue();
    }

    @Test
    void anAbsolutePath_isRefused() throws Exception {
        assertThat(WorkspaceMutants.read(workspace(), outside().toString()).isFailure()).isTrue();
    }

    @Test
    void aSymlinkPointingOut_isRefused() throws Exception {
        var workspace = workspace();
        Files.createSymbolicLink(workspace.resolve("mutants.json"), outside());

        assertThat(WorkspaceMutants.read(workspace, "mutants.json").isFailure()).isTrue();
    }

    @Test
    void aFileThatIsNotJson_isRefused() throws Exception {
        var workspace = workspace();
        Files.writeString(workspace.resolve("mutants.json"), "not json");

        assertThat(WorkspaceMutants.read(workspace, "mutants.json").isFailure()).isTrue();
    }
}
