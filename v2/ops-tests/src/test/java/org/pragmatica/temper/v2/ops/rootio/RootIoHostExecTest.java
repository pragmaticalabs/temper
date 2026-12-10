package org.pragmatica.temper.v2.ops.rootio;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/// `root-io host-exec` is the ONE runner of host processes for `temper-install` (C-V269-R3): the tool AND its argv shape are pinned by the table `HOST_EXEC`, at run
/// time, whoever asks. The failing inputs are the ones the v269d review found beating a source scan: `journalctl --vacuum-size=0` as root, and a tool of the table
/// with an argv outside its shapes. The refused tool is never started: each fake tool leaves a marker file when it runs.
class RootIoHostExecTest {
    static final int OK = 0;
    static final int USAGE = 2;
    static final int ABSENT = 10;
    static final int REFUSE = 12;

    @TempDir
    Path tmp;

    RootIoFixture fx;

    @BeforeEach
    void fixture() throws IOException {
        fx = new RootIoFixture(tmp);
        fx.file(RootIoHostExecPinsTest.NAMES_FILE, Files.readString(RootIoHostExecPinsTest.NAMES));  // the pg rows' user, db and port (C-STK-R1 1)
    }

    /// a fake `name` that leaves `<name>.ran` beside the tools when it is started
    private Path marked(String name, String body) throws IOException {
        return fx.tool(name, "touch " + fx.tools.resolve(name + ".ran") + "\n" + body);
    }

    private boolean ran(String name) {
        return Files.exists(fx.tools.resolve(name + ".ran"));
    }

    static Stream<Arguments> inTheTable() {
        return Stream.of(Arguments.of("getent", new String[]{"passwd", "temperd"}), Arguments.of("getent", new String[]{"shadow", "temperd"}),
                         Arguments.of("journalctl", new String[]{"-u", "temperd.service", "--no-pager", "-n", "50"}), Arguments.of("ss", new String[]{"-ltn"}),
                         Arguments.of("systemctl", new String[]{"show", "-p", "User,IPAddressDeny,IPAddressAllow,MemoryMax", "temperd.service"}),
                         Arguments.of("systemctl", new String[]{"restart", "temperd.service"}), Arguments.of("systemctl", new String[]{"daemon-reload"}),
                         Arguments.of("docker", new String[]{"inspect", "--format", "{{.State.Running}}", "temper2-pg"}),
                         Arguments.of("docker", new String[]{"ps", "-a", "--format", "{{.Names}}"}),
                         // temperd's rows (gap5a, ported onto the table after #269): every tool and argv shape `temper-install temperd` runs
                         Arguments.of("useradd", new String[]{"--system", "--no-create-home", "--shell", "/usr/sbin/nologin", "--comment", "temperd (installed)", "--password", "!", "temperd"}),
                         Arguments.of("readlink", new String[]{"/srv/temper/controller"}),
                         Arguments.of("systemctl", new String[]{"--quiet", "enable", "--now", "temperd.service"}),
                         Arguments.of("systemctl", new String[]{"show", "-p", "ActiveState,UnitFileState", "temperd.service"}),
                         Arguments.of("docker", new String[]{"volume", "ls", "--format", "{{.Name}}"}),
                         Arguments.of("docker", new String[]{"volume", "inspect", "--format", "{{index .Labels \"org.pragmatica.temper\"}}", "temper2-pg"}),
                         Arguments.of("docker", new String[]{"inspect", "--format", "{{index .Config.Labels \"org.pragmatica.temper\"}}", "temper2-pg"}),
                         Arguments.of("docker", new String[]{"inspect", "--format", "{{range .Mounts}}{{.Name}}{{end}}", "temper2-pg"}),
                         Arguments.of("docker", new String[]{"inspect", "--format", "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}", "temper2-pg"}),
                         Arguments.of("docker", new String[]{"volume", "create", "--label", "org.pragmatica.temper=v2", "temper2-pg"}),
                         Arguments.of("docker", new String[]{"start", "temper2-pg"}),
                         Arguments.of("docker", new String[]{"exec", "temper2-pg", "pg_isready", "-q", "-U", "temper", "-d", "temper"}),
                         Arguments.of("docker", PG_RUN), Arguments.of("curl", new String[]{"-fsS", "--max-time", "5", "http://127.0.0.1:8443/__terra/health/ready"}),
                         Arguments.of("temper-keys", new String[]{"check", "controller"}), Arguments.of("temper-terms", new String[]{"derive", "temperd", "xmx"}),
                         Arguments.of("temper-terms", new String[]{"get", "P"}));
    }

