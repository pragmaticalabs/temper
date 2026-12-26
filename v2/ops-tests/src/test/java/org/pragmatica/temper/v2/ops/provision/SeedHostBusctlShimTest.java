package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;


/// #512: runc's DetectUID reads OwnerUID from `busctl --user status`; with user@T under temper.slice systemd prints none and runc falls back to the system bus, which polkit refuses.
/// The shim (LIB code ops/v2/lib/busctl-shim/busctl, first on temper-docker's PATH through the dockerd.conf drop-in) adds the rootless parent's uid when the real output lacks it.
/// The shim names /usr/bin/busctl; the tests run a copy of it with that one path pointed at a fake busctl (the pinned path is asserted first).
class SeedHostBusctlShimTest {
    static final Path SHIM = Path.of("..", "..", "ops", "v2", "lib", "busctl-shim", "busctl").toAbsolutePath().normalize();

    @TempDir
    Path work;

    Path shim;

    @BeforeEach
    void setUp() throws Exception {
        var fake = work.resolve("fake-busctl");
        Files.writeString(fake, "#!/bin/sh\necho \"args=$*\" >> \"$FAKE_LOG\"\ncat \"$FAKE_OUT\"\nexit \"${FAKE_RC:-0}\"\n");
        Files.setPosixFilePermissions(fake, PosixFilePermissions.fromString("rwxr-xr-x"));
        var text = Files.readString(SHIM);
        assertThat(text).as("<<the shim runs the real busctl by this absolute path>>").contains("/usr/bin/busctl \"$@\"");
        shim = work.resolve("busctl");
        Files.writeString(shim, text.replace("/usr/bin/busctl", fake.toString()));
        Files.setPosixFilePermissions(shim, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private record Run(int rc, String out, String log) {}

    private Run run(String realOut, int realRc, Map<String, String> env, String... args) throws Exception {
        Files.writeString(work.resolve("out"), realOut);
        Files.deleteIfExists(work.resolve("log"));
        var cmd = new ArrayList<String>(List.of("/bin/sh", shim.toString()));
        cmd.addAll(List.of(args));
        var pb = new ProcessBuilder(cmd).directory(work.toFile()).redirectErrorStream(true);
        pb.environment().remove("ROOTLESSKIT_PARENT_EUID");
        pb.environment().put("FAKE_OUT", work.resolve("out").toString());
        pb.environment().put("FAKE_LOG", work.resolve("log").toString());
        pb.environment().put("FAKE_RC", Integer.toString(realRc));
        pb.environment().putAll(env);
        var p = HermeticProcess.start(pb);
        var out = new String(p.getInputStream().readAllBytes());
        assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
        var log = Files.exists(work.resolve("log")) ? Files.readString(work.resolve("log")) : "";
        return new Run(p.exitValue(), out, log);
    }

    @Test
    void theShimIsARepoFileOfTheLibTreeExecutableAndSaysWhy() throws Exception {
        assertThat(SHIM).exists();
        assertThat(Files.getPosixFilePermissions(SHIM)).contains(PosixFilePermission.OWNER_EXECUTE);
        assertThat(Files.readString(SHIM)).startsWith("#!/bin/sh").contains("#512").contains("DetectUID");
    }

    @Test
    void aUserStatusWithoutOwnerUidGetsTheRootlessParentsUid() throws Exception {
        var r = run("Bus Name=x\nUnixUserID=1001\n", 0, Map.of("ROOTLESSKIT_PARENT_EUID", "1001"), "--user", "status");

        assertThat(r.rc()).isZero();
        assertThat(r.out()).isEqualTo("Bus Name=x\nUnixUserID=1001\nOwnerUID=1001\n");
        assertThat(r.log()).isEqualTo("args=--user status\n");
    }

    @Test
    void aStatusCarryingOwnerUidIsLeftAlone() throws Exception {
        var r = run("Bus Name=x\nOwnerUID=77\n", 0, Map.of("ROOTLESSKIT_PARENT_EUID", "1001"), "--user", "status");

        assertThat(r.out()).isEqualTo("Bus Name=x\nOwnerUID=77\n");
    }

    @Test
    void aStatusWithoutTheRootlessParentVariableIsLeftAlone() throws Exception {
        var r = run("Bus Name=x\n", 0, Map.of(), "--user", "status");

        assertThat(r.out()).isEqualTo("Bus Name=x\n");
    }

    @Test
    void theFlagMayFollowTheVerb() throws Exception {
        var r = run("Bus Name=x\n", 0, Map.of("ROOTLESSKIT_PARENT_EUID", "1001"), "status", "--user");

        assertThat(r.out()).isEqualTo("Bus Name=x\nOwnerUID=1001\n");
    }

    @Test
    void aSystemBusStatusAndOtherCallsPassThroughUnchanged() throws Exception {
        var env = Map.of("ROOTLESSKIT_PARENT_EUID", "1001");

        assertThat(run("Bus Name=x\n", 0, env, "status").out()).isEqualTo("Bus Name=x\n");
        var other = run("NAME PID\n", 0, env, "--user", "list");
        assertThat(other.out()).isEqualTo("NAME PID\n");
        assertThat(other.log()).isEqualTo("args=--user list\n");
    }

    @Test
    void aFailingBusctlKeepsItsExitCodeAndGetsNoOwnerUid() throws Exception {
        var r = run("boom\n", 3, Map.of("ROOTLESSKIT_PARENT_EUID", "1001"), "--user", "status");

        assertThat(r.rc()).isEqualTo(3);
        assertThat(r.out()).isEqualTo("boom\n");
    }
}
