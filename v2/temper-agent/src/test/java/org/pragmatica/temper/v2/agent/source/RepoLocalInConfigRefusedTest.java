package org.pragmatica.temper.v2.agent.source;

import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class RepoLocalInConfigRefusedTest {
    @TempDir
    Path root;

    @Test
    void aConfigNamingTheRepositoryIsRefusedAndMavenNeverRuns() throws Exception {
        var fx = new JobFixture(root, Map.of(".mvn/maven.config", "-B\n-Dmaven.repo.local=.m2\n")).bundled();

        var done = fx.job("--bundle", fx.bundle.toString(), "--sha", fx.sha, "--", "test");

        assertThat(done.exit()).as(done.output()).isEqualTo(3);
        assertThat(fx.file("refused")).isEqualTo("repo-local-in-config\n");
        assertThat(fx.calls()).isEmpty();
    }

    @Test
    void aConfigWithoutItIsNotRefused() throws Exception {
        var fx = new JobFixture(root, Map.of(".mvn/maven.config", "-B\n")).bundled();

        var done = fx.job("--bundle", fx.bundle.toString(), "--sha", fx.sha, "--no-gate", "--", "test");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.file("refused")).isEmpty();
        assertThat(fx.calls()).hasSize(1);
    }
}