    /// the one `docker run` the installer makes for temper2-pg: image by digest, loopback port, system.slice, the root-only password file read-only
    static final String[] PG_RUN = {"run", "-d", "--name", "temper2-pg", "--restart", "unless-stopped", "-p", "127.0.0.1:55442:5432", "--cgroup-parent=system.slice",
                                    "--memory=2147483648", "--memory-swap=2147483648", "--oom-score-adj=-900", "--label", "org.pragmatica.temper=v2", "-e", "POSTGRES_USER=temper",
                                    "-e", "POSTGRES_DB=temper", "-e", "POSTGRES_PASSWORD_FILE=/run/secrets/pw", "-v", "/etc/temper/temper2-pg.pw:/run/secrets/pw:ro", "-v",
                                    "temper2-pg:/var/lib/postgresql/data", RootIoHostExecPinsTest.IMAGE};

    private static String[] withArg(String[] argv, int at, String value) {
        var copy = argv.clone();

        copy[at] = value;
        return copy;
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("inTheTable")
    void anArgvOfTheTableRuns(String tool, String[] argv) throws Exception {
        var path = marked(tool, "echo answer");

        var out = fx.call().run(concat(new String[]{"host-exec", "--", path.toString()}, argv));

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(out.out()).isEqualTo("answer\n");
        assertThat(ran(tool)).isTrue();
    }

    static Stream<Arguments> offTheTable() {
        return Stream.of(Arguments.of("journalctl", new String[]{"--vacuum-size=0"}),
                         Arguments.of("journalctl", new String[]{"-u", "temperd.service", "--no-pager", "-n", "50", "--vacuum-size=0"}),
                         Arguments.of("journalctl", new String[]{"--rotate"}), Arguments.of("journalctl", new String[]{}),
                         Arguments.of("docker", new String[]{"run", "--privileged", "-v", "/:/h", "x"}), Arguments.of("docker", new String[]{"rm", "-f", "temper2-pg"}),
                         Arguments.of("docker", new String[]{"exec", "temper2-pg", "sh"}), Arguments.of("docker", new String[]{"ps", "-a", "--format", "{{.Names}}", "-q"}),
                         Arguments.of("systemctl", new String[]{"edit", "temperd.service"}), Arguments.of("systemctl", new String[]{"restart", "-f", "temperd.service"}),
                         Arguments.of("systemctl", new String[]{"mask", "sshd.service"}), Arguments.of("systemctl", new String[]{"restart", "../x"}),
                         Arguments.of("useradd", new String[]{"--system", "--shell", "/bin/bash", "--password", "!", "temperd"}),
                         Arguments.of("useradd", new String[]{"-o", "-u", "0", "temperd"}), Arguments.of("getent", new String[]{"passwd"}),
                         Arguments.of("getent", new String[]{"passwd", "a b"}), Arguments.of("getent", new String[]{"group", "root"}),
                         Arguments.of("test", new String[]{"-w", "/x"}), Arguments.of("test", new String[]{"-e", "x"}), Arguments.of("ss", new String[]{"-K"}),
                         // the one readlink row names the controller link and nothing else: no other path, no option that resolves or creates
                         Arguments.of("readlink", new String[]{"/etc/shadow"}), Arguments.of("readlink", new String[]{"-f", "/srv/temper/controller"}),
                         Arguments.of("readlink", new String[]{"/srv/temper/controller/bin/terra"}), Arguments.of("readlink", new String[]{"/srv/temper/controller", "/etc/shadow"}),
                         Arguments.of("test", new String[]{"-x", "/srv/temper/controller/bin/terra"}),
                         // temperd's tools with an argv beside their shapes: a privileged or host-mounting run, a second mount, another image form, a foreign health URL
                         Arguments.of("docker", withArg(PG_RUN, 1, "--privileged")), Arguments.of("docker", withArg(PG_RUN, 23, "/:/h")),
                         Arguments.of("docker", withArg(PG_RUN, 21, "/etc/shadow:/run/secrets/pw:ro")), Arguments.of("docker", withArg(PG_RUN, 5, "always")),
                         Arguments.of("docker", withArg(PG_RUN, 24, "postgres:16")), Arguments.of("docker", withArg(PG_RUN, 7, "0.0.0.0:55442:5432")),
                         Arguments.of("docker", new String[]{"volume", "create", "temper2-pg"}), Arguments.of("docker", new String[]{"volume", "rm", "temper2-pg"}),
                         Arguments.of("docker", new String[]{"exec", "temper2-pg", "sh", "-c", "x"}), Arguments.of("docker", new String[]{"stop", "temper2-pg"}),
                         Arguments.of("curl", new String[]{"-fsS", "--max-time", "5", "http://169.254.169.254/latest"}),
                         Arguments.of("curl", new String[]{"-fsS", "--max-time", "5", "-o", "/etc/x", "http://127.0.0.1:8443/x"}), Arguments.of("curl", new String[]{"http://x"}),
                         Arguments.of("temper-keys", new String[]{"place", "--live", "0123456789abcdef0123456789abcdef01234567"}), Arguments.of("temper-keys", new String[]{"check", "agent"}),
                         Arguments.of("temper-terms", new String[]{"derive", "temperd", "../x"}), Arguments.of("temper-terms", new String[]{"set", "P", "1"}),
                         Arguments.of("systemctl", new String[]{"--quiet", "enable", "--now", "../x"}), Arguments.of("systemctl", new String[]{"show", "-p", "A;B", "x.service"}),
                         Arguments.of("systemctl", new String[]{"--now", "enable", "temperd.service"}),
                         Arguments.of("useradd", new String[]{"--system", "--no-create-home", "--shell", "/usr/sbin/nologin", "--comment", "x", "--password", "!", "temperd"}),
                         // C-STK-R1 1: rows of main's open patterns that no caller sends are gone (the table holds exact templates only)
                         Arguments.of("test", new String[]{"-d", "/srv/temper"}), Arguments.of("systemctl", new String[]{"is-active", "temperd.service"}),
                         Arguments.of("useradd", new String[]{"--system", "--no-create-home", "--shell", "/usr/sbin/nologin", "--password", "!", "temperd"}),
                         Arguments.of("ss", new String[]{"-ltnH"}), Arguments.of("getent", new String[]{"passwd", "root"}));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("offTheTable")
    void anArgvOutsideTheToolsShapesIsRefusedAndNothingRuns(String tool, String[] argv) throws Exception {
        var path = marked(tool, "echo answer");

        var out = fx.call().run(concat(new String[]{"host-exec", "--", path.toString()}, argv));

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).isEmpty();
        assertThat(ran(tool)).as("<<the refused tool was never started>>").isFalse();
    }

    @ParameterizedTest
    @MethodSource("toolsOffTheTable")
    void aToolOffTheTableIsRefusedAndNothingRuns(String tool, String[] argv) throws Exception {
        var path = marked(tool, "echo answer");

        var out = fx.call().run(concat(new String[]{"host-exec", "--", path.toString()}, argv));

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(ran(tool)).isFalse();
    }

    static Stream<Arguments> toolsOffTheTable() {
        return Stream.of(Arguments.of("sh", new String[]{"-c", "x"}), Arguments.of("tee", new String[]{"/etc/x"}), Arguments.of("rm", new String[]{"-rf", "/x"}),
                         Arguments.of("dpkg-query", new String[]{"-W", "x"}), Arguments.of("find", new String[]{"/"}));
    }

    @Test
    void theTableIsKeyedByTheToolNotByThePath() throws Exception {
        var evil = fx.tool("journalctl-vacuum", "touch " + fx.tools.resolve("evil.ran"));

        var out = fx.call().run("host-exec", "--", evil.toString(), "--vacuum-size=0");

        assertThat(out.rc()).isEqualTo(REFUSE);
        assertThat(ran("evil")).isFalse();
    }

    @Test
    void aRelativeCommandIsAUsageError() throws Exception {
        assertThat(fx.call().run("host-exec", "--", "getent", "passwd", "x").rc()).isEqualTo(USAGE);
        assertThat(fx.call().run("host-exec", "getent", "passwd", "x").rc()).isEqualTo(USAGE);
    }

    @Test
    void getentsAbsentCodeIsStillAbsent() throws Exception {
        var path = marked("getent", "exit 2");

        assertThat(fx.call().run("host-exec", "--", path.toString(), "passwd", "temperd").rc()).isEqualTo(ABSENT);
    }

    @Test
    void hostReadIsNotThePinnedChannelAndTemperInstallNeverNamesIt() throws Exception {
        var script = Files.readString(Path.of("..", "..", "ops", "v2", "install", "temper-install").toAbsolutePath().normalize());

        assertThat(script).as("<<temper-install reaches host processes only through host-exec>>").contains("\"host-exec\"").doesNotContain("\"host-read\"");
    }

    private static String[] concat(String[] a, String[] b) {
        var out = new String[a.length + b.length];

        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
