package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.adapter.DockerRoot;

import static org.assertj.core.api.Assertions.assertThat;

/// D1 (CTO 2026-12-11): the rootless docker's data root has one definition, `ops/v2/provision/docker-root`, which `seed-host` renders into the unit and this module packs
/// as a resource. The agent's drift check reads it from there: the value is never a literal of this module.
class DockerRootTest {
    private static final Path DEFINITION = Path.of("..", "..", "ops", "v2", "provision", "docker-root");

    @Test
    void theAgentReadsTheDefinitionTheProvisionerRendersFrom() throws Exception {
        assertThat(DockerRoot.PATH).as("<<the packed resource is the file seed-host reads>>").isEqualTo(Files.readString(DEFINITION).strip());
    }

    @Test
    void theValueTheAgentPinsIsTheDeployedDataRoot() {
        assertThat(DockerRoot.PATH + "\n").as("<<the agent side of D1: /var/lib/temper-docker, the value RUNBOOK C6 and the host's `docker info` use>>").isEqualTo(DriftFixture.TEMPER_ROOT);
    }
}
