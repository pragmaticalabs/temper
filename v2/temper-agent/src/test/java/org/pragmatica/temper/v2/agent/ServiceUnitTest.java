package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// `ops/v2/agent/temper-agent.service` (design 5.4): a user unit of uid temper, `MemoryMax=A`, `java -jar
/// %h/.temper/agent/agent.jar`. The key is never in the unit: it comes from a 0600 environment file.
class ServiceUnitTest {
    private static List<String> unit() throws Exception {
        return Files.readAllLines(Path.of("..", "..", "ops", "v2", "agent", "temper-agent.service"));
    }

    @Test
    void unit_runsTheAgentJar_underAMemoryCap() throws Exception {
        var lines = unit();

        assertThat(lines).anyMatch(line -> line.startsWith("MemoryMax=") && !line.contains("infinity"));
        assertThat(lines).anyMatch(line -> line.startsWith("ExecStart=") && line.contains("java") && line.contains("-jar %h/.temper/agent/agent.jar"));
        assertThat(lines).anyMatch(line -> line.startsWith("ExecStart=") && line.contains("-Xmx"));
        assertThat(lines).contains("[Unit]", "[Service]", "[Install]", "WantedBy=default.target");
    }

    @Test
    void unit_carriesNoKey_andNamesTheHost() throws Exception {
        var lines = unit();

        assertThat(lines).noneMatch(line -> line.contains("TEMPER_AGENT_KEY"));
        assertThat(lines).contains("EnvironmentFile=%h/.temper/agent.env", "Environment=TEMPER_AGENT_HOST=%H");
    }

    @Test
    void unit_restarts_becauseTheJobUnitsSurviveTheAgent() throws Exception {
        assertThat(unit()).contains("Restart=always");
    }
}
