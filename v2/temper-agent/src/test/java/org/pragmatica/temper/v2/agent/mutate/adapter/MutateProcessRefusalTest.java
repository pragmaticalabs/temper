package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;

import static org.assertj.core.api.Assertions.assertThat;

/// MU2 through the process's own entry: a unit whose definitions file is absent from the workspace ends `REFUSED` (12), before any
/// cgroup is touched (the job names a cgroup directory that does not exist).
class MutateProcessRefusalTest {
    @TempDir
    Path root;

    private int startWith(String mutants) throws Exception {
        var workspace = Files.createDirectories(root.resolve("ws"));
        var job = new JobFile(workspace.toString(), root.resolve("rows").toString(), root.resolve("no-cgroup").toString(), 1L << 30, 1L << 20, "", List.of("mvn"), mutants, root.resolve("log").toString());
        var file = Files.writeString(root.resolve("job.json"), ProtocolJson.mapper().writeAsString(job).unwrap());

        return MutateProcess.start(List.of(file.toString()));
    }

    @Test
    void anAbsentDefinitionsFile_endsRefused() throws Exception {
        assertThat(startWith(".temper/mutants.json")).isEqualTo(ExitCodes.exitCode(WaitOutcome.REFUSED));
    }

    @Test
    void aDefinitionsPathThatEscapesTheWorkspace_endsRefused() throws Exception {
        Files.writeString(root.resolve("outside.json"), "{\"mutants\":[]}");

        assertThat(startWith("../outside.json")).isEqualTo(ExitCodes.exitCode(WaitOutcome.REFUSED));
    }
}
