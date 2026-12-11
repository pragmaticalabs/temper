package org.pragmatica.temper.v2.agent.source;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// #330: a stock host with no `mvn` (bigboy had no system Maven: the gate died with `mvn: command not found` in gate.log, exit 5). The run phase resolves every command it calls BEFORE any
/// stage: a missing one is exit 7 and <out>/toolchain-missing names it; no stage (gate, effective POM, runs) starts.
class ToolchainPreflightTest {
    private static final List<String> NEEDED = List.of("java", "git", "sed", "grep", "find", "mv", "mkdir", "rm", "dirname", "date", "head");

    /// What the fixture's stub `mvn` and `git` themselves call.
    private static final List<String> STUBS = List.of("env", "bash", "wc", "tr", "touch", "cat");

    @TempDir
    Path root;

    /// A PATH directory holding links to the host's real tools, except the ones named in `leaveOut`; `mvn` is the stub's (the fixture's).
    private Map<String, String> pathWithout(JobFixture fx, String... leaveOut) throws Exception {
        var dir = Files.createDirectories(root.resolve("path"));
        var omitted = List.of(leaveOut);

        for (var name : java.util.stream.Stream.concat(NEEDED.stream(), STUBS.stream()).toList()) {
            if (omitted.contains(name)) {
                continue;
            }
            for (var where : List.of("/usr/bin/", "/bin/", "/usr/local/bin/")) {
                if (Files.isExecutable(Path.of(where + name)) && !Files.exists(dir.resolve(name))) {
                    Files.createSymbolicLink(dir.resolve(name), Path.of(where + name));
                }
            }
        }
        if (!omitted.contains("mvn")) {
            Files.createSymbolicLink(dir.resolve("mvn"), fx.bin.resolve("mvn"));
        }

        return Map.of("PATH", dir.toString());
    }

    @Test
    void aHostWithNoMvnEndsTheRunPhaseAtExit7NamingMvnAndNoStageStarts() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.job(pathWithout(fx, "mvn"), "--bundle", fx.bundle.toString(), "--", "test");

        assertThat(done.exit()).as(done.output()).isEqualTo(7);
        assertThat(fx.file("toolchain-missing")).isEqualTo("mvn\n");
        assertThat(fx.file("gate")).isEmpty();
        assertThat(fx.calls()).isEmpty();
    }

    @Test
    void everyMissingCommandIsNamedOnePerLine() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.job(pathWithout(fx, "mvn", "java"), "--bundle", fx.bundle.toString(), "--", "test");

        assertThat(done.exit()).as(done.output()).isEqualTo(7);
        assertThat(fx.file("toolchain-missing")).isEqualTo("mvn\njava\n");
    }

    @Test
    void aHostWithTheWholeToolchainRunsAsBefore() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.job(pathWithout(fx), "--bundle", fx.bundle.toString(), "--no-gate", "--", "test");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.file("toolchain-missing")).isEmpty();
    }
}
