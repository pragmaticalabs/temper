package org.pragmatica.temper.v2.ops.rootio;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;

/// C-STK-R1 1 and 2: every row of root-io's tool table `HOST_EXEC` is an EXACT argv template. A variable slot takes its value only from a named constant set
/// (`PINS`, plus the user, database and port of the installed `temper2-pg.names`), so the table itself cannot name v1 (I1, I10) or any unit, path, port or
/// image the installer does not own. Enforcers: a walk of EVERY row through root-io's own check (`table_walk.py`, loaded under python3 -I -S as root-io runs),
/// and the vstka/vstkb probe argvs, each REFUSED by the real root-io with the tool never started.
class RootIoHostExecPinsTest {
    static final int REFUSE = 12;
    static final Path WALK = Path.of("src", "test", "resources", "rootio", "table_walk.py").toAbsolutePath();
    static final Path INSTALL = Path.of("..", "..", "ops", "v2", "install", "temper-install").toAbsolutePath().normalize();
    static final Path NAMES = Path.of("..", "..", "ops", "v2", "install", "temper2-pg.names").toAbsolutePath().normalize();
    static final String NAMES_FILE = "/usr/local/lib/temper-v2/install/temper2-pg.names";
    static final String IMAGE = "postgres:16@sha256:ce81150802644ddfac1db4da9e63be6f2a3818aa6ee98a7a28838aeea65dc37a";

    @TempDir
    Path tmp;

    RootIoFixture fx;

    @BeforeEach
    void fixture() throws IOException {
        fx = new RootIoFixture(tmp);
        fx.file(NAMES_FILE, Files.readString(NAMES));
    }

    private static String walk(String mode, Path other) throws IOException, InterruptedException {
        var p = HermeticProcess.start(new ProcessBuilder("python3", "-I", "-S", "-B", WALK.toString(), mode, RootIoFixture.ROOT_IO.toString(), other.toString()).redirectErrorStream(true));

        assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();
        return new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
    }

    @Test
    void everyRowOfTheToolTableIsAnExactTemplateWithNoOpenSlot() throws Exception {
        assertThat(walk("walk", NAMES)).as("<<every slot a literal or a Pin of a named set; no slot accepts a widening value>>").isEqualTo("OK");
    }

    @Test
    void theTableHoldsExactlyOneV2PortAndItIsNotV1s() throws Exception {
        assertThat(walk("port", NAMES)).isEqualTo("OK");
    }

    @Test
    void theInstallerNamesThePinnedValuesAndNoOthers() throws Exception {
        assertThat(walk("mirror", INSTALL)).as("<<temper-install's unit, user, container, label, image, health URL and controller link are the PINS members>>").isEqualTo("OK");
    }

    /// the one `docker run` of temper2-pg, as the table pins it
    static final String[] PG_RUN = {"run", "-d", "--name", "temper2-pg", "--restart", "unless-stopped", "-p", "127.0.0.1:55442:5432", "--cgroup-parent=system.slice",
                                    "--memory=2147483648", "--memory-swap=2147483648", "--oom-score-adj=-900", "--label", "org.pragmatica.temper=v2", "-e", "POSTGRES_USER=temper",
                                    "-e", "POSTGRES_DB=temper", "-e", "POSTGRES_PASSWORD_FILE=/run/secrets/pw", "-v", "/etc/temper/temper2-pg.pw:/run/secrets/pw:ro", "-v",
                                    "temper2-pg:/var/lib/postgresql/data", IMAGE};

    private static String[] withArg(String[] argv, int at, String value) {
        var copy = argv.clone();

        copy[at] = value;
        return copy;
    }

    static Stream<Arguments> probes() {
        return Stream.of(Arguments.of("systemctl", new String[]{"stop", "sshd.service"}), Arguments.of("systemctl", new String[]{"restart", "sshd.service"}),
                         Arguments.of("systemctl", new String[]{"--quiet", "enable", "--now", "sshd.service"}),
                         Arguments.of("systemctl", new String[]{"show", "-p", "ExecStart", "sshd.service"}),
                         Arguments.of("journalctl", new String[]{"-u", "sshd.service", "--no-pager", "-n", "50"}),
                         Arguments.of("test", new String[]{"-x", "/etc/shadow"}), Arguments.of("readlink", new String[]{"/etc/shadow"}),
                         Arguments.of("readlink", new String[]{"/srv/temper/controller-0123456789abcdef0123456789abcdef01234567"}),
                         Arguments.of("curl", new String[]{"-fsS", "--max-time", "5", "http://127.0.0.1:2375/containers/json"}),
                         Arguments.of("docker", withArg(PG_RUN, 3, "temper-pg")), Arguments.of("docker", withArg(PG_RUN, 7, "127.0.0.1:55432:5432")),
                         Arguments.of("docker", withArg(PG_RUN, 24, "evil@sha256:" + "0".repeat(64))),
                         Arguments.of("docker", withArg(PG_RUN, 24, "postgres:16@sha256:" + "ab".repeat(32))),
                         Arguments.of("docker", new String[]{"start", "temper-pg"}), Arguments.of("docker", new String[]{"inspect", "--format", "{{.State.Running}}", "temper-pg"}),
                         Arguments.of("getent", new String[]{"shadow", "root"}),
                         // C-STK-R2: the tunnel row's HostId slot refuses each of these
                         tunnelShow("sshd.service"), tunnelShow("temper-tunnel@-x.service"), tunnelShow("temper-tunnel@../x.service"),
                         tunnelShow("temper-tunnel@a/b.service"), tunnelShow("temper-tunnel@" + "a".repeat(64) + ".service"), tunnelShow("cloudbb-9"));
    }

    private static Arguments tunnelShow(String unit) {
        return Arguments.of("systemctl", new String[]{"show", "-p", "NeedDaemonReload", unit});
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("probes")
    void aProbeArgvOfTheReviewsIsRefusedAndNothingRuns(String tool, String[] argv) throws Exception {
        var path = fx.tool(tool, "touch " + fx.tools.resolve(tool + ".ran") + "\necho answer");
        var cmd = new String[argv.length + 3];

        cmd[0] = "host-exec";
        cmd[1] = "--";
        cmd[2] = path.toString();
        System.arraycopy(argv, 0, cmd, 3, argv.length);
        var out = fx.call().run(cmd);

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(Files.exists(fx.tools.resolve(tool + ".ran"))).as("<<the refused tool was never started>>").isFalse();
    }

    /// C-STK-R2: the tunnel row runs for a host of the one grammar, 63 characters included
    @ParameterizedTest(name = "{0}")
    @MethodSource("tunnelUnits")
    void theTunnelShowRunsForAHostOfTheOneGrammar(String unit) throws Exception {
        var path = fx.tool("systemctl", "echo NeedDaemonReload=no");
        var out = fx.call().run("host-exec", "--", path.toString(), "show", "-p", "NeedDaemonReload", unit);

        assertThat(out.rc()).as(out.err()).isZero();
    }

    static Stream<String> tunnelUnits() {
        return Stream.of("temper-tunnel@cloudbb-9.service", "temper-tunnel@" + "a".repeat(63) + ".service");
    }

    @Test
    void thePinnedRunItselfRuns() throws Exception {
        var path = fx.tool("docker", "echo answer");
        var cmd = new String[PG_RUN.length + 3];

        cmd[0] = "host-exec";
        cmd[1] = "--";
        cmd[2] = path.toString();
        System.arraycopy(PG_RUN, 0, cmd, 3, PG_RUN.length);
        var out = fx.call().run(cmd);

        assertThat(out.rc()).as(out.err()).isZero();
    }
}
