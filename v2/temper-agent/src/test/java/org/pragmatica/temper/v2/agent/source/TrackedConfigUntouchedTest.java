package org.pragmatica.temper.v2.agent.source;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


class TrackedConfigUntouchedTest {
    @TempDir
    Path root;

    @Test
    void repositoryFlagsArriveOnlyThroughMavenArgsNeverThroughTheConfigFile() throws Exception {
        var fx = new JobFixture(root, Map.of(".mvn/maven.config", "-B\n")).bundled();
        var done = fx.job("--bundle", fx.bundle.toString(), "--", "test");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.calls()).hasSize(1);
        var call = fx.calls().getFirst();

        assertThat(call).startsWith("MAVEN_ARGS=" + MavenArgs.forWorkspace(fx.ws.toString(), fx.tail.toString())
                                   + " -Daether.connector.connectTimeout=10000 -Daether.connector.requestTimeout=60000 ARGS=");
        assertThat(call.substring(call.indexOf(" ARGS="))).doesNotContain("maven.repo.local");
        assertThat(Files.readString(fx.ws.resolve(".mvn/maven.config"))).isEqualTo("-B\n");
        assertThat(fx.file("tree-changed")).isEqualTo("false\n");
    }

    @Test
    void aRunThatEditsATrackedFileIsRecordedAsTreeChanged() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();
        var done = fx.job(Map.of("STUB_TOUCH_TRACKED", "1"), "--bundle", fx.bundle.toString(), "--", "test");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.file("tree-changed")).isEqualTo("true\n");
    }
}
