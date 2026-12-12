package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.adapter.AgentEnvironment;
import org.pragmatica.temper.v2.agent.adapter.ToolchainFile;
import org.pragmatica.temper.v2.agent.unit.Toolchain;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.UnitFixture.GIB;
import static org.pragmatica.temper.v2.agent.UnitFixture.SCRIPT;
import static org.pragmatica.temper.v2.agent.UnitFixture.UID;

/// #330: every external command the job calls is on the job unit's PATH, from ONE definition (`ops/v2/provision/toolchain`) that the provisioner installs from and the
/// agent packs. The unit's `PATH` lists the JDK's and Maven's `bin` first, so a host with no system Maven runs a job; `JAVA_HOME` is the same JDK.
class ToolchainTest {
    private static final Path DEFINITION = Path.of("..", "..", "ops", "v2", "provision", "toolchain");
    private static final String ROOT = "/usr/local/lib/temper-tools";

    @Test
    void theAgentReadsTheDefinitionTheProvisionerInstallsFrom() throws Exception {
        assertThat(ToolchainFile.ENVIRONMENT).as("<<the packed resource is the file temper-provision reads>>")
                                             .isEqualTo(Toolchain.parse(Files.readString(DEFINITION)).unwrap());
    }

    @Test
    void theDefinitionPutsTheMavenAndTheJdkOfTheToolsRootAheadOfTheStandardLocations() {
        var path = ToolchainFile.ENVIRONMENT.stream().filter(s -> s.startsWith("PATH=")).findFirst().orElseThrow();
        var home = ToolchainFile.ENVIRONMENT.stream().filter(s -> s.startsWith("JAVA_HOME=")).findFirst().orElseThrow();

        assertThat(home).startsWith("JAVA_HOME=" + ROOT + "/zulu25");
        assertThat(path).startsWith("PATH=" + home.substring("JAVA_HOME=".length()) + "/bin:" + ROOT + "/apache-maven-3.9.12/bin:").endsWith(":/usr/local/bin:/usr/bin:/bin");
    }

    @Test
    void aDefinitionWithoutAMavenLineIsAFailureNeverAGuessedPath() {
        assertThat(Toolchain.parse("root " + ROOT + "\njava zulu25-x\n").isFailure()).isTrue();
    }

    @Test
    void aDefinitionIsReadThroughTheGrammarSkippingCommentsBlankLinesAndAKeyAlone() {
        var text = "# a comment\n\n  root   " + ROOT + "\nmaven\nmaven apache-maven-x url sha512:d\njava zulu25-x url sha256:d\njava other\n";

        assertThat(Toolchain.parse(text).unwrap()).containsExactly("JAVA_HOME=" + ROOT + "/zulu25-x",
                                                                   "PATH=" + ROOT + "/zulu25-x/bin:" + ROOT + "/apache-maven-x/bin:" + Toolchain.STANDARD);
    }

    @Test
    void theProductionVectorCarriesTheToolchainInEveryUnit() {
        var argv = AgentEnvironment.unitArgv(Map.of("TEMPER_AGENT_UID", UID, "TEMPER_AGENT_JOB_SCRIPT", SCRIPT)).unwrap();

        for (var shape : UnitFixture.shapes()) {
            var started = UnitFixture.vector(argv, UnitFixture.offer(shape, 2 * GIB)).unwrap();

            assertThat(started).as(shape.toString()).containsAll(ToolchainFile.ENVIRONMENT.stream().map(s -> "--setenv=" + s).toList());
        }
    }

    @Test
    void aVectorBuiltWithoutTheToolchainCarriesNoPath() {
        var started = UnitFixture.vector(UnitArgv.unitArgv(UID, SCRIPT).unwrap(), UnitFixture.offer(UnitFixture.shapes().getFirst(), 2 * GIB)).unwrap();

        assertThat(started.stream().filter(t -> t.startsWith("--setenv=PATH=")).toList()).isEqualTo(List.of());
    }
}
