package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// `ops/v2/agent/temper-agent.service` (design 5.4): a user unit of uid temper, `java -jar %h/.temper/agent/agent.jar`. The key is
/// never in the unit: it comes from a 0600 environment file. Nor is a memory figure (D1065-1066, C-AG4): `MemoryMax` and `-Xmx`
/// come only from `temper-terms derive agent memory_max|xmx`, written by the installer (a writer role) into a drop-in and an
/// environment file the unit names. The lasting enforcer is T2's whole-tree terms lint over `*.service` and unit drop-ins.
class ServiceUnitTest {
    /// A line that sets `MemoryMax=`/`MemoryHigh=` or passes `-Xmx` with anything but a variable reference is a literal figure.
    private static final Pattern LITERAL_FIGURE = Pattern.compile("^\\s*Memory(Max|High)\\s*=|-Xmx(?!\\$\\{)");

    static List<String> literalFigures(List<String> lines) {
        return lines.stream()
                    .filter(line -> !line.stripLeading().startsWith("#"))
                    .filter(line -> LITERAL_FIGURE.matcher(line).find())
                    .toList();
    }

    private static List<String> unit() throws Exception {
        return Files.readAllLines(Path.of("..", "..", "ops", "v2", "agent", "temper-agent.service"));
    }

    @Test
    void unit_runsTheAgentJar() throws Exception {
        var lines = unit();

        assertThat(lines).anyMatch(line -> line.startsWith("ExecStart=") && line.contains("java") && line.contains("-jar %h/.temper/agent/agent.jar"));
        assertThat(lines).contains("[Unit]", "[Service]", "[Install]", "WantedBy=default.target");
    }

    @Test
    void unit_carriesNoLiteralMemoryFigure() throws Exception {
        assertThat(literalFigures(unit())).isEmpty();
    }

    @Test
    void unit_takesItsHeap_fromTheInstallersLimitsFile() throws Exception {
        var lines = unit();

        assertThat(lines).contains("EnvironmentFile=%h/.temper/agent-limits.env");
        assertThat(lines).anyMatch(line -> line.startsWith("ExecStart=") && line.contains("-Xmx${TEMPER_AGENT_XMX} "));
    }

    @Test
    void literalCheck_failsOnAFigure_inTheUnitOrAnyDropIn() {
        assertThat(literalFigures(List.of("MemoryMax=256M"))).hasSize(1);
        assertThat(literalFigures(List.of("MemoryHigh = 200M"))).hasSize(1);
        assertThat(literalFigures(List.of("ExecStart=/usr/bin/java -Xmx128m -jar a.jar"))).hasSize(1);
        assertThat(literalFigures(List.of("ExecStart=/usr/bin/java -Xmx${TEMPER_AGENT_XMX} -jar a.jar", "# MemoryMax=256M"))).isEmpty();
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
