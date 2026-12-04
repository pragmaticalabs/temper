package org.pragmatica.temper.v2.agent.manifest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.manifest.CollectorFixture.SPEC;
import static org.pragmatica.temper.v2.agent.manifest.CollectorFixture.mvn;
import static org.pragmatica.temper.v2.agent.manifest.CollectorFixture.pom;
import static org.pragmatica.temper.v2.agent.manifest.CollectorFixture.testClass;
import static org.pragmatica.temper.v2.agent.manifest.CollectorFixture.write;
import static org.pragmatica.temper.v2.agent.manifest.ManifestCollector.manifestCollector;

/// WP3 `expected(workspace, spec)`: the probe runs through the command seam, the compiled classes of the workspace are read,
/// the rules decide. G13: the probe argv is the spec's `pomArgv` with only `${ws}` replaced.
class ManifestCollectorTest {
    @TempDir
    Path workspace;

    private final List<List<String>> calls = new ArrayList<>();

    private void compiled(String... names) {
        for (var name : names) {
            testClass(workspace.resolve("target/test-classes"), SyntheticClass.testClass(name));
        }
    }

    @Test
    void theCompiledTestClassesAreTheExpectedSet() {
        compiled("p.ATest", "p.BTest");

        var outcome = manifestCollector(mvn(calls, 0, Option.some(pom(workspace)))).expected(workspace, SPEC).unwrap();

        assertThat(outcome).isInstanceOf(ManifestOutcome.Computed.class);
        assertThat(((ManifestOutcome.Computed) outcome).entries()).extracting(ManifestEntry::className)
                                                                    .containsExactlyInAnyOrder("p.ATest", "p.BTest");
    }

    @Test
    void theProbeArgvIsThePlannersWithOnlyTheWorkspaceFilledIn() {
        compiled("p.ATest");

        manifestCollector(mvn(calls, 0, Option.some(pom(workspace)))).expected(workspace, SPEC).unwrap();

        assertThat(calls).hasSize(1);
        assertThat(calls.getFirst()).containsExactly("mvn",
                                                     "-B",
                                                     ManifestSpec.EFFECTIVE_POM_GOAL,
                                                     "-Doutput=" + workspace + "/.home/.temper/effective-pom.xml",
                                                     "-Dmaven.repo.local=" + workspace + "/.m2-local");
    }

    @Test
    void aProbeThatExitsNonZeroIsAFailureNamingItsExit() {
        compiled("p.ATest");

        var result = manifestCollector(mvn(calls, 1, Option.none())).expected(workspace, SPEC);

        assertThat(result.isFailure()).isTrue();
        String message = result.fold(cause -> cause.message(), _ -> "");

        assertThat(message).contains("effective-pom rc=1");
    }

    @Test
    void aStalePomIsNotReadWhenTheProbeWritesNone() {
        compiled("p.ATest");
        write(workspace.resolve(".home/.temper/effective-pom.xml"), pom(workspace));

        var result = manifestCollector(mvn(calls, 0, Option.none())).expected(workspace, SPEC);

        assertThat(result.isFailure()).isTrue();
    }

    @Test
    void aTestOutputThatLeavesTheWorkspaceIsUnsupported(@TempDir Path outside) throws IOException {
        testClass(outside.resolve("test-classes"), SyntheticClass.testClass("p.ATest"));
        Files.createSymbolicLink(workspace.resolve("target"), outside);

        var outcome = manifestCollector(mvn(calls, 0, Option.some(pom(workspace)))).expected(workspace, SPEC).unwrap();

        assertThat(outcome).isInstanceOf(ManifestOutcome.Unsupported.class);
        assertThat(((ManifestOutcome.Unsupported) outcome).reason()).contains("outside the workspace");
    }
}
