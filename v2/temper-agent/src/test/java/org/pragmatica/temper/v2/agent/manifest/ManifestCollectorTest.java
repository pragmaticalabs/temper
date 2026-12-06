package org.pragmatica.temper.v2.agent.manifest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.manifest.CollectorFixture.SPEC;
import static org.pragmatica.temper.v2.agent.manifest.CollectorFixture.pomStep;
import static org.pragmatica.temper.v2.agent.manifest.CollectorFixture.pom;
import static org.pragmatica.temper.v2.agent.manifest.CollectorFixture.testClass;
import static org.pragmatica.temper.v2.agent.manifest.CollectorFixture.write;
import static org.pragmatica.temper.v2.agent.adapter.ManifestCollector.manifestCollector;

/// WP3 `expected(workspace, spec)`: the effective POM the unit's step wrote is read (the agent runs no command, C-S4H-GC-POM item 2), the compiled classes of the workspace are read,
/// the rules decide. G13: the POM is read from the `-Doutput=` path of the spec's `pomArgs`, `${ws}` replaced by the workspace.
class ManifestCollectorTest {
    @TempDir
    Path workspace;
    @TempDir
    Path out;

    private org.pragmatica.temper.v2.agent.adapter.ManifestCollector ran(int exit, Option<String> xml) {
        pomStep(workspace, out, exit, xml);
        return manifestCollector(out);
    }

    private void compiled(String... names) {
        for (var name : names) {
            testClass(workspace.resolve("target/test-classes"), SyntheticClass.testClass(name));
        }
    }

    @Test
    void theCompiledTestClassesAreTheExpectedSet() {
        compiled("p.ATest", "p.BTest");

        var outcome = ran(0, Option.some(pom(workspace))).expected(workspace, SPEC).unwrap();

        assertThat(outcome).isInstanceOf(ManifestOutcome.Computed.class);
        assertThat(((ManifestOutcome.Computed) outcome).entries()).extracting(ManifestEntry::className)
                                                                    .containsExactlyInAnyOrder("p.ATest", "p.BTest");
    }

    @Test
    void theEffectivePomIsReadFromTheOutputPathOfThePlannersStep() {
        compiled("p.ATest");
        write(workspace.resolve("elsewhere/effective-pom.xml"), pom(workspace));
        write(out.resolve("pom-exit"), "0\n");

        var result = manifestCollector(out).expected(workspace, SPEC);

        assertThat(result.isFailure()).as("a POM that is not at the path the step names is not read").isTrue();
    }

    @Test
    void aProbeThatExitsNonZeroIsAFailureNamingItsExit() {
        compiled("p.ATest");

        var result = ran(1, Option.none()).expected(workspace, SPEC);

        assertThat(result.isFailure()).isTrue();
        String message = result.fold(cause -> cause.message(), _ -> "");

        assertThat(message).contains("effective-pom rc=1");
    }

    @Test
    void aStalePomIsNotReadWhenTheStepNeverRan() {
        compiled("p.ATest");
        write(CollectorFixture.outputOf(workspace), pom(workspace));

        var result = manifestCollector(out).expected(workspace, SPEC);

        assertThat(result.isFailure()).isTrue();
        String message = result.fold(cause -> cause.message(), _ -> "");

        assertThat(message).contains("effective-pom step did not run");
    }

    @Test
    void aStepThatExitsZeroButWroteNoPomIsAFailure() {
        compiled("p.ATest");

        var result = ran(0, Option.none()).expected(workspace, SPEC);

        assertThat(result.isFailure()).isTrue();
    }

    @Test
    void aTestOutputThatLeavesTheWorkspaceIsUnsupported(@TempDir Path outside) throws IOException {
        testClass(outside.resolve("test-classes"), SyntheticClass.testClass("p.ATest"));
        Files.createSymbolicLink(workspace.resolve("target"), outside);

        var outcome = ran(0, Option.some(pom(workspace))).expected(workspace, SPEC).unwrap();

        assertThat(outcome).isInstanceOf(ManifestOutcome.Unsupported.class);
        assertThat(((ManifestOutcome.Unsupported) outcome).reason()).contains("outside the workspace");
    }
}
