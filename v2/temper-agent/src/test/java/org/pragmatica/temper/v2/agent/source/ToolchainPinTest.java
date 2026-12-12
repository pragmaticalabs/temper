package org.pragmatica.temper.v2.agent.source;

import java.nio.file.Files;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// #330: the toolchain definition marks every command with its class, and job.sh's preflight list is that list: a command added to one and not the other is red.
/// PROVISIONED commands (mvn, java, git, below) are installed by temper-provision; ESSENTIAL ones belong to a Debian essential package (coreutils, grep, sed, findutils, ...),
/// which the provisioner installs nothing for. docker is provisioned too but is reached through DOCKER_HOST (a socket), job.sh never executes it: not a command of the list [guess].
class ToolchainPinTest {
    private static final Pattern PREFLIGHT = Pattern.compile("for c in ([a-z ]+); do command -v");

    @Test
    void jobShsPreflightListIsTheDefinitionsListInOrder() throws Exception {
        var m = PREFLIGHT.matcher(Files.readString(JobFixture.JOB));

        assertThat(m.find()).as("job.sh has the preflight loop").isTrue();
        assertThat(List.of(m.group(1).split(" "))).isEqualTo(ToolchainCommands.all());
    }

    @Test
    void theDefinitionNamesTheProvisionedCommandsAndNoCommandInBothClasses() throws Exception {
        assertThat(ToolchainCommands.provisioned()).containsExactly("mvn", "java", "git");
        assertThat(ToolchainCommands.essential()).isNotEmpty().doesNotContainAnyElementsOf(ToolchainCommands.provisioned()).doesNotHaveDuplicates();
    }

    @Test
    void theEssentialClassHoldsTheCoreutilsJobShCalls() throws Exception {
        assertThat(ToolchainCommands.essential()).contains("tr", "sed", "grep", "find", "mv", "mkdir", "rm", "dirname", "date", "head");
    }
}
