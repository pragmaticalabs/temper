package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
        assertThat(lines).contains("EnvironmentFile=/etc/temper/agent.env", "Environment=TEMPER_AGENT_HOST=%H");
    }

    @Test
    void unit_namesTheJobUidItsOwnAndTheJobScript() throws Exception {
        assertThat(unit()).contains("Environment=TEMPER_AGENT_UID=%U", "Environment=TEMPER_AGENT_JOB_SCRIPT=%h/.temper/agent/job.sh");
    }

    @Test
    void unit_restarts_becauseTheJobUnitsSurviveTheAgent() throws Exception {
        assertThat(unit()).contains("Restart=always");
    }

    /// The enforcer of the invariant "the agent never runs without its MemoryMax": an `ExecStartPre=` that asks systemd for the unit's
    /// effective MemoryMax, which is evaluated before `ExecStart` (the JVM) and is `infinity` whenever the installer's drop-in is absent.
    /// The check is EXECUTED here against a stand-in `systemctl` on PATH (systemd's `$$` and `%n` undone), not only grepped.
    private static String enforcerCommand() throws Exception {
        return unit().stream()
                     .filter(line -> line.startsWith("ExecStartPre="))
                     .filter(line -> line.contains("MemoryMax"))
                     .map(line -> line.substring("ExecStartPre=".length()).replace("$$", "$").replace("%n", "temper-agent.service"))
                     .findFirst()
                     .orElse("exit 0");
    }

    private static int enforcerExit(Path dir, String stubBody) throws Exception {
        var stub = dir.resolve("systemctl");
        Files.writeString(stub, "#!/bin/sh\n" + stubBody + "\n");
        Files.setPosixFilePermissions(stub, PosixFilePermissions.fromString("rwxr-xr-x"));
        var builder = new ProcessBuilder("/bin/sh", "-c", enforcerCommand()).redirectErrorStream(true);
        builder.environment().put("PATH", dir + ":/usr/bin:/bin");
        var process = builder.start();
        process.getInputStream().readAllBytes();
        return process.waitFor();
    }

    @Test
    void enforcer_refusesStart_whenMemoryMaxIsInfinity(@TempDir Path dir) throws Exception {
        assertThat(enforcerExit(dir, "echo infinity")).isNotZero();
    }

    @Test
    void enforcer_refusesStart_whenTheQueryPrintsNothing(@TempDir Path dir) throws Exception {
        assertThat(enforcerExit(dir, "exit 0")).isNotZero();
    }

    @Test
    void enforcer_refusesStart_whenTheQueryFails(@TempDir Path dir) throws Exception {
        assertThat(enforcerExit(dir, "echo 268435456; exit 1")).isNotZero();
    }

    @Test
    void enforcer_refusesStart_whenTheFigureIsNotBytes(@TempDir Path dir) throws Exception {
        assertThat(enforcerExit(dir, "echo 256M")).isNotZero();
    }

    @Test
    void enforcer_allowsStart_whenMemoryMaxIsAByteFigure(@TempDir Path dir) throws Exception {
        assertThat(enforcerExit(dir, "echo 268435456")).isZero();
    }

    @Test
    void enforcer_runsBeforeTheJvm_andAsksThisUnit() throws Exception {
        var lines = unit();
        var pre = lines.stream().filter(line -> line.startsWith("ExecStartPre=") && line.contains("MemoryMax")).findFirst().orElse("");

        assertThat(pre).contains("systemctl --user show -p MemoryMax --value %n");
        assertThat(lines.indexOf(pre)).isLessThan(lines.stream().filter(line -> line.startsWith("ExecStart=")).findFirst().map(lines::indexOf).orElse(-1));
    }
}
