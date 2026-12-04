package org.pragmatica.temper.v2.agent.source;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/// G7: proves a non-root job cannot write an `a-w` tail; the ROOT-owned claim itself is the host's proof.
class SeedNotWritableTest {
    @TempDir
    Path root;

    @Test
    void aRunThatWritesTheReadOnlyTailFailsAndLeavesTheTailEmpty() throws Exception {
        assumeFalse("root".equals(System.getProperty("user.name")));
        var fx = new JobFixture(root, Map.of()).bundled();
        Files.setPosixFilePermissions(fx.tail, PosixFilePermissions.fromString("r-xr-xr-x"));

        var done = fx.job(Map.of("STUB_TAIL_WRITE", fx.tail.toString()), "--bundle", fx.bundle.toString(), "--sha", fx.sha, "--no-gate", "--", "install");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.file("runs/1/exit")).isEqualTo("7\n");
        try (var listing = Files.list(fx.tail)) {
            assertThat(listing.count()).isZero();
        }
        Files.setPosixFilePermissions(fx.tail, PosixFilePermissions.fromString("rwxr-xr-x"));
    }
}
