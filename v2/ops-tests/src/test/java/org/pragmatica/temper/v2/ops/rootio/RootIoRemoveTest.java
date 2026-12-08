package org.pragmatica.temper.v2.ops.rootio;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// `root-io remove PATH` (C-V247-R1 item 2: the provisioner takes a drop-in it wrote back out when sshd rejects it): one regular file, unlinked
/// through the same walk as every other verb. Every test is one input.
class RootIoRemoveTest {
    static final int OK = 0;
    static final int USAGE = 2;
    static final int ABSENT = 10;
    static final int REFUSE = 12;

    @TempDir
    Path tmp;

    RootIoFixture fx;

    @BeforeEach
    void fixture() throws Exception {
        fx = new RootIoFixture(tmp);
    }

    /// the directory chain with trusted modes (the fixture's own createDirectories would leave the parents at the umask's 0775)
    private void sshdDirectory() throws Exception {
        for (var part : new String[] {"etc", "etc/ssh", "etc/ssh/sshd_config.d"}) {
            RootIoFixture.dir(fx.root.resolve(part), "rwxr-xr-x");
        }
    }

    @Test
    void aRegularFileIsRemovedAndTheDirectoryKeepsItsOtherFiles() throws Exception {
        sshdDirectory();

        var gone = fx.file("/etc/ssh/sshd_config.d/90-temper-login.conf", "Match User temper\n");
        var kept = fx.file("/etc/ssh/sshd_config.d/10-other.conf", "# other\n");

        var out = fx.call().run("remove", "/etc/ssh/sshd_config.d/90-temper-login.conf");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(gone).as("<<remove unlinks the file>>").doesNotExist();
        assertThat(kept).as("<<remove touches nothing else>>").hasContent("# other\n");
    }

    @Test
    void aFileThatIsNotThereIsAbsentAndNothingChanges() throws Exception {
        sshdDirectory();
        fx.file("/etc/ssh/sshd_config.d/10-other.conf", "# other\n");

        var out = fx.call().run("remove", "/etc/ssh/sshd_config.d/90-temper-login.conf");

        assertThat(out.rc()).as("<<remove of an absent file is ABSENT>> " + out.err()).isEqualTo(ABSENT);
        assertThat(fx.root.resolve("etc/ssh/sshd_config.d/10-other.conf")).hasContent("# other\n");
    }

