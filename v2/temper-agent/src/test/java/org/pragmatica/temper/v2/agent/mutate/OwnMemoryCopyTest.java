package org.pragmatica.temper.v2.agent.mutate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.mutate.adapter.JobFile;
import org.pragmatica.temper.v2.agent.mutate.adapter.MutateProcess;
import org.pragmatica.temper.v2.agent.mutate.adapter.OwnMemoryCopy;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;

import static org.assertj.core.api.Assertions.assertThat;

/// #577: `job.sh` execs the driver, so the driver copies the unit's own memory figures as its last act: the unit's `ExecStopPost` sees a new empty
/// cgroup once a run exited 0.
class OwnMemoryCopyTest {
    @TempDir
    Path root;

    private int start(RecordingCgroupFs cgroups, String mutants) throws IOException {
        var workspace = Files.createDirectories(root.resolve("ws"));

        Files.writeString(workspace.resolve("mutants.json"), mutants);
        var job = new JobFile(workspace.toString(), root.resolve("out/rows").toString(), root.resolve("unit").toString(), 8L << 30, 1L << 29, "", List.of("mvn"),
                              "mutants.json", root.resolve("out/mutate.log").toString(), false);
        Files.createDirectories(root.resolve("out"));
        var file = Files.writeString(root.resolve("job.json"), ProtocolJson.mapper().writeAsString(job).unwrap());

        return MutateProcess.start(List.of(file.toString()), _ -> cgroups);
    }

    private static RecordingCgroupFs cgroups() {
        return new RecordingCgroupFs().process(ProcessHandle.current().pid(), "", 0);
    }

    @Test
    void theDriverLeavesTheUnitsOwnFiguresAsItsLastAct() throws Exception {
        var cgroups = cgroups().file("", "memory.events", "oom 1\noom_kill 1\n")
                               .file("", "memory.peak", "123456789\n")
                               .file("", "memory.stat", "anon 4096\n");

        start(cgroups, "{\"mutants\":[]}");

        assertThat(root.resolve("out/own-memory.events")).hasContent("oom 1\noom_kill 1\n");
        assertThat(root.resolve("out/own-memory.peak")).hasContent("123456789\n");
        assertThat(root.resolve("out/own-memory.stat")).hasContent("anon 4096\n");
    }

    @Test
    void aFigureThatCannotBeReadIsNotInventedUnderANonZeroExit() throws Exception {
        var code = start(cgroups().file("", "memory.events", "oom 0\n"), "{\"mutants\":[]}");

        assertThat(code).isNotZero();
        assertThat(root.resolve("out/own-memory.events")).hasContent("oom 0\n");
        assertThat(root.resolve("out/own-memory.peak")).doesNotExist();
    }

    @Test
    void aFigureThatCannotBeReadIsLeftEmptyUnderAZeroExit() throws Exception {
        var out = Files.createDirectories(root.resolve("out"));

        var code = OwnMemoryCopy.kept(cgroups().file("", "memory.events", "oom 0\n"), out, 0);

        assertThat(code).isZero();
        assertThat(out.resolve("own-memory.events")).hasContent("oom 0\n");
        assertThat(out.resolve("own-memory.peak")).exists().isEmptyFile();
        assertThat(out.resolve("own-memory.stat")).exists().isEmptyFile();
    }
}
