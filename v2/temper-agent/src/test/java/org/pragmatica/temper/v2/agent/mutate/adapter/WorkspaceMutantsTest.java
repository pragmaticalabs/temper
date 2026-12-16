package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.spec.MutantDef;
import org.pragmatica.temper.v2.protocol.spec.WorkspaceConfinement;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S6-DEFS: the driver reads the mutant definitions ONLY from the prepared workspace. Failure inputs: a path that escapes it (`..`,
/// absolute, a symlink pointing out) and a file that is not there are each `REFUSED(preflight-undecided)`; the outside file is never read.
class WorkspaceMutantsTest {
    /// The file as the one mapper writes it (snake_case): the wire names have one source.
    private static final String JSON = WorkspaceMutants.MAPPER.writeAsString(new WorkspaceMutants.Document(List.of(MutantDef.mutantDef("m1",
                                                                                                                                  "a/B.java",
                                                                                                                                  "x",
                                                                                                                                  "y",
                                                                                                                                  List.of("BTest")))))
                                                              .unwrap();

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

        refusedOutside(WorkspaceMutants.read(workspace(), "../outside.json"), "../outside.json");
    }

    @Test
    void anAbsolutePath_isRefused() throws Exception {
        var absolute = outside().toString();

        refusedOutside(WorkspaceMutants.read(workspace(), absolute), absolute);
    }

    @Test
    void aSymlinkPointingOut_isRefused() throws Exception {
        var workspace = workspace();
        Files.createSymbolicLink(workspace.resolve("mutants.json"), outside());

        refusedOutside(WorkspaceMutants.read(workspace, "mutants.json"), "mutants.json");
    }

    @Test
    void aFileThatIsNotJson_isRefused() throws Exception {
        var workspace = workspace();
        Files.writeString(workspace.resolve("mutants.json"), "not json");

        assertThat(WorkspaceMutants.read(workspace, "mutants.json").isFailure()).isTrue();
    }

    @Test
    void aSymlinkedParentDirectoryLeadingOut_isRefused() throws Exception {
        var workspace = workspace();
        var outsideDir = Files.createDirectories(root.resolve("outside-dir"));

        Files.writeString(outsideDir.resolve("mutants.json"), JSON);
        Files.createSymbolicLink(workspace.resolve("defs"), outsideDir);

        refusedOutside(WorkspaceMutants.read(workspace, "defs/mutants.json"), "defs/mutants.json");
    }

    @Test
    void aSymlinkedParentDirectoryThatStaysInside_isRead() throws Exception {
        var workspace = workspace();
        var inside = Files.createDirectories(workspace.resolve("real"));

        Files.writeString(inside.resolve("mutants.json"), JSON);
        Files.createSymbolicLink(workspace.resolve("defs"), inside);

        assertThat(WorkspaceMutants.read(workspace, "defs/mutants.json").unwrap()).hasSize(1);
    }

    /// The reason every escape gives is `WorkspaceConfinement.OUTSIDE` (produced by `WorkspaceFiles`), the text the CLI gives at submit for the same file.
    private static void refusedOutside(Result<List<MutantDef>> result, String relative) {
        assertThat(result.isFailure()).isTrue();
        result.onFailure(cause -> assertThat(cause).isInstanceOf(WorkspaceMutants.Refused.class)
                                                   .extracting(found -> ((WorkspaceMutants.Refused) found).reason())
                                                   .isEqualTo(WorkspaceConfinement.OUTSIDE.apply(relative).message()));
    }
}