    @Test
    void aDirectoryIsRefusedAndKept() throws Exception {
        sshdDirectory();

        var dir = fx.root.resolve("etc/ssh/sshd_config.d/90-temper-login.conf");

        RootIoFixture.dir(dir, "rwxr-xr-x");

        var out = fx.call().run("remove", "/etc/ssh/sshd_config.d/90-temper-login.conf");

        assertThat(out.rc()).as("<<remove never removes a directory>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("is not a regular file");
        assertThat(dir).as("<<the directory stays>>").isDirectory();
    }

    @Test
    void aSymlinkAtTheLeafIsRefusedAndItsTargetIsKept() throws Exception {
        var target = fx.decoy.resolve("data");

        Files.writeString(target, "KEEP\n");
        sshdDirectory();
        Files.createSymbolicLink(fx.root.resolve("etc/ssh/sshd_config.d/90-temper-login.conf"), target);

        var out = fx.call().run("remove", "/etc/ssh/sshd_config.d/90-temper-login.conf");

        assertThat(out.rc()).as("<<remove never follows a link>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("symlink at");
        assertThat(target).hasContent("KEEP\n");
        assertThat(fx.root.resolve("etc/ssh/sshd_config.d/90-temper-login.conf")).isSymbolicLink();
    }

    @Test
    void aSymlinkedDirectoryOnTheWayIsRefusedAndTheFileBehindItIsKept() throws Exception {
        var behind = fx.decoy.resolve("sshd_config.d");

        Files.createDirectories(behind);
        Files.writeString(behind.resolve("90-temper-login.conf"), "KEEP\n");
        sshdDirectory();
        Files.delete(fx.root.resolve("etc/ssh/sshd_config.d"));
        Files.createSymbolicLink(fx.root.resolve("etc/ssh/sshd_config.d"), behind);

        var out = fx.call().run("remove", "/etc/ssh/sshd_config.d/90-temper-login.conf");

        assertThat(out.rc()).as("<<remove never walks a link>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("symlink at");
        assertThat(behind.resolve("90-temper-login.conf")).hasContent("KEEP\n");
    }

    @Test
    void aGroupWritableFileIsRefusedAndKept() throws Exception {
        sshdDirectory();

        var file = fx.file("/etc/ssh/sshd_config.d/90-temper-login.conf", "x\n");

        RootIoFixture.mode(file, "rw-rw-r--");

        var out = fx.call().run("remove", "/etc/ssh/sshd_config.d/90-temper-login.conf");

        assertThat(out.rc()).as("<<a file temper could write is not root's to remove blind>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("group/other-writable");
        assertThat(file).exists();
    }

    /// C-V247-G2 (6): `remove` unlinks ONE fixed list of paths (today: the sshd drop-in), whatever else is a root-owned regular file.
    @Test
    void aRootOwnedRegularFileNotOnTheListIsRefusedAndKept() throws Exception {
        sshdDirectory();

        var other = fx.file("/etc/ssh/sshd_config.d/10-other.conf", "# other\n");

        var out = fx.call().run("remove", "/etc/ssh/sshd_config.d/10-other.conf");

        assertThat(out.rc()).as("<<remove refuses a path that is not on its list>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("is not on the list of paths remove unlinks");
        assertThat(other).as("<<a path off the list stays>>").hasContent("# other\n");
    }

    @Test
    void theSudoersFileOfTheGateIsRefusedAndKept() throws Exception {
        RootIoFixture.dir(fx.root.resolve("etc/sudoers.d"), "rwxr-xr-x");

        var sudoers = fx.file("/etc/sudoers.d/temper-gate", "temper ALL=(root) NOPASSWD: /usr/local/sbin/temper-gate\n");

        var out = fx.call().run("remove", "/etc/sudoers.d/temper-gate");

        assertThat(out.rc()).as("<<remove never takes the gate's sudoers file>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("is not on the list of paths remove unlinks");
        assertThat(sudoers).as("<<the sudoers file stays>>").exists();
    }

    @Test
    void aPathOffTheListIsRefusedBeforeAnyWalk() throws Exception {
        var out = fx.call().run("remove", "/etc/nothing/there.conf");

        assertThat(out.rc()).as("<<the list check comes before the walk: REFUSE, not ABSENT>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("is not on the list of paths remove unlinks");
    }

    /// [guess] the list is compared on the normalized path (`//` and `/./` collapse as they do for the walk, `..` and a trailing `/` stay refused):
    /// the same file is opened either way. A CTO ruling for "refuse any other spelling" turns these into REFUSE.
    @Test
    void theDropInThroughAnotherSpellingIsTheSameFileAndIsRemoved() throws Exception {
        for (var spelling : new String[] {"/etc/ssh//sshd_config.d/90-temper-login.conf", "/etc/ssh/./sshd_config.d/90-temper-login.conf"}) {
            sshdDirectory();

            var file = fx.file("/etc/ssh/sshd_config.d/90-temper-login.conf", "Match User temper\n");

            var out = fx.call().run("remove", spelling);

            assertThat(out.rc()).as("<<the normalized path decides: " + spelling + ">> " + out.err()).isEqualTo(OK);
            assertThat(file).as("<<the drop-in is gone through " + spelling + ">>").doesNotExist();
        }
    }

    @Test
    void aDotDotSpellingOfTheDropInIsRefused() throws Exception {
        sshdDirectory();

        var file = fx.file("/etc/ssh/sshd_config.d/90-temper-login.conf", "Match User temper\n");

        var out = fx.call().run("remove", "/etc/ssh/x/../sshd_config.d/90-temper-login.conf");

        assertThat(out.rc()).as("<<remove refuses a path with '..'>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("contains '..'");
        assertThat(file).exists();
    }

    @Test
    void theChangeLedgerIsRefusedAndKept() throws Exception {
        RootIoFixture.dir(fx.root.resolve("etc/temper"), "rwxr-xr-x");

        var ledger = fx.file("/etc/temper/ledger", "2026-12-06T00:00:00Z provision x\n");

        var out = fx.call().run("remove", "/etc/temper/ledger");

        assertThat(out.rc()).as("<<remove never takes the change ledger>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("is not on the list of paths remove unlinks");
        assertThat(ledger).as("<<the ledger stays>>").hasContent("2026-12-06T00:00:00Z provision x\n");
    }

    // ---- C-SH-PLAN 7c: the files seed-host's unseed takes back (W1, W2, W3, W13, W14) and its one link (W4) ----------------------------------------

    static final String[] SEED_FILES = {"/etc/systemd/system/temper.slice", "/etc/systemd/system/user@1001.service.d/90-temper.conf",
                                        "/etc/systemd/user/temper-docker.service", "/etc/systemd/system/user.slice.d/90-temper.conf",
                                        "/etc/systemd/system/system.slice.d/90-temper.conf"};
    static final String WANTS = "/etc/systemd/user/default.target.wants/temper-docker.service";

    private Path directories(String path) throws Exception {
        var dir = fx.root;

        for (var part : path.substring(1).split("/")) {
            dir = RootIoFixture.dir(dir.resolve(part), "rwxr-xr-x");
        }

        return dir;
    }

    @ParameterizedTest
    @ValueSource(strings = {"/etc/systemd/system/temper.slice", "/etc/systemd/system/user@1001.service.d/90-temper.conf", "/etc/systemd/user/temper-docker.service",
                            "/etc/systemd/system/user.slice.d/90-temper.conf", "/etc/systemd/system/system.slice.d/90-temper.conf", "/etc/systemd/system/user@7.service.d/90-temper.conf"})
    void aSeedHostFileOfTheListIsRemovedAndItsNeighboursStay(String path) throws Exception {
        var dir = directories(path.substring(0, path.lastIndexOf('/')));
        var gone = fx.file(path, "[Slice]\nMemoryMax=1\n");
        var kept = fx.file(path.substring(0, path.lastIndexOf('/')) + "/10-other.conf", "# other\n");

        var out = fx.call().run("remove", path);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(gone).as("<<remove unlinks " + path + ">>").doesNotExist();
        assertThat(kept).as("<<remove touches nothing else in " + dir + ">>").hasContent("# other\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/etc/systemd/system/temper.slice", "/etc/systemd/system/user@1001.service.d/90-temper.conf", "/etc/systemd/user/temper-docker.service",
                            "/etc/systemd/system/user.slice.d/90-temper.conf", "/etc/systemd/system/system.slice.d/90-temper.conf"})
    void aGroupWritableSeedHostFileIsRefusedAndKept(String path) throws Exception {
        directories(path.substring(0, path.lastIndexOf('/')));

        var file = fx.file(path, "x\n");

        RootIoFixture.mode(file, "rw-rw-r--");

        var out = fx.call().run("remove", path);

        assertThat(out.rc()).as("<<a seed-host file temper could write is not removed blind: " + path + ">> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("group/other-writable");
        assertThat(file).exists();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/etc/systemd/system/temper.slice", "/etc/systemd/system/user@1001.service.d/90-temper.conf", "/etc/systemd/user/temper-docker.service"})
    void aSymlinkAtASeedHostFileIsRefusedAndItsTargetIsKept(String path) throws Exception {
        var target = fx.decoy.resolve("data");

        Files.writeString(target, "KEEP\n");
        directories(path.substring(0, path.lastIndexOf('/')));
        Files.createSymbolicLink(fx.root.resolve(path.substring(1)), target);

        var out = fx.call().run("remove", path);

        assertThat(out.rc()).as("<<remove never follows a link at " + path + ">> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("symlink at");
        assertThat(target).hasContent("KEEP\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/etc/systemd/system/user@.service.d/90-temper.conf", "/etc/systemd/system/user@x.service.d/90-temper.conf", "/etc/systemd/system/user@01.service.d/90-temper.conf",
                            "/etc/systemd/system/user@1001.service.d/10-other.conf", "/etc/systemd/system/user@1001.service/90-temper.conf",
                            "/etc/systemd/system/system.slice.d/10-other.conf", "/etc/systemd/system/other.slice", "/etc/systemd/user/other.service",
                            "/etc/systemd/system/temperd.service", "/etc/systemd/system/user-1001.slice.d/10-other.conf",
                            "/etc/systemd/system/oomd.conf.d/90-temper.conf"})
    void aNeighbourOfASeedHostPathIsRefusedAndKept(String path) throws Exception {
        directories(path.substring(0, path.lastIndexOf('/')));

        var file = fx.file(path, "x\n");
        var out = fx.call().run("remove", path);

        assertThat(out.rc()).as("<<remove refuses " + path + " (not on its list)>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("is not on the list of paths remove unlinks");
        assertThat(file).as("<<" + path + " stays>>").exists();
    }

    @Test
    void theWantsLinkIsRemovedAndItsTargetIsKept() throws Exception {
        var dir = directories("/etc/systemd/user/default.target.wants");
        var unit = fx.file("/etc/systemd/user/temper-docker.service", "[Service]\n");

        Files.createSymbolicLink(dir.resolve("temper-docker.service"), Path.of("../temper-docker.service"));

        var out = fx.call().run("remove", WANTS);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(Files.exists(dir.resolve("temper-docker.service"), java.nio.file.LinkOption.NOFOLLOW_LINKS)).as("<<the link is gone>>").isFalse();
        assertThat(unit).as("<<the unit it pointed at stays>>").exists();
    }

    @Test
    void aRegularFileAtTheWantsLinkIsRefusedAndKept() throws Exception {
        directories("/etc/systemd/user/default.target.wants");

        var file = fx.file(WANTS, "x\n");
        var out = fx.call().run("remove", WANTS);

        assertThat(out.rc()).as("<<the link path takes a link only>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("is not a symlink");
        assertThat(file).exists();
    }

    @Test
    void theWantsLinkThatIsNotThereIsAbsent() throws Exception {
        directories("/etc/systemd/user/default.target.wants");

        assertThat(fx.call().run("remove", WANTS).rc()).as("<<an absent link is ABSENT>>").isEqualTo(ABSENT);
    }

    // ---- CTO C-R1-TC-PORTS-2: seed-host's sysctl drop-in, which unseed takes back -----------------------------------------------------------------

    static final String PORTS = "/etc/sysctl.d/90-temper-ports.conf";

    @Test
    void theSysctlPortsDropInIsRemovedAndItsNeighbourStays() throws Exception {
        directories("/etc/sysctl.d");

        var gone = fx.file(PORTS, "net.ipv4.ip_local_port_range = 32768 60999\n");
        var kept = fx.file("/etc/sysctl.d/10-other.conf", "# other\n");
        var out = fx.call().run("remove", PORTS);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(gone).as("<<remove unlinks the sysctl ports drop-in>>").doesNotExist();
        assertThat(kept).as("<<the neighbour stays>>").hasContent("# other\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/etc/sysctl.d/91-x.conf", "/etc/sysctl.d/90-temper-ports.conf.bak", "/etc/sysctl.d/90-temper.conf", "/etc/sysctl.conf",
                            "/etc/sysctl.d/90-temper-ports.conf/x", "/etc/sysctl.d/sub/90-temper-ports.conf"})
    void aSiblingOfTheSysctlPortsDropInIsRefusedAndKept(String path) throws Exception {
        directories(path.substring(0, path.lastIndexOf('/')));

        var file = fx.file(path, "x\n");
        var out = fx.call().run("remove", path);

        assertThat(out.rc()).as("<<remove refuses " + path + " (not on its list)>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("is not on the list of paths remove unlinks");
        assertThat(file).as("<<" + path + " stays>>").exists();
    }

    @Test
    void aSymlinkAtTheSysctlPortsDropInIsRefusedAndItsTargetIsKept() throws Exception {
        var target = fx.decoy.resolve("data");

        Files.writeString(target, "KEEP\n");
        var dir = directories("/etc/sysctl.d");

        Files.createSymbolicLink(dir.resolve("90-temper-ports.conf"), target);

        var out = fx.call().run("remove", PORTS);

        assertThat(out.rc()).as("<<remove never follows a link at the sysctl drop-in>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("symlink at");
        assertThat(target).hasContent("KEEP\n");
    }

    // ---- seed-host's port row: the docker unit's dockerd drop-in, which unseed takes back; the dockerd wrapper is LIB code and is NOT removable (C-R1-TC-PORTS-3) --------------------------------------------

    static final String WRAPPER = "/usr/local/lib/temper-v2/dockerd-narrow";
    static final String DOCKERD_DROPIN = "/etc/systemd/user/temper-docker.service.d/dockerd.conf";

    @ParameterizedTest
    @ValueSource(strings = {DOCKERD_DROPIN})
    void theDockerdDropInIsRemovedAndItsNeighbourStays(String path) throws Exception {
        var parent = path.substring(0, path.lastIndexOf('/'));

        directories(parent);

        var gone = fx.file(path, "x\n");
        var kept = fx.file(parent + "/other", "# other\n");
        var out = fx.call().run("remove", path);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(gone).as("<<remove unlinks " + path + ">>").doesNotExist();
        assertThat(kept).as("<<the neighbour stays>>").hasContent("# other\n");
    }

    @Test
    void aSymlinkedParentOfTheDockerdDropInIsRefusedAndTheFileBehindItIsKept() throws Exception {
        var behind = fx.decoy.resolve("temper-docker.service.d");

        Files.createDirectories(behind);
        Files.writeString(behind.resolve("dockerd.conf"), "KEEP\n");

        var dir = directories("/etc/systemd/user");

        Files.createSymbolicLink(dir.resolve("temper-docker.service.d"), behind);

        var out = fx.call().run("remove", DOCKERD_DROPIN);

        assertThat(out.rc()).as("<<remove never walks a link>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("symlink at");
        assertThat(behind.resolve("dockerd.conf")).hasContent("KEEP\n");
    }

    @Test
    void theDockerdWrapperIsRefusedAndKept() throws Exception {
        directories("/usr/local/lib/temper-v2");

        var file = fx.file(WRAPPER, "#!/bin/sh\n");
        var out = fx.call().run("remove", WRAPPER);

        assertThat(out.rc()).as("<<the wrapper is LIB code: remove refuses it>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("is not on the list of paths remove unlinks");
        assertThat(file).as("<<the wrapper stays>>").hasContent("#!/bin/sh\n");
    }

    @Test
    void aSymlinkAtTheDockerdWrapperIsRefusedAndItsTargetIsKept() throws Exception {
        var target = fx.decoy.resolve("data");

        Files.writeString(target, "KEEP\n");
        var dir = directories("/usr/local/lib/temper-v2");

        Files.createSymbolicLink(dir.resolve("dockerd-narrow"), target);

        var out = fx.call().run("remove", WRAPPER);

        assertThat(out.rc()).as("<<remove refuses a link at the wrapper path>> " + out.err()).isEqualTo(REFUSE);
        // the wrapper is not on REMOVABLE, so the LIST refuses before the link is looked at; the symlink enforcer is pinned by the sshd and sysctl drop-in tests
        assertThat(out.err()).as("<<the cause: the list, the wrapper is not removable>>").contains("is not on the list of paths remove unlinks");
        assertThat(target).hasContent("KEEP\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/usr/local/lib/temper-v2/other", "/usr/local/lib/temper-v2/dockerd-narrow.bak", "/usr/local/lib/dockerd-narrow", "/usr/local/bin/dockerd-narrow",
                            "/etc/systemd/user/temper-docker.service.d/other.conf", "/etc/systemd/user/temper-docker.service.d/dockerd.conf.bak",
                            "/etc/systemd/user/other.service.d/dockerd.conf", "/etc/xdg/systemd/user/temper-docker.service.d/dockerd.conf"})
    void aSiblingOfTheDockerdDropInOrWrapperIsRefusedAndKept(String path) throws Exception {
        directories(path.substring(0, path.lastIndexOf('/')));

        var file = fx.file(path, "x\n");
        var out = fx.call().run("remove", path);

        assertThat(out.rc()).as("<<remove refuses " + path + " (not on its list)>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("is not on the list of paths remove unlinks");
        assertThat(file).as("<<" + path + " stays>>").exists();
    }

    @ParameterizedTest
    @ValueSource(strings = {DOCKERD_DROPIN})
    void aSymlinkAtTheDockerdDropInIsRefusedAndItsTargetIsKept(String path) throws Exception {
        var target = fx.decoy.resolve("data");

        Files.writeString(target, "KEEP\n");
        var dir = directories(path.substring(0, path.lastIndexOf('/')));

        Files.createSymbolicLink(dir.resolve(path.substring(path.lastIndexOf('/') + 1)), target);

        var out = fx.call().run("remove", path);

        assertThat(out.rc()).as("<<remove never follows a link at " + path + ">> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("symlink at");
        assertThat(target).hasContent("KEEP\n");
    }

    // ---- seed-host's w18: the per-uid slice drop-in user-<uid>.slice.d/90-temper.conf, the uid a positive decimal without a leading zero ----------------

    @ParameterizedTest
    @ValueSource(strings = {"/etc/systemd/system/user-1001.slice.d/90-temper.conf", "/etc/systemd/system/user-7.slice.d/90-temper.conf"})
    void aPerUidSliceDropInIsRemovedAndItsNeighbourStays(String path) throws Exception {
        var parent = path.substring(0, path.lastIndexOf('/'));

        directories(parent);

        var gone = fx.file(path, "[Slice]\nMemoryMax=1\n");
        var kept = fx.file(parent + "/10-other.conf", "# other\n");
        var out = fx.call().run("remove", path);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(gone).as("<<remove unlinks " + path + ">>").doesNotExist();
        assertThat(kept).as("<<the neighbour stays>>").hasContent("# other\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/etc/systemd/system/user-0.slice.d/90-temper.conf", "/etc/systemd/system/user-01.slice.d/90-temper.conf",
                            "/etc/systemd/system/user-.slice.d/90-temper.conf", "/etc/systemd/system/user-x.slice.d/90-temper.conf",
                            "/etc/systemd/system/user-1001.slice.d/91-x.conf", "/etc/systemd/system/user-1001.slice/90-temper.conf",
                            "/etc/systemd/system/user-1001.service.d/90-temper.conf", "/etc/systemd/system/user-1001.slice.d.d/90-temper.conf",
                            "/etc/systemd/user/user-1001.slice.d/90-temper.conf"})
    void aNeighbourOfAPerUidSliceDropInIsRefusedAndKept(String path) throws Exception {
        directories(path.substring(0, path.lastIndexOf('/')));

        var file = fx.file(path, "x\n");
        var out = fx.call().run("remove", path);

        assertThat(out.rc()).as("<<remove refuses " + path + " (not on its list)>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("is not on the list of paths remove unlinks");
        assertThat(file).as("<<" + path + " stays>>").exists();
    }

    @Test
    void aSymlinkAtAPerUidSliceDropInIsRefusedAndItsTargetIsKept() throws Exception {
        var target = fx.decoy.resolve("data");

        Files.writeString(target, "KEEP\n");
        var dir = directories("/etc/systemd/system/user-1001.slice.d");

        Files.createSymbolicLink(dir.resolve("90-temper.conf"), target);

        var out = fx.call().run("remove", "/etc/systemd/system/user-1001.slice.d/90-temper.conf");

        assertThat(out.rc()).as("<<remove never follows a link at the per-uid slice drop-in>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("symlink at");
        assertThat(target).hasContent("KEEP\n");
    }

    @Test
    void theSeedLinkIsRemovedAndItsTargetIsKept() throws Exception {
        var dir = directories("/srv/temper");
        var seed = RootIoFixture.dir(dir.resolve("m2-seed-a"), "rwxr-xr-x");

        Files.createSymbolicLink(dir.resolve("m2-seed"), Path.of("m2-seed-a"));

        var out = fx.call().run("remove", "/srv/temper/m2-seed");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(Files.exists(dir.resolve("m2-seed"), java.nio.file.LinkOption.NOFOLLOW_LINKS)).as("<<W9 is unlinked>>").isFalse();
        assertThat(seed).as("<<the seed it pointed at stays>>").isDirectory();
    }

    @Test
    void aRegularFileAtTheSeedLinkIsRefusedAndKept() throws Exception {
        directories("/srv/temper");

        var file = fx.file("/srv/temper/m2-seed", "x\n");
        var out = fx.call().run("remove", "/srv/temper/m2-seed");

        assertThat(out.rc()).as("<<the symlink-leaf rule takes a link only>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("is not a symlink");
        assertThat(file).exists();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/srv/temper/controller", "/etc/temper/ledger", "/etc/systemd/user/other.service", "/srv/temper/m2-seed-a", "/etc/systemd/system/temper.slice"})
    void aSymlinkLeafOffTheLinkListIsRefusedAndKept(String path) throws Exception {
        var target = fx.decoy.resolve("data");

        Files.writeString(target, "KEEP\n");
        directories(path.substring(0, path.lastIndexOf('/')));
        Files.createSymbolicLink(fx.root.resolve(path.substring(1)), target);

        var out = fx.call().run("remove", path);

        assertThat(out.rc()).as("<<remove unlinks a symlink leaf only for W4 and W9, not " + path + ">> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains(path.equals("/etc/systemd/system/temper.slice") ? "symlink at" : "is not on the list of paths remove unlinks");
        assertThat(fx.root.resolve(path.substring(1))).isSymbolicLink();
        assertThat(target).hasContent("KEEP\n");
    }

    @Test
    void aMissingArgumentOrTwoArgumentsIsAUsageError() throws Exception {
        assertThat(fx.call().run("remove").rc()).isEqualTo(USAGE);
        assertThat(fx.call().run("remove", "/a", "/b").rc()).isEqualTo(USAGE);
    }
}
