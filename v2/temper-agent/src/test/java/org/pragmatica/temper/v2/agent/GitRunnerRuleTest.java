package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V226-R1 item 3, structural: the source bundle code runs git through the agent's one bounded runner (`HostAdapters.boundedRunner`,
/// every call under a deadline) and names the unbounded `processRunner` nowhere, in main code or in its tests. The runner is named in
/// `SourceWorkspace`, and every git call of that class passes the one call site.
class GitRunnerRuleTest {
    private static final Path MAIN = Path.of("src/main/java");
    private static final Path TEST = Path.of("src/test/java");
    private static final String WORKSPACE = "SourceWorkspace.java";

    private static List<Path> sourceBundleFiles() throws IOException {
        try (Stream<Path> walk = Stream.concat(Files.walk(MAIN), Files.walk(TEST))) {
            return walk.filter(path -> path.toString().endsWith(".java"))
                       .filter(path -> path.getFileName().toString().startsWith("Source") || path.getFileName().toString().startsWith("HttpSource"))
                       .toList();
        }
    }

    @Test
    void theGateSeesTheSourceBundleFiles() throws IOException {
        assertThat(sourceBundleFiles().stream().map(path -> path.getFileName().toString())).contains(WORKSPACE, "SourceWorkspaceTest.java", "HttpSourceFetch.java");
    }

    @Test
    void noSourceBundleFileNamesTheUnboundedProcessRunner() throws IOException {
        for (var file : sourceBundleFiles()) {
            assertThat(Files.readString(file)).as(file.toString()).doesNotContain("processRunner");
        }
    }

    @Test
    void theWorkspaceBuildsItsProductionRunnerFromTheBoundedRunner() throws IOException {
        var workspace = sourceBundleFiles().stream().filter(path -> path.getFileName().toString().equals(WORKSPACE)).findFirst().orElseThrow();

        assertThat(Files.readString(workspace)).contains("HostAdapters.boundedRunner(");
    }

    @Test
    void everyGitCallOfTheWorkspacePassesTheOneCallSite() throws IOException {
        var workspace = sourceBundleFiles().stream().filter(path -> path.getFileName().toString().equals(WORKSPACE)).findFirst().orElseThrow();

        assertThat(Files.readString(workspace).split("git\\.run\\(", -1)).as("one `git.run(` call site").hasSize(2);
    }
}
