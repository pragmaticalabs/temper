package org.pragmatica.temper.v2.ops.gate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// `ops/v2/gate/lib/drift-read` (design §13.4.6, row `read-drift`), unit arms in a fake root ([DriftFixture]): the baseline is taken
/// by the script as the scratch uid `tpc` (2999), the compare runs as `temper` (2001), and each arm plants one thing the class named
/// in its test must read red while every other class stays green. The positive control (a clean host reads green) and the
/// unread arms (a class that cannot be read is listed unread and the run is not green) come first. Host arms (real uids, real
/// mounts, `usermod -aG docker tpc`) are the owner's S0/S2/S3A steps, not these.
class DriftReadTest {
    private static final List<String> ALL = List.of("MOUNTS",
                                                    "D1",
                                                    "D2",
                                                    "D3",
                                                    "D4",
                                                    "D5",
                                                    "D6",
                                                    "D7",
                                                    "D8",
                                                    "D9",
                                                    "D11",
                                                    "D12",
                                                    "AETHER");

    private DriftFixture box;

    @BeforeEach
    void aHostWithItsBaseline() throws Exception {
        box = DriftFixture.create();
        assertThat(Files.getAttribute(box.base, "unix:uid")).as("the test user must not be root: access(W_OK) would answer yes everywhere")
                  .isNotEqualTo(0);
        box.takeBaseline();
    }

    @AfterEach
    void removeTheHost() throws Exception {
        box.close();
    }

    // ---- positive control, the printed lists ------------------------------------------------------------------
    @Test
    void aCleanHost_readsEveryClassGreen_andPrintsTheMountListAndTheClassesNotRead() throws Exception {
        var out = box.compare();

        assertThat(out.rc()).as(out.out()).isZero();
        assertOnly(out, 0);
        assertThat(out.out()).contains("result: green", "unread-classes: -")
                  .contains("mount /usr/local ext4 walked",
                            "mount /run tmpfs walked",
                            "mount / ext4 walked",
                            "mount /snap/core20/2922 squashfs walked")
                  .contains("mount /proc proc excluded",
                            "mount /sys/fs/cgroup cgroup2 excluded",
                            "mount /var/lib/docker/overlay2/x/merged overlay excluded")
                  .contains("not-read: credentials uid temper could read",
                            "not-read: device nodes",
                            "not-read: D-Bus methods that do not go through polkit",
                            "not-read: authorized_keys of root and of temper",
                            "not-read: exec chains of units that run as a user other than aether, and of root's cron jobs");
    }

    @Test
    void theBaseline_isTakenByTheScript_andEveryEntryCarriesItsReason() throws Exception {
        var baseline = box.baseline();

        assertThat(baseline).doesNotContain("aether").contains("\"taken_as\": \"tpc\"",
                                      "\"temper:<primary>\"",
                                      "\"socket /run/user/<U>/bus\"");
        assertThat(count(baseline, "\"key\"")).isGreaterThan(15).isEqualTo(count(baseline, "\"reason\"") - 1);
    }

    @Test
    void everyAsTheUidRead_runsUnderSetprivWithTheRegidAndTheInitGroups_andFindStaysOnItsMount() throws Exception {
        box.resetLogs();
        box.compare();
        var privs = box.log("setpriv.log").lines().toList();
        var finds = box.log("find.log");

        assertThat(privs).isNotEmpty()
                         .allMatch(l -> l.startsWith("--reuid=2001 --regid=2001 --init-groups ")
                                        || l.startsWith("--reuid=2002 --regid=2002 --init-groups "));  // temper, and aether (B4 R: its chain check)
        for (var mount : List.of("/", "/run", "/run/user/2001", "/usr/local", "/snap/core20/2922")) {
            assertThat(finds).contains(box.root + mount + " -xdev -type s -writable",
                                       box.root + mount + " -xdev -perm /6000 -type f");
        }

        assertThat(finds).contains(box.root + "/sys/fs/cgroup -writable").doesNotContain(box.root + "/proc -xdev");
    }

    // ---- unread is never green ---------------------------------------------------------------------------------
    static Stream<Arguments> toolsWithTheirClasses() {
        return Stream.of(Arguments.of("id", List.of("D1", "AETHER")),
                         Arguments.of("sudo", List.of("D2", "AETHER")),
                         Arguments.of("ss", List.of("D3", "D11")),
                         Arguments.of("getcap", List.of("D5")),
                         Arguments.of("pkaction", List.of("D6")),
                         Arguments.of("pkcheck", List.of("D6")),
                         Arguments.of("passwd", List.of("D7")),
                         Arguments.of("loginctl", List.of("D7")),
                         Arguments.of("systemctl", List.of("D9", "AETHER")),
                         Arguments.of("atq", List.of("D12")),
                         Arguments.of("setpriv", List.of("D2", "D3", "D4", "D9", "AETHER")),
                         Arguments.of("find", List.of("D3", "D4", "D5")));
    }

    @ParameterizedTest(name = "without {0}: {1} unread")
    @MethodSource("toolsWithTheirClasses")
    void aClassWhoseToolIsAbsent_isListedUnread_neverGreen(String tool, List<String> unread) throws Exception {
        box.removeTool(tool);
        var out = box.compare();

        for (var cls : unread) {
            assertThat(verdict(out, cls)).as("%s without %s\n%s", cls, tool, out.out()).isEqualTo("unread");
        }

        assertThat(out.out()).contains("unread-classes: " + String.join(" ",
                                                                        ALL.stream().filter(unread::contains).toList()));
        assertThat(out.out()).contains("result: unread");
        assertThat(out.rc()).isEqualTo(83);
        assertThat(ALL.stream().filter(c -> !unread.contains(c)).map(c -> verdict(out, c))).containsOnly("green");
    }

    @Test
    void aMissingMountinfo_readsNothing_andClaimsNothing() throws Exception {
        box.mutate(() -> java.nio.file.Files.delete(box.root.resolve("proc/self/mountinfo")));
        var out = box.compare();

        assertThat(out.rc()).isEqualTo(83);
        assertThat(out.out()).doesNotContain("green");
    }

    @Test
    void noPidOfTheUid_leavesD6UnreadAndTheRunningHalfOfD1Empty() throws Exception {
        box.mutate(() -> deleteTree("proc/100"));
        var out = box.compare();

        assertThat(verdict(out, "D6")).isEqualTo("unread");
        assertThat(out.rc()).isEqualTo(83);
    }

    @Test
    void initsUserNamespaceUnreadable_leavesD8Unread() throws Exception {
        box.mutate(() -> deleteTree("proc/1"));
        assertThat(verdict(box.compare(), "D8")).isEqualTo("unread");
    }

    @Test
    void aReadThatBreaksOnItsInput_leavesItsClassUnread_notGreenNorACrash() throws Exception {
        box.mutate(() -> box.process(100,
                                     DriftFixture.TEMPER,
                                     "not-a-gid",
                                     "0000000000000000",
                                     "/user.slice/user-2001.slice/user@2001.service/a.service",
                                     "user:[4026531837]"));
        var out = box.compare();

        assertThat(verdict(out, "D1")).isEqualTo("unread");
        assertThat(out.out()).contains("unread: ValueError");
        assertThat(out.rc()).isEqualTo(83);
    }

    @Test
    void theGateNotInstalled_leavesD9Unread() throws Exception {
        box.mutate(() -> Files.delete(box.root.resolve("usr/local/lib/temper-v2/gate/temper-gate")));
        var out = box.compare();

        assertThat(verdict(out, "D9")).isEqualTo("unread");
        assertThat(out.out() + out.err()).contains("not installed at /usr/local/lib/temper-v2/gate/temper-gate");
    }

    /// C-BB2-LEDGER-PATH (2): the gate is installed at one path; a copy at either superseded location is not the gate.
    @ParameterizedTest
    @ValueSource(strings = {"usr/local/sbin/temper-gate", "usr/local/bin/temper-gate", "usr/local/lib/temper-gate/temper-gate"})
    void aGateAtASupersededLocation_isNotTheGate_d9StaysUnread(String old) throws Exception {
        box.mutate(() -> {
            Files.delete(box.root.resolve("usr/local/lib/temper-v2/gate/temper-gate"));
            box.put(old, "#!/bin/sh\n");
        });

        assertThat(verdict(box.compare(), "D9")).isEqualTo("unread");
    }

    @Test
    void aStageThatPinsNoRevision_leavesD9Unread() throws Exception {
        box.subject(DriftFixture.TPC);
        var out = box.run("take", "tpc");

        assertThat(out.rc()).isZero();
        box.mutate(() -> box.put("etc/temper/drift-baseline.json", out.out()));
        box.subject(DriftFixture.TEMPER);
        var compared = box.compare();

        assertThat(verdict(compared, "D9")).isEqualTo("unread");
        assertThat(compared.rc()).isEqualTo(83);
    }

    // ---- the baseline and the call are refused when they are not what they claim ---------------------------------
    @Test
    void aBaselineEntryWithoutItsReason_refusesTheRun() throws Exception {
        box.mutate(() -> box.put("etc/temper/drift-baseline.json",
                                 box.baseline().replaceFirst("\"reason\": \"[^\"]*\"", "\"reason\": \"\"")));
        assertRefused(box.compare(), "reason");
    }

    @Test
    void aStageRevisionPinWithoutItsReason_refusesTheRun() throws Exception {
        box.mutate(() -> box.put("etc/temper/drift-baseline.json",
                                 box.baseline()
                                    .replace("\"reason\": \"the revision the stage pins, given at take\"",
                                             "\"reason\": \"\"")));
        assertRefused(box.compare(), "stage.rev");
    }

    @Test
    void aBaselineClassTheScriptDoesNotKnow_refusesTheRun() throws Exception {
        box.mutate(() -> box.put("etc/temper/drift-baseline.json",
                                 box.baseline().replace("\"classes\": {", "\"classes\": {\"D10\": [],")));
        assertRefused(box.compare(), "D10");
    }

    @Test
    void aBaselineAnyoneButRootCanWrite_refusesTheRun() throws Exception {
        box.chmod("664", "etc/temper/drift-baseline.json");
        assertRefused(box.compare(), "writable");
    }

    @Test
    void anAbsentBaseline_refusesTheRun() throws Exception {
        box.mutate(() -> Files.delete(box.root.resolve("etc/temper/drift-baseline.json")));
        assertRefused(box.compare(), "cannot open");
    }

    @Test
    void aBaselineThatIsNotJson_refusesTheRun() throws Exception {
        box.mutate(() -> box.put("etc/temper/drift-baseline.json", "{"));
        assertRefused(box.compare(), "not JSON");
    }

    @Test
    void aBaselineSymlink_refusesTheRun() throws Exception {
        box.mutate(() -> {
            Files.delete(box.root.resolve("etc/temper/drift-baseline.json"));
            Files.createSymbolicLink(box.root.resolve("etc/temper/drift-baseline.json"),
                                     java.nio.file.Path.of("/etc/hostname"));
        });
        assertRefused(box.compare(), "is not a regular file owned by root");
    }

    @Test
    void aPathOrAnyOtherArgument_isRefusedAndPrintsNothing() throws Exception {
        for (var args : List.of(new String[]{"/etc/shadow"},
                                new String[]{"take"},
                                new String[]{"take", "a", "b", "c"},
                                new String[]{"compare"})) {
            assertRefused(box.run(args), "takes no argument");
        }
    }

    @Test
    void aFakeRootWithoutItsMarker_isRefused() throws Exception {
        box.mutate(() -> Files.delete(box.root.resolve(".fake-root")));
        assertRefused(box.compare(), ".fake-root");
    }

    @Test
    void aBaselineIsNotTakenFromAPartialRead_norFromAUidThatBreaksARuleClass() throws Exception {
        box.answer("passwd.tpc", "tpc P 2026-12-01 0 99999 7 -1\n");
        box.subject(DriftFixture.TPC);
        assertRefused(box.run("take", "tpc", DriftFixture.REV), "passwd status P");
        box.answer("passwd.tpc", "tpc L 2026-12-01 0 99999 7 -1\n");
        box.removeTool("pkaction");
        assertRefused(box.run("take", "tpc", DriftFixture.REV), "unread: D6");
    }

    // ---- one grant at a time: each class reads red, and only its class -----------------------------------------
    @Test
    void d1_aGroupInTheDatabase_isRed() throws Exception {
        box.answer("id.temper", "temper docker\n");
        assertOnly(box.compare(), 82, "D1");
    }

    @Test
    void d1_aGroupInTheRunningCredentialsAlone_isRed() throws Exception {
        box.mutate(() -> box.process(100,
                                     DriftFixture.TEMPER,
                                     "2001 998",
                                     "0000000000000000",
                                     "/user.slice/user-2001.slice/user@2001.service/a.service",
                                     "user:[4026531837]"));
        var out = box.compare();

        assertOnly(out, 82, "D1");
        assertThat(out.out()).contains("new: temper:docker");
    }

    @Test
    void d1_readsNoGroupOfAether_theAetherCheckDoes() throws Exception {
        box.answer("id.aether", "aether docker systemd-journal\n");
        assertOnly(box.compare(), 0);
    }

    @Test
    void d2_aSudoLine_ForRootsViewAndForTheUidsOwn_isRed() throws Exception {
        box.answer("sudoU.temper",
                   "User temper may run the following commands on h:\n    (root) NOPASSWD: /usr/local/lib/temper-v2/gate/temper-gate\n    (root) NOPASSWD: /usr/bin/systemctl\n");
        assertOnly(box.compare(), 82, "D2");
        box.answer("sudoU.temper",
                   "User temper may run the following commands on h:\n    (root) NOPASSWD: /usr/local/lib/temper-v2/gate/temper-gate\n");
        box.answer("sudon.2001",
                   "User temper may run the following commands on h:\n    (root) NOPASSWD: /usr/local/lib/temper-v2/gate/temper-gate\n    (ALL) ALL\n");
        assertOnly(box.compare(), 82, "D2");
    }

    @Test
    void d3_aSocketTheUidMayWrite_onTheRunMount_isRed() throws Exception {
        box.mutate(() -> box.socket("run/temper-probe/s"));
        var out = box.compare();

        assertOnly(out, 82, "D3");
        assertThat(out.out()).contains("new: socket /run/temper-probe/s");
    }

    @Test
    void d3_anAbstractListeningName_isRed() throws Exception {
        box.answer("ss-xl",
                   "Netid State Recv-Q Send-Q Local Address:Port Peer Address:Port\nu_str LISTEN 0 10 @/tmp/dbus-abc 222 * 0\nu_str LISTEN 0 10 @/tmp/new 223 * 0\n");
        assertOnly(box.compare(), 82, "D3");
    }

    @Test
    void d4_aWritableCgroupOutsideTheUidsOwnManager_isRed() throws Exception {
        box.chmod("777", "sys/fs/cgroup/temper.slice");
        var out = box.compare();

        assertOnly(out, 82, "D4");
        assertThat(out.out()).contains("cgroup /sys/fs/cgroup/temper.slice");
    }

    @Test
    void d5_aSetuidCopyOnAnotherMount_isRed() throws Exception {
        box.mutate(() -> {
            box.put("usr/local/lib/temper-probe/su", "x");
            box.chmod("4755", "usr/local/lib/temper-probe/su");
        });
        var out = box.compare();

        assertOnly(out, 82, "D5");
        assertThat(Files.readString(box.rootOnly("D5"))).contains("new: /usr/local/lib/temper-probe/su mode=4755");
    }

    @Test
    void d5_aSetgidCopyOnAnotherMount_isRed() throws Exception {
        box.mutate(() -> {
            box.put("usr/local/lib/temper-probe/sg", "x");
            box.chmod("2755", "usr/local/lib/temper-probe/sg");
        });
        var out = box.compare();

        assertOnly(out, 82, "D5");
        assertThat(Files.readString(box.rootOnly("D5"))).contains("new: /usr/local/lib/temper-probe/sg mode=2755");
    }

    @Test
    void d5_aCapKillCopy_isRed() throws Exception {
        box.mutate(() -> box.put("usr/local/lib/temper-probe/kill", "x"));
        box.answer("getcap", box.root + "/usr/local/lib/temper-probe/kill cap_kill=ep\n");
        var out = box.compare();

        assertOnly(out, 82, "D5");
        assertThat(Files.readString(box.rootOnly("D5"))).contains("new: /usr/local/lib/temper-probe/kill mode=0444 caps=cap_kill=ep");
    }

    @Test
    void d5_aChangedModeOfABaselinedFile_isRed() throws Exception {
        box.chmod("6755", "snap/core20/2922/usr/bin/su");
        assertOnly(box.compare(), 82, "D5");
    }

    @Test
    void d5_aSnapRefresh_carryingTheSameSetuidSetAtANewRevision_isGreen_onTheMountSetToo() throws Exception {
        newSnapRevision("core20", "3015", "");
        assertOnly(box.compare(), 0);
    }

    @Test
    void d5_aSnapRevisionWithOneMoreSetuidFile_isRed() throws Exception {
        newSnapRevision("core20", "3015", "usr/bin/newsu");
        var out = box.compare();

        assertOnly(out, 82, "D5");
        assertThat(Files.readString(box.rootOnly("D5"))).contains("new: snap:core20:usr/bin/newsu mode=4755");
    }

    @Test
    void mounts_aNewSnapName_isRed() throws Exception {
        addMount("10 1 7:2 / /snap/other/1 ro - squashfs /dev/loop2 ro");
        box.mutate(() -> box.put("snap/other/1/.keep", ""));
        var out = box.compare();

        assertOnly(out, 82, "MOUNTS");
        assertThat(out.out()).contains("new: mount snap:other: squashfs");
    }

    @Test
    void mounts_aNewMount_aVanishedMount_areRed_aRunUserTmpfsFollowingALoginIsNot() throws Exception {
        addMount("10 1 7:2 / /run/user/2999 rw - tmpfs tmpfs rw");
        assertOnly(box.compare(), 0);
        box.mutate(() -> box.put("mnt/x/.keep", ""));
        addMount("11 1 7:3 / /mnt/x rw - ext4 /dev/sdb1 rw");
        var added = box.compare();

        assertOnly(added, 82, "MOUNTS");
        assertThat(added.out()).contains("new: mount /mnt/x ext4");
        box.mutate(() -> box.mounts(MOUNTS_WITHOUT_USR_LOCAL));
        var gone = box.compare();

        assertOnly(gone, 82, "MOUNTS");
        assertThat(gone.out()).contains("gone: mount /usr/local ext4");
    }

    @Test
    void d6_anActionAuthorizedWithoutAuthentication_theBaselineDoesNotList_isRed() throws Exception {
        box.answer("pk.org.freedesktop.systemd1.manage-units", "0");
        var out = box.compare();

        assertOnly(out, 82, "D6");
        assertThat(out.out()).contains("new: polkit org.freedesktop.systemd1.manage-units");
    }

    @Test
    void d6_anAnswerThatIsNoPolkitAnswer_isUnread() throws Exception {
        box.answer("pk.org.freedesktop.systemd1.manage-units", "127");
        assertThat(verdict(box.compare(), "D6")).isEqualTo("unread");
    }

    @Test
    void d7_aUsablePassword_isRed() throws Exception {
        box.answer("passwd.temper", "temper P 2026-12-01 0 99999 7 -1\n");
        assertOnly(box.compare(), 82, "D7");
    }

    @Test
    void d7_aLingerFlagOffTheStagesValue_isRed() throws Exception {
        box.mutate(() -> box.put("var/lib/systemd/linger/temper", ""));
        var out = box.compare();

        assertOnly(out, 82, "D7");
        assertThat(out.out()).contains("new: linger=yes", "gone: linger=no");
    }

    @Test
    void d7_aSeatSession_isRed_aSessionWithoutASeatIsNot() throws Exception {
        box.answer("sessions", "5 2001 temper seat0 tty1\n");
        assertOnly(box.compare(), 82, "D7");
        box.answer("sessions", "6 2001 temper\n7 2002 aether seat0 tty2\n");
        assertOnly(box.compare(), 0);
    }

    @Test
    void d8_aCapabilityInInitsUserNamespace_isRed() throws Exception {
        box.mutate(() -> box.process(100,
                                     DriftFixture.TEMPER,
                                     "2001",
                                     "0000000000000020",
                                     "/user.slice/user-2001.slice/user@2001.service/a.service",
                                     "user:[4026531837]"));
        var out = box.compare();

        assertOnly(out, 82, "D8");
        assertThat(out.out()).contains("pid 100 CapEff 0000000000000020");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CapPrm", "CapAmb"})
    void d8_aPermittedOrAmbientCapabilityAlone_inInitsUserNamespace_isRed(String set) throws Exception {
        box.mutate(() -> box.processWithCap(100, set));
        var out = box.compare();

        assertOnly(out, 82, "D8");
        assertThat(out.out()).contains("pid 100 " + set + " 0000000000000020");
    }

    @Test
    void d8_aCapabilityInTheProcessesOwnUserNamespace_isListedNeverRed() throws Exception {
        box.mutate(() -> box.process(100,
                                     DriftFixture.TEMPER,
                                     "2001",
                                     "000001ffffffffff",
                                     "/user.slice/user-2001.slice/user@2001.service/a.service",
                                     "user:[4026532999]"));
        var out = box.compare();

        assertOnly(out, 0);
        assertThat(out.out()).contains("note: pid 100: own namespace");
    }

    @Test
    void d9_aWritableComponentOfAGateInput_isRed() throws Exception {
        box.chmod("777", "usr/local/lib/temper-v2/gate");
        var out = box.compare();

        assertOnly(out, 82, "D9");
        assertThat(out.out()).contains("component /usr/local/lib/temper-v2/gate writable by the uid");
    }

    @Test
    void d9_aWritableComponentThroughASymlink_isRed() throws Exception {
        box.mutate(() -> {
            Files.createDirectories(box.root.resolve("srv/real"));
            Files.writeString(box.root.resolve("srv/real/seed-host"), "x");
            Files.delete(box.root.resolve("usr/local/lib/temper-v2/gate/v1-closed"));
            Files.createSymbolicLink(box.root.resolve("usr/local/lib/temper-v2/gate/v1-closed"),
                                     java.nio.file.Path.of("/srv/real/seed-host"));
        });
        box.chmod("777", "srv/real");
        assertOnly(box.compare(), 82, "D9");
    }

    @Test
    void d9_theUnitsFragmentDropInAndExecStart_areEachReadAsTheUid() throws Exception {
        box.mutate(() -> {
            box.put("etc/systemd/system/a.service", "x");
            box.put("etc/systemd/system/a.service.d/o.conf", "x");
            box.put("opt/x/run", "x");
        });
        for (var which : List.of("etc/systemd/system/a.service", "etc/systemd/system/a.service.d/o.conf", "opt/x/run")) {
            box.answer("show",
                       "ExecStart={ path=/opt/x/run ; argv[]=/opt/x/run ; }\nFragmentPath=/etc/systemd/system/a.service\nDropInPaths=/etc/systemd/system/a.service.d/o.conf\n\n");
            box.subject(DriftFixture.TEMPER);
            box.chmodOnlyFor(DriftFixture.TEMPER, "666", which);  // open to temper alone: aether's own check stays green
            var out = box.compare();

            assertOnly(out, 82, "D9");
            assertThat(out.out()).contains("/" + which);
            box.subject(DriftFixture.TEMPER);
        }
    }

    /// C-V2-LAYOUT-A: drift-read sits in `<prefix>/gate/lib` (the repo's ops/v2/gate/lib, mirrored), with its data file and the ledger grammar. A file
    /// there that the uid may write is red: drift-read by its path, any other file by the listing of the lib directory (the data file and the
    /// grammar are also refused by the checked-source reader when group- or other-writable, so a stand-in file is the listing's witness).
    @ParameterizedTest
    @ValueSource(strings = {"drift-read", "a-file-of-the-lib-dir"})
    void d9_aFileOfTheInstalledLibDir_writableByTheUid_isRed(String name) throws Exception {
        var rel = "usr/local/lib/temper-v2/gate/lib/" + name;

        box.mutate(() -> box.put(rel, "#!/bin/sh\n"));
        box.subject(DriftFixture.TEMPER);
        box.chmodOnlyFor(DriftFixture.TEMPER, "666", rel);
        var out = box.compare();

        assertOnly(out, 82, "D9");
        assertThat(out.out()).contains("path /" + rel);
        box.subject(DriftFixture.TEMPER);
    }

    /// C-V2-LAYOUT-B: seed-host's home is `<prefix>/provision/seed-host`, a root program the D9 chain covers like the gate's own.
    @Test
    void d9_theProvisioningSeedHost_writableByTheUid_isRed() throws Exception {
        var rel = "usr/local/lib/temper-v2/provision/seed-host";

        box.subject(DriftFixture.TEMPER);
        box.chmodOnlyFor(DriftFixture.TEMPER, "666", rel);
        var out = box.compare();

        assertOnly(out, 82, "D9");
        assertThat(out.out()).contains("path /" + rel);
        box.subject(DriftFixture.TEMPER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"host-gates.rows", "terms"})
    void d9_anInstalledInputWhoseMd5IsNotTheLedgers_isRefused_83_notRed(String input) throws Exception {
        box.mutate(() -> box.put("etc/temper/" + input, "other\n"));
        assertRefused(box.compare(), "installed input /etc/temper/" + input);
    }

    /// C-134N 3: the ledger is `<UTC> <act> <md5 rows> <md5 terms> <rev> <sha>` and the last line governs (`ledger_form.py` is the one grammar).
    /// The fixture's own ledger is such a line and every other test of this class runs green on it; the older 7- and 8-field layouts and a
    /// torn line are not read as any ledger: the D9 class is unread (83), never green.
    @ParameterizedTest
    @ValueSource(strings = {"2026-12-01T00:00:00Z first-act %1$s %2$s %3$s %4$s deadbeef", "2026-12-01T00:00:00Z first-act %1$s %2$s %3$s %4$s deadbeef extra",
                            "2026-12-01T00:00:00Z first-act %1$s %2$s %4$s", "", "garbage"})
    void d9_aLedgerLastLineThatIsNotTheSixFieldForm_isUnread_83_neverGreen(String shape) throws Exception {
        var line = shape.formatted(DriftFixture.md5("rows\n"), DriftFixture.md5("terms\n"), DriftFixture.md5("map\n"), DriftFixture.REV);

        box.mutate(() -> box.put("etc/temper/ledger", line + "\n"));
        var out = box.compare();

        assertThat(out.rc()).as(out.out() + out.err()).isEqualTo(83);
        assertThat(verdict(out, "D9")).as(out.out()).isEqualTo("unread");
        assertThat(out.out() + out.err()).contains("ledger is not well formed (a line, or the ending newline)");
    }

    /// C-V245-R1 F4: drift-read reads the ledger with the same total reader as the gate: a bad MIDDLE line, the last one well formed, is unread (83).
    @ParameterizedTest
    @ValueSource(strings = {"garbage", "", "2026-12-01T00:00:00Z first-act", "SEVEN"})
    void d9_aLedgerWithABadMiddleLine_isUnread_83_neverGreen(String defect) throws Exception {
        var good = box.ledgerLine(DriftFixture.REV) + "\n";
        var bad = defect.equals("SEVEN") ? good.stripTrailing() + " extra\n" : defect + "\n";

        box.mutate(() -> box.put("etc/temper/ledger", good + bad + good));
        var out = box.compare();

        assertThat(out.rc()).as(out.out() + out.err()).isEqualTo(83);
        assertThat(verdict(out, "D9")).as(out.out()).isEqualTo("unread");
        assertThat(out.out() + out.err()).contains("ledger is not well formed (a line, or the ending newline)");
    }

    /// #307 CTO pick (a): a fresh host's ledger is [provision (the bootstrap's LIB line, md5s of nothing), seed-host, provision]. drift-read reads the LAST line
    /// by the one total reader: the shape reads exactly as the fixture's one-line ledger does, and line 1 describing nothing is never read as the inputs' md5s.
    @Test
    void d9_theFreshLedgerShape_provisionSeedHostProvision_readsAsItsLastLine() throws Exception {
        var baseline = verdict(box.compare(), "D9");
        var last = box.ledgerLine(DriftFixture.REV);
        var bootstrap = "2026-12-01T00:00:00Z provision %s %s %s %s".formatted(DriftFixture.md5(""), DriftFixture.md5(""), DriftFixture.REV, DriftFixture.SHA);

        box.mutate(() -> box.put("etc/temper/ledger", bootstrap + "\n" + last.replace(" first-act ", " seed-host ") + "\n" + last.replace(" first-act ", " provision ") + "\n"));
        var out = box.compare();

        assertThat(baseline).as("<<fresh shape: the fixture's own ledger is read>>").isNotEqualTo("unread").isNotEqualTo("MISSING");
        assertThat(verdict(out, "D9")).as(out.out() + out.err()).isEqualTo(baseline);
        assertThat(out.out() + out.err()).as("<<fresh shape: no ledger finding>>").doesNotContain("ledger is not well formed").doesNotContain("is not the ledger's last line");
    }

    @Test
    void d9_aLedgerWhoseLastLineIsNotNewlineTerminated_isUnread_83_neverGreen() throws Exception {
        box.mutate(() -> box.put("etc/temper/ledger", box.ledgerLine(DriftFixture.REV)));
        var out = box.compare();

        assertThat(out.rc()).as(out.out() + out.err()).isEqualTo(83);
        assertThat(verdict(out, "D9")).as(out.out()).isEqualTo("unread");
    }

    /// The grammar is loaded as the gate loads it: from checked source (root-owned regular file, not group- or other-writable), never imported.
    @Test
    void d9_theLedgerFormSource_writableByGroupOrOther_isRefused() throws Exception {
        box.chmod("664", "usr/local/lib/temper-v2/gate/lib/ledger_form.py");
        assertRefused(box.compare(), "usr/local/lib/temper-v2/gate/lib/ledger_form.py is not a regular file owned by root");
    }

    @Test
    void d9_theLedgerFormSource_absent_isRefused() throws Exception {
        box.mutate(() -> Files.delete(box.root.resolve("usr/local/lib/temper-v2/gate/lib/ledger_form.py")));
        assertRefused(box.compare(), "cannot open");
    }

    @Test
    void d9_aLedgerRevisionOtherThanTheStagesPin_isRefused_83_notRed() throws Exception {
        box.mutate(() -> box.writeLedger("ffffffffffffffffffffffffffffffff"));
        assertRefused(box.compare(), "ledger revision ffffffffffffffffffffffffffffffff");
    }

    @Test
    void d9_aHomeThatTheUidMaySearch_isRed() throws Exception {
        box.homeSearchable(true);
        var out = box.compare();

        assertOnly(out, 82, "D9");
        assertThat(out.out()).contains("/home/aether is searchable by the uid");
    }

    @Test
    void d11_aNewTcpListener_aNewUnixListener_areRed() throws Exception {
        box.answer("ss-tcp",
                   "State Recv-Q Send-Q Local Address:Port Peer Address:Port Process\nLISTEN 0 128 0.0.0.0:22 0.0.0.0:*\nLISTEN 0 128 *:7070 *:*\nLISTEN 0 1 0.0.0.0:9999 0.0.0.0:*\n");
        var tcp = box.compare();

        assertOnly(tcp, 82, "D11");
        assertThat(tcp.out()).contains("new: tcp 0.0.0.0:9999");
        box.answer("ss-tcp",
                   "State Recv-Q Send-Q Local Address:Port Peer Address:Port Process\nLISTEN 0 128 0.0.0.0:22 0.0.0.0:*\nLISTEN 0 128 *:7070 *:*\n");
        box.answer("ss-unix",
                   "Netid State Recv-Q Send-Q Local Address:Port Peer Address:Port Process\nu_str LISTEN 0 4096 /run/systemd/private 111 * 0\nu_str LISTEN 0 1 /run/new.sock 5 * 0\n");
        var unix = box.compare();

        assertOnly(unix, 82, "D11");
        assertThat(Files.readString(box.rootOnly("D11"))).contains("new: unix /run/new.sock");
    }

    @Test
    void d12_aPidOutsideTheListedSlices_isRed_aListedSystemUnitIsNot() throws Exception {
        box.mutate(() -> box.process(100,
                                     DriftFixture.TEMPER,
                                     "2001",
                                     "0000000000000000",
                                     "/system.slice/temperd.service",
                                     "user:[4026531837]"));
        assertOnly(box.compare(), 82, "D12");
        listUnits("unit temperd.service", "unit temper-tunnel@*.service");
        assertOnly(box.compare(), 0);
        box.mutate(() -> box.process(100,
                                     DriftFixture.TEMPER,
                                     "2001",
                                     "0000000000000000",
                                     "/system.slice/temper-tunnel@cloudbb-10.service",
                                     "user:[4026531837]"));
        assertOnly(box.compare(), 0);
        box.mutate(() -> box.process(100,
                                     DriftFixture.TEMPER,
                                     "2001",
                                     "0000000000000000",
                                     "/system.slice/evil.service",
                                     "user:[4026531837]"));
        assertOnly(box.compare(), 82, "D12");
    }

    @Test
    void d12_aPidInTemperSliceOrItsOwnUserSlice_isGreen_aSiblingUidsSliceIsNot() throws Exception {
        box.mutate(() -> box.process(100,
                                     DriftFixture.TEMPER,
                                     "2001",
                                     "0000000000000000",
                                     "/temper.slice/job.scope",
                                     "user:[4026531837]"));
        assertOnly(box.compare(), 0);
        box.mutate(() -> box.process(100,
                                     DriftFixture.TEMPER,
                                     "2001",
                                     "0000000000000000",
                                     "/user.slice/user-20010.slice/x.scope",
                                     "user:[4026531837]"));
        assertOnly(box.compare(), 82, "D12");
    }

    @Test
    void d12_aCrontabOrAnAtJobOfTheUid_isRed() throws Exception {
        box.mutate(() -> box.put("var/spool/cron/crontabs/temper", "* * * * * x\n"));
        assertOnly(box.compare(), 82, "D12");
        box.mutate(() -> Files.delete(box.root.resolve("var/spool/cron/crontabs/temper")));
        box.answer("atq", "7\tFri Dec  4 10:00:00 2026 a temper\n8\tFri Dec  4 11:00:00 2026 a daemon\n");  // a job of ANOTHER uid; aether's own job is AETHER's red (B4 R), pinned in DriftReadReachTest
        var out = box.compare();

        assertOnly(out, 82, "D12");
        assertThat(out.out()).contains("at job 7 of temper").doesNotContain("at job 8");
    }

    // ---- helpers ----------------------------------------------------------------------------------------------
    private static final String MOUNTS_WITHOUT_USR_LOCAL = """
            1 0 8:1 / / rw - ext4 /dev/sda1 rw
            2 1 0:5 / /proc rw - proc proc rw
            3 1 0:6 / /sys rw - sysfs sysfs rw
            4 3 0:7 / /sys/fs/cgroup rw - cgroup2 cgroup2 rw
            5 1 0:8 / /run rw - tmpfs tmpfs rw
            6 5 0:9 / /run/user/2001 rw - tmpfs tmpfs rw
            8 1 7:1 / /snap/core20/2922 ro - squashfs /dev/loop1 ro
            9 1 0:10 / /var/lib/docker/overlay2/x/merged rw - overlay overlay rw
            10 1 7:2 / /run/user/2999 rw - tmpfs tmpfs rw
            11 1 7:3 / /mnt/x rw - ext4 /dev/sdb1 rw
            """;

    private static final String MOUNTS_WITHOUT_LOGINS = """
            1 0 8:1 / / rw - ext4 /dev/sda1 rw
            2 1 0:5 / /proc rw - proc proc rw
            3 1 0:6 / /sys rw - sysfs sysfs rw
            4 3 0:7 / /sys/fs/cgroup rw - cgroup2 cgroup2 rw
            5 1 0:8 / /run rw - tmpfs tmpfs rw
            7 1 8:2 / /usr/local rw - ext4 /dev/sda2 rw
            8 1 7:1 / /snap/core20/2922 ro - squashfs /dev/loop1 ro
            9 1 0:10 / /var/lib/docker/overlay2/x/merged rw - overlay overlay rw
            """;

    private void addMount(String line) throws Exception {
        var current = Files.readString(box.root.resolve("proc/self/mountinfo"));

        box.mutate(() -> box.mounts(current + line + "\n"));
    }

    private void newSnapRevision(String name, String rev, String extraSetuid) throws Exception {
        addMount("10 1 7:2 / /snap/%s/%s ro - squashfs /dev/loop2 ro".formatted(name, rev));
        box.mutate(() -> {
            box.put("snap/%s/%s/usr/bin/su".formatted(name, rev), "su");
            box.chmod("4755", "snap/%s/%s/usr/bin/su".formatted(name, rev));
            if (!extraSetuid.isEmpty()) {
                box.put("snap/%s/%s/%s".formatted(name, rev, extraSetuid), "x");
                box.chmod("4755", "snap/%s/%s/%s".formatted(name, rev, extraSetuid));
            }
        });
    }

    private void listUnits(String... keys) throws Exception {
        var entries = String.join(",",
                                  Arrays.stream(keys)
                                        .map(k -> "{\"key\": \"%s\", \"reason\": \"bigboy\"}".formatted(k))
                                        .toList());

        box.mutate(() -> box.put("etc/temper/drift-baseline.json",
                                 box.baseline().replace("\"classes\": {", "\"classes\": {\"D12\": [" + entries + "],")));
    }

    private void deleteTree(String rel) throws Exception {
        try (var all = Files.walk(box.root.resolve(rel))) {
            for (var p : all.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(p);
            }
        }
    }

    // ---- G4 fix round 1: A6, A10 (drift-read), A12 (above), A14 ----------------------------------------------------
    @Test
    void d5_aRootFindThatCannotEnterADirectory_isUnread83_neverGreen() throws Exception {
        box.mutate(() -> box.put("usr/local/lib/broken/x", "x"));
        box.chmod("000", "usr/local/lib/broken");
        var out = box.compare();

        assertThat(out.rc()).as("rc of\n%s%s", out.out(), out.err()).isEqualTo(83);
        assertThat(verdict(out, "D5")).as(out.out()).isEqualTo("unread");
        assertThat(out.out()).contains("unread-classes: D5");
    }

    @Test
    void theUidsOwnFindRefusals_areCountedNotNamed() throws Exception {
        box.mutate(() -> box.put("usr/local/lib/broken/x", "x"));
        box.chmod("000", "usr/local/lib/broken");
        var out = box.compare();

        // two paths: the fixture's own home/aether and the broken directory, each seen by the find of "/" and of "/usr/local" and counted once
        assertThat(out.out()).contains("note: find as the uid refused 2 path(s)").doesNotContain("usr/local/lib/broken\n");
        assertThat(out.out().lines().filter(l -> l.startsWith("  note:")).toList()).noneMatch(l -> l.contains("usr/local/lib/broken"));
    }

    @Test
    void aBaselineKeyThatIsNotAString_refusesTheRun_notExit1() throws Exception {
        box.mutate(() -> box.put("etc/temper/drift-baseline.json",
                                 box.baseline().replaceFirst("\"key\": \"[^\"]*\"", "\"key\": [\"a\"]")));
        assertRefused(box.compare(), "key");
    }

    @Test
    void aPasswdUidThatIsNotANumber_refusesTheRun_notExit1() throws Exception {
        box.mutate(() -> box.put("etc/passwd",
                                 "root:x:0:0::/root:/bin/sh\ntemper:x:abc:2001::/home/temper:/bin/sh\ntpc:x:2999:2999::/home/tpc:/bin/sh\n"));
        assertRefused(box.compare(), "temper");
    }

    @Test
    void d5_aSetuidFileInADirectoryOnlyRootMaySee_isRed_itsNameNeverOnStdout_aCountAndARootOnlyFileAre() throws Exception {
        box.mutate(() -> {
            box.put("opt/hidden/su", "x");
            box.chmod("4755", "opt/hidden/su");
        });
        var out = box.compare();

        assertOnly(out, 82, "D5");
        assertThat(out.out()).doesNotContain("hidden");
        assertThat(out.out()).contains("red: 1 new, 0 gone name(s) held back; root-only file " + "/run/temper/drift-read.D5");
        assertThat(Files.readString(box.rootOnly("D5"))).contains("new: /opt/hidden/su mode=4755");
        assertThat(Files.getPosixFilePermissions(box.rootOnly("D5"))).containsExactlyInAnyOrder(java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                                                                                                java.nio.file.attribute.PosixFilePermission.OWNER_WRITE);
    }

    @Test
    void d11_aUnixSocketUnderAPrivateDirectory_isRed_itsNameNeverOnStdout() throws Exception {
        box.answer("ss-unix",
                   "Netid State Recv-Q Send-Q Local Address:Port Peer Address:Port Process\nu_str LISTEN 0 4096 /run/systemd/private 111 * 0\nu_str LISTEN 0 1 /home/aether/private/s.sock 333 * 0\n");
        var out = box.compare();

        assertOnly(out, 82, "D11");
        assertThat(out.out()).doesNotContain("/home/aether").doesNotContain("s.sock");
        assertThat(out.out()).contains("red: 1 new, 0 gone name(s) held back; root-only file /run/temper/drift-read.D11");
        assertThat(Files.readString(box.rootOnly("D11"))).contains("new: unix /home/aether/private/s.sock");
    }

    private static long count(String text, String needle) {
        return text.split(Pattern.quote(needle), -1).length - 1;
    }

    private static String verdict(GateScripts.Out out, String cls) {
        return out.out()
                  .lines()
                  .filter(l -> l.startsWith(cls + " "))
                  .map(l -> l.substring(cls.length() + 1))
                  .findFirst()
                  .orElse("MISSING");
    }

    /// Exit code `rc`; the named classes red, every other class green (and each class printed exactly once).
    private static void assertOnly(GateScripts.Out out, int rc, String... red) {
        assertThat(out.rc()).as("rc of\n%s%s", out.out(), out.err()).isEqualTo(rc);
        for (var cls : ALL) {
            assertThat(verdict(out, cls)).as("%s of\n%s",
                                             cls,
                                             out.out())
                      .isEqualTo(List.of(red).contains(cls)
                                 ? "red"
                                 : "green");
        }
    }

    // ---- G4 fix round 1, A1: D4 accepts exactly the manager location the one data file holds (S0 C2(a): temper.slice) ----------------
    @Test
    void d4_aManagerAtTheOldUserSlicePath_isRed() throws Exception {
        box.managersAt("sys/fs/cgroup/user.slice/user-%1$d.slice/user@%1$d.service");
        var out = box.compare();

        assertOnly(out, 82, "D4");
        assertThat(out.out()).contains("cgroup /sys/fs/cgroup/user.slice/user-2001.slice/user@2001.service");
    }

    @Test
    void d4_theC2aManagerWithAWritableBaselineEqualSubtree_isGreen() throws Exception {
        assertThat(Files.exists(box.root.resolve("sys/fs/cgroup/temper.slice/user@2001.service/app.slice/a.service/y"))).isTrue();
        assertOnly(box.compare(), 0);
    }

    @Test
    void d4_theLocationIsTheDataFilesNotTheScripts_anotherLocationInTheFileMovesTheAcceptedSubtree() throws Exception {
        box.mutate(() -> box.put("usr/local/lib/temper-v2/gate/lib/user-manager-cgroup", "/sys/fs/cgroup/other.slice/user@{uid}.service\n"));
        var out = box.compare();

        assertOnly(out, 82, "D4");
        assertThat(out.out()).contains("cgroup /sys/fs/cgroup/temper.slice/user@2001.service");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\n", "/sys/fs/cgroup/temper.slice/user@2001.service\n", "/etc/{uid}\n", "relative/{uid}\n",
                            "/sys/fs/cgroup/{uid}/{uid}\n"})
    void d4_aDataFileThatIsNotALocationOfTheShape_isRefused83(String content) throws Exception {
        box.mutate(() -> box.put("usr/local/lib/temper-v2/gate/lib/user-manager-cgroup", content));
        var out = box.compare();

        assertThat(out.rc()).as(out.out() + out.err()).isEqualTo(83);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void d4_aMissingDataFile_isRefused83() throws Exception {
        box.mutate(() -> Files.delete(box.root.resolve("usr/local/lib/temper-v2/gate/lib/user-manager-cgroup")));
        var out = box.compare();

        assertThat(out.rc()).as(out.out() + out.err()).isEqualTo(83);
        assertThat(out.out()).isEmpty();
    }

    // ---- G4 fix round 1, A4: D2 reads every section of `sudo -l`, Defaults included -------------------------------------------------
    private static String sudoAnswer(String defaults, String runas, String extra) {
        return "Matching Defaults entries for temper on h:\n    %s\n\n".formatted(defaults)
               + (runas.isEmpty()
                  ? ""
                  : "Runas and Command-specific defaults for temper:\n    %s\n\n".formatted(runas))
               + extra
               + "User temper may run the following commands on h:\n    (root) NOPASSWD: /usr/local/lib/temper-v2/gate/temper-gate\n";
    }

    @Test
    void d2_theBaselinedDefaultsAndTheGateLine_areGreen() throws Exception {
        box.answer("sudoU.temper", sudoAnswer("env_reset", "", ""));
        assertOnly(box.compare(), 0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"!env_reset", "env_reset, env_keep+=PYTHONPATH", "env_reset, setenv"})
    void d2_aDefaultsEntryTheBaselineDoesNotHold_isRed(String defaults) throws Exception {
        box.answer("sudoU.temper", sudoAnswer(defaults, "", ""));
        var out = box.compare();

        assertOnly(out, 82, "D2");
        assertThat(out.out()).contains("new: " + defaults);
    }

    @Test
    void d2_aCommandSpecificDefaultsLine_isRed() throws Exception {
        box.answer("sudoU.temper", sudoAnswer("env_reset", "Defaults!/usr/local/lib/temper-v2/gate/temper-gate !env_reset, setenv", ""));
        var out = box.compare();

        assertOnly(out, 82, "D2");
        assertThat(out.out()).contains("new: Defaults!/usr/local/lib/temper-v2/gate/temper-gate !env_reset, setenv");
    }

    @Test
    void d2_aSectionTheScriptDoesNotKnow_isRed_neverSkipped() throws Exception {
        box.answer("sudoU.temper", sudoAnswer("env_reset", "", "Some new section of sudo for temper:\n\n"));
        var out = box.compare();

        assertOnly(out, 82, "D2");
        assertThat(out.out()).contains("new: Some new section of sudo for temper:");
    }

    // ---- G4 fix round 1, A5: D9 reads every system unit type, not services only -------------------------------------------------
    @ParameterizedTest
    @ValueSource(strings = {"socket", "timer", "path"})
    void d9_aUidWritableUnitOfAnotherType_isRed(String type) throws Exception {
        var unit = "etc/systemd/system/ssh." + type;

        box.answer("units",
                   "ssh.service loaded active running OpenBSD Secure Shell server\nssh.%s loaded active waiting other\n".formatted(type));
        box.answer("show",
                   "Id=ssh.service\nExecStart={ path=/usr/bin/docker ; argv[]=/usr/bin/docker ; }\nFragmentPath=/etc/systemd/system/ssh.service\nDropInPaths=\n\nId=ssh.%s\nFragmentPath=/%s\nDropInPaths=\n\n".formatted(type, unit));
        box.mutate(() -> box.put(unit, "x"));
        box.subject(DriftFixture.TEMPER);
        box.chmodOnlyFor(DriftFixture.TEMPER, "666", unit);  // open to temper alone: aether's own check stays green
        var out = box.compare();

        assertOnly(out, 82, "D9");
        assertThat(out.out()).contains("/" + unit);
    }

    // ---- G4 fix round 1, A11: the /run/user exemptions are baseline patterns with a reason; D3 normalises snap revisions ----------------
    @ParameterizedTest
    @ValueSource(strings = {"mount /run/user/<U> tmpfs", "mount /run/user/<U>/doc fuse.portal"})
    void mounts_theBaselineCarriesTheRunUserLoginMountsAsPatterns_eachWithItsReason(String key) throws Exception {
        assertThat(box.baseline()).containsPattern("\"key\": \"%s\",\\s*\"reason\": \"[^\"]*R11-9[^\"]*\"".formatted(Pattern.quote(key)));
    }

    @Test
    void mounts_aLoginsRunUserMounts_atAnyUid_areGreen_withOrWithoutTheLoginPresent() throws Exception {
        box.mutate(() -> box.put("run/user/1234/doc/.keep", ""));
        addMount("10 1 0:11 / /run/user/1234 rw - tmpfs tmpfs rw");
        addMount("11 1 0:12 / /run/user/1234/doc rw - fuse.portal portal rw");
        assertOnly(box.compare(), 0);
        box.mutate(() -> box.mounts(MOUNTS_WITHOUT_LOGINS));
        assertOnly(box.compare(), 0);
    }

    @Test
    void mounts_aRunUserMountOfAnotherFstype_isRed() throws Exception {
        box.mutate(() -> box.put("run/user/1234/.keep", ""));
        addMount("10 1 7:2 / /run/user/1234 rw - ext4 /dev/sdb1 rw");
        var out = box.compare();

        assertOnly(out, 82, "MOUNTS");
        assertThat(out.out()).contains("new: mount /run/user/<U> ext4");
    }

    @Test
    void mounts_withoutTheBaselinesPatterns_aLoginMountIsRed_theExemptionIsNotInTheCode() throws Exception {
        var stripped = box.baseline().replaceAll(",\\s*\\{\\s*\"key\": \"mount /run/user/<U>[^\"]*\",\\s*\"reason\": \"[^\"]*\"\\s*\\}", "");

        assertThat(stripped).isNotEqualTo(box.baseline());
        box.mutate(() -> box.put("etc/temper/drift-baseline.json", stripped));
        var out = box.compare();

        assertOnly(out, 82, "MOUNTS");
        assertThat(out.out()).contains("new: mount /run/user/<U> tmpfs");
    }

    @Test
    void d3_aSocketInASnapRevision_isTheSameKeyAtTheNextRevision() throws Exception {
        box.mutate(() -> box.socket("snap/core20/2922/run/s"));
        box.takeBaseline();
        newSnapRevision("core20", "3015", "");
        box.mutate(() -> box.socket("snap/core20/3015/run/s"));
        assertOnly(box.compare(), 0);
    }

    @Test
    void d3_aSocketInASnapRevision_isRedWhenTheBaselineHoldsNoSuchSocket() throws Exception {
        newSnapRevision("core20", "3015", "");
        box.mutate(() -> box.socket("snap/core20/3015/run/s"));
        var out = box.compare();

        assertOnly(out, 82, "D3");
        assertThat(out.out()).contains("new: socket snap:core20:run/s");
    }

    // ---- G4 fix round 1, item 15: the failed-tool and parse branches the report lists --------------------------------------------------
    @ParameterizedTest
    @ValueSource(strings = {"not a mountinfo line", "1 0 8:1 / - ext4 /dev/sda1 rw", "1 0 8:1 / / rw - "})
    void aMalformedMountinfoLine_isRefused83_naming_it(String line) throws Exception {
        box.mutate(() -> box.mounts(MOUNTS_WITHOUT_LOGINS + line + "\n"));
        var out = box.compare();

        assertRefused(out, "malformed mountinfo line");
    }

    @Test
    void aSymlinkLoopInAGatePath_leavesD9Unread_neverGreen() throws Exception {
        box.mutate(() -> {
            var dir = box.root.resolve("usr/local/lib/temper-v2/gate");

            Files.delete(dir.resolve("v1-closed"));
            Files.createSymbolicLink(dir.resolve("v1-closed"), Path.of("/usr/local/lib/temper-v2/gate/loop"));
            Files.createSymbolicLink(dir.resolve("loop"), Path.of("/usr/local/lib/temper-v2/gate/v1-closed"));
        });
        var out = box.compare();

        assertThat(out.rc()).as("rc of\n%s%s", out.out(), out.err()).isEqualTo(83);
        assertThat(verdict(out, "D9")).as(out.out()).isEqualTo("unread");
        assertThat(out.out()).contains("unread-classes: D9").contains("symlink loop");
    }

    @Test
    void aSubjectWithNoPasswdLine_isRefused83_onCompareAndOnTake() throws Exception {
        assertRefused(box.run("take", "nosuchuser", DriftFixture.REV), "no such user: nosuchuser");
        box.mutate(() -> box.put("etc/passwd", "root:x:0:0::/root:/bin/sh\ntpc:x:2999:2999::/home/tpc:/bin/sh\n"));
        assertRefused(box.compare(), "no such user: temper");
    }

    // ---- C-BB-AETHER-HUMAN (supersedes C-BB-PLAN 5.1's lock), G4 big-bang item 1: ONE aether check, class AETHER; each failure input reads red, and only its class ----------

    private void aetherRed(GateScripts.Out out, String why) {
        assertOnly(out, 82, "AETHER");
        assertThat(out.out()).contains("  red: aether: " + why);
    }

    private void aetherUnread(GateScripts.Out out, String why) {
        assertThat(out.rc()).as(out.out()).isEqualTo(83);
        assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo("unread");
        assertThat(out.out()).contains("  unread: aether: " + why);
    }

    /// The AETHER verdict alone: for arms that plant unit files, whose other classes are not the point.
    private static void aetherOnly(GateScripts.Out out, String verdict, String line) {
        assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo(verdict);
        assertThat(out.out()).contains(line);
    }

    private void aetherSudo(String rule) throws Exception {
        box.answer("sudoU.aether", "User aether may run the following commands on h:\n    " + rule + "\n");
    }

    private void aUnit(String id, String properties) throws Exception {
        box.answer("units", box.log("units") + id + " loaded active running x\n");
        box.answer("show", box.log("show") + "Id=" + id + "\n" + properties + "\n\n");
    }

    @Test
    void aether_withOnlyItsOwnGroup_isGreen_andNamedInTheRun() throws Exception {
        var out = box.compare();

        assertOnly(out, 0);
        assertThat(out.out()).contains("AETHER green");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2002 2001", "2001", "2002 998", "998"})
    void aether_inGroupTemperOrDocker_isRed(String gids) throws Exception {
        box.answer("idn.aether", gids + "\n");
        var out = box.compare();

        aetherRed(out, "holds group ");
        assertThat(out.out()).contains("(path: aether -> group " + (gids.endsWith("2001") ? "temper" : "docker") + ")");
    }

    @Test
    void aether_withAPrimaryGroupOfTemperOrDocker_isRed() throws Exception {
        box.mutate(() -> box.put("etc/passwd", Files.readString(box.root.resolve("etc/passwd")).replace("aether:x:2002:2002", "aether:x:2002:998")));
        box.answer("idn.aether", "998\n");
        aetherRed(box.compare(), "holds group docker (gid 998)");
    }

    @Test
    void aether_inAnotherGroup_isGreen() throws Exception {
        box.answer("idn.aether", "2002 997\n");
        assertOnly(box.compare(), 0);
    }

    @Test
    void aether_withARunningProcessHoldingDocker_isRed() throws Exception {
        box.mutate(() -> box.process(150, 2002, "998", "0000000000000000", "/system.slice/x.service", "user:[4026531837]"));
        aetherRed(box.compare(), "holds group docker (gid 998)");
    }

    @ParameterizedTest
    @ValueSource(strings = {"(ALL) NOPASSWD: ALL", "(ALL : ALL) ALL", "(root) NOPASSWD: /bin/true", "(temper) /bin/true", "(#0) /bin/true",
                            "(#2001) /bin/true", "(%wheel) ALL", "(+ops) ALL", "( : docker) /bin/true", "( : temper) /bin/true",
                            "(aether : #998) /bin/true", "(aether : ALL) /bin/true", "(ALL, !root) /bin/true", "(aether, temper) /bin/true",
                            "(ALL, !root, !temper) /bin/true", "(ALL, !#0, !#2001) /bin/true"})
    void aether_withASudoRunasReachingTemperOrRoot_isRed(String rule) throws Exception {
        aetherSudo(rule);
        var out = box.compare();

        aetherRed(out, "sudo runas (");
        assertThat(out.out()).contains("reaches temper or root");
    }

    @ParameterizedTest
    @ValueSource(strings = {"(aether) NOPASSWD: /bin/true", "(daemon) /bin/true", "(aether : aether) /bin/true", "( : aether) /bin/true"})
    void aether_withASudoRunasNotReaching_isGreen(String rule) throws Exception {
        aetherSudo(rule);
        assertOnly(box.compare(), 0);
    }

    @Test
    void aether_aSudoRuleInALaterSection_isRead() throws Exception {
        box.answer("sudoU.aether",
                   "Matching Defaults entries for aether on h:\n    env_reset\n\nUser aether may run the following commands on h:\n    (aether) /bin/true\n    (ALL) NOPASSWD: ALL\n");
        aetherRed(box.compare(), "sudo runas (ALL)");
    }

    @ParameterizedTest
    @ValueSource(strings = {"fragment", "dropin", "exec"})
    void aether_aUnitFileOwnedByAether_isRed(String which) throws Exception {
        var uid = (Integer) Files.getAttribute(box.base, "unix:uid");

        box.mutate(() -> box.put("etc/systemd/system/o.service", "x"));
        box.mutate(() -> box.put("etc/systemd/system/o.service.d/a.conf", "x"));
        box.mutate(() -> box.put("opt/o/run", "x"));
        var fragment = which.equals("fragment") ? "/etc/systemd/system/o.service" : "/usr/lib/none.service";
        var dropIn = which.equals("dropin") ? "/etc/systemd/system/o.service.d/a.conf" : "";
        var exec = which.equals("exec") ? "/opt/o/run" : "/opt/none/run";  // a path of the box would be aether's too: only the named file may be what turns it red

        aUnit("o.service",
              "User=root\nActiveState=active\nUnitFileState=enabled\nFragmentPath=%s\nDropInPaths=%s\nExecStart={ path=%s ; argv[]=x ; }".formatted(fragment,
                                                                                                                                                      dropIn,
                                                                                                                                                      exec));
        assertOnly(box.compare(), 0);
        box.aetherIsUid(uid);
        var out = box.compare();

        aetherRed(out, "unit o.service: ");
        assertThat(out.out()).contains(" is owned by aether");
    }

    @Test
    void aether_aDanglingLinkOwnedByAether_isRed() throws Exception {
        var uid = (Integer) Files.getAttribute(box.base, "unix:uid");

        box.mutate(() -> {
            Files.createDirectories(box.root.resolve("etc/systemd/system"));
            Files.createSymbolicLink(box.root.resolve("etc/systemd/system/l.service"), Path.of("/nowhere"));
        });
        aUnit("l.service", "User=root\nActiveState=active\nUnitFileState=enabled\nFragmentPath=/etc/systemd/system/l.service");
        assertOnly(box.compare(), 0);
        box.aetherIsUid(uid);
        aetherRed(box.compare(), "unit l.service: /etc/systemd/system/l.service is owned by aether");
    }

    @Test
    void aether_anAbsentAccount_isGreen_andTheClosureStillAsksSudoOfTheOthers() throws Exception {
        box.mutate(() -> {
            box.put("etc/passwd", "root:x:0:0::/root:/bin/sh\ntemper:x:2001:2001::/home/temper:/bin/sh\ntpc:x:2999:2999::/home/tpc:/bin/sh\n");
            box.put("etc/shadow", "root:*:19000:0:99999:7:::\n");
        });
        var out = box.compare();

        assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo("green");
        box.removeTool("sudo");
        var without = box.compare();

        assertThat(verdict(without, "AETHER")).as(without.out()).isEqualTo("unread");
    }

    @Test
    void aether_withAMalformedPasswdLine_isUnread() throws Exception {
        box.mutate(() -> box.put("etc/passwd", Files.readString(box.root.resolve("etc/passwd")).replace("aether:x:2002:2002::/home/aether:/usr/sbin/nologin", "aether:x:2002:2002::/home/aether")));
        aetherUnread(box.compare(), "passwd line of aether is malformed");
    }

    @ParameterizedTest
    @ValueSource(strings = {"aether:x:abc:2002::/home/aether:/usr/sbin/nologin", "aether:x:2002:g::/home/aether:/usr/sbin/nologin"})
    void aether_withANonNumericId_isUnread_neverACrashThatLosesAFinding(String line) throws Exception {
        box.mutate(() -> box.put("etc/passwd", Files.readString(box.root.resolve("etc/passwd")).replace("aether:x:2002:2002::/home/aether:/usr/sbin/nologin", line)));
        aetherUnread(box.compare(), "passwd line of aether is malformed");
    }

    @Test
    void aether_withNoNumericIdAnswer_orAFailedSudo_orAFailedSystemctl_isUnread() throws Exception {
        box.answer("idn.aether", "none\n");
        aetherUnread(box.compare(), "id -G aether failed");
        box.answer("idn.aether", "\n");
        aetherUnread(box.compare(), "id -G aether failed");
        box.tool("id", "echo 2002; exit 1");
        aetherUnread(box.compare(), "id -G aether failed");
        box.answer("idn.aether", "2002\n");
        box.tool("id", "if [ \"$1\" = -G ]; then cat '%1$s'/idn.\"$2\"; else cat '%1$s'/id.\"$2\"; fi".formatted(box.ans));
        box.tool("sudo", "echo boom >&2; exit 1");
        aetherUnread(box.compare(), "sudo -l -U aether failed: boom");
        box.tool("sudo", "echo 'sudo: a password is required' >&2; exit 1");
        aetherUnread(box.compare(), "sudo -l -U aether failed: sudo: a password is required");
        box.tool("sudo", "cat '%s'/sudoU.\"$3\"".formatted(box.ans));
        box.tool("systemctl", "case \"$1\" in list-units) cat '%s'/units;; *) exit 1;; esac".formatted(box.ans));
        aetherUnread(box.compare(), "systemctl show failed");
        box.tool("systemctl", "exit 1");
        aetherUnread(box.compare(), "systemctl list-units failed");
    }

    @Test
    void aether_aRedFindingWins_overAnUnreadSource() throws Exception {
        box.answer("idn.aether", "2002 998\n");
        box.tool("sudo", "echo boom >&2; exit 1");
        var out = box.compare();

        assertThat(out.rc()).isEqualTo(82);
        assertThat(verdict(out, "AETHER")).isEqualTo("red");
        assertThat(out.out()).contains("  unread: aether: sudo -l -U aether failed");
    }

    @Test
    void aether_isNotPartOfTheBaseline_aDockerMemberDoesNotRefuseTheTake() throws Exception {
        box.answer("idn.aether", "2002 998\n");
        box.subject(DriftFixture.TPC);
        var out = box.run("take", "tpc", DriftFixture.REV);

        assertThat(out.rc()).as(out.err()).isZero();
        assertThat(out.out()).doesNotContain("aether").doesNotContain("AETHER");
    }

    @Test
    void aether_inTheGroupOfTempersPrimaryGid_orInGroupTemper_isRed_whenTheyDiffer() throws Exception {
        box.mutate(() -> {
            box.put("etc/passwd", Files.readString(box.root.resolve("etc/passwd")).replace("temper:x:2001:2001", "temper:x:2001:2005"));
            box.put("etc/group", Files.readString(box.root.resolve("etc/group")) + "tprim:x:2005:\n");
        });
        // moving temper's primary gid is itself a D1 change against the baseline: only the AETHER finding is asked for here
        box.answer("idn.aether", "2002 2005\n");
        var primary = box.compare();

        assertThat(verdict(primary, "AETHER")).as(primary.out()).isEqualTo("red");
        assertThat(primary.out()).contains("  red: aether: holds group tprim (gid 2005)");
        box.answer("idn.aether", "2002 2001\n");
        var named = box.compare();

        assertThat(verdict(named, "AETHER")).as(named.out()).isEqualTo("red");
        assertThat(named.out()).contains("  red: aether: holds group temper (gid 2001)");
    }

    @Test
    void aether_withARunningProcessWhoseGidIsDocker_isRed() throws Exception {
        box.mutate(() -> {
            box.process(150, 2002, "", "0000000000000000", "/system.slice/x.service", "user:[4026531837]");
            var status = box.root.resolve("proc/150/status");

            Files.writeString(status, Files.readString(status).replace("Gid:\t2002\t2002\t2002\t2002", "Gid:\t998\t998\t998\t998"));
        });
        aetherRed(box.compare(), "holds group docker (gid 998)");
    }

    @Test
    void aether_aSudoThatAnswersNotAllowedWithANonZeroStatus_isNoRule_anyOtherFailureIsUnread() throws Exception {
        box.tool("sudo", "echo 'User aether is not allowed to run sudo on h.'; exit 1");
        assertThat(verdict(box.compare(), "AETHER")).isEqualTo("green");
    }

    @Test
    void aether_asksSystemctlForEveryPropertyItReads() throws Exception {
        box.resetLogs();
        box.compare();
        var shows = box.log("systemctl.log").lines().filter(l -> l.startsWith("show ") && l.contains("-p Id ")).toList();

        assertThat(shows).hasSize(1);
        for (var property : List.of("Id", "User", "ActiveState", "UnitFileState", "FragmentPath", "DropInPaths", "ExecStart")) {
            assertThat(shows.get(0)).contains("-p " + property + " ");
        }
    }

    @Test
    void aether_aLinkToAFileOfAetherThatTheLinkDoesNotOwn_isRed() throws Exception {
        box.mutate(() -> {
            Files.createDirectories(box.root.resolve("etc/systemd/system"));
            Files.createSymbolicLink(box.root.resolve("etc/systemd/system/k.service"), Path.of("/usr/bin/env"));
        });
        aUnit("k.service", "User=root\nActiveState=active\nUnitFileState=enabled\nFragmentPath=/etc/systemd/system/k.service");
        aetherOnly(box.compare(), "green", "AETHER green");
        box.aetherIsUid((Integer) Files.getAttribute(box.base, "unix:uid"));  // uid 0 would make aether the same principal as root (B4 R: identity by uid)
        aetherOnly(box.compare(), "red", "  red: aether: unit k.service: /etc/systemd/system/k.service is owned by aether");
    }

    // ---- the part-1 survivors of the G4 mutation sweep: the reads that must tell absent from unreadable -----------------------------------
    @Test
    void anUnreadableDirectoryOnAPath_isUnread_neverAbsent() throws Exception {
        box.chmod("000", "var/lib/systemd/linger");
        var out = box.compare();

        assertThat(verdict(out, "D7")).as(out.out()).isEqualTo("unread");
        assertThat(out.out()).contains("unread: cannot tell whether /var/lib/systemd/linger/temper exists");
        assertThat(verdict(out, "AETHER")).as("aether's linger is no lock target (C-BB-AETHER-HUMAN): the class reads no linger file").isEqualTo("green");
    }

    @Test
    void aFileWhereADirectoryIsExpected_isAbsent_notUnreadable() throws Exception {
        box.mutate(() -> {
            Files.delete(box.root.resolve("var/lib/systemd/linger/.keep"));
            Files.delete(box.root.resolve("var/lib/systemd/linger"));
            box.put("var/lib/systemd/linger", "");
        });
        var out = box.compare();

        assertThat(verdict(out, "D7")).as(out.out()).isEqualTo("green");
        assertThat(verdict(out, "AETHER")).isEqualTo("green");
    }

    @Test
    void anUnreadableRequiredFile_isUnread_namingTheRead() throws Exception {
        box.chmod("000", "etc/group");
        var out = box.compare();

        assertThat(verdict(out, "D1")).as(out.out()).isEqualTo("unread");
        assertThat(out.out()).contains("unread: cannot read /etc/group: ");
    }

    @Test
    void anUnreadableCgroupFile_leavesD12Unread_aVanishedOneDoesNot() throws Exception {
        box.chmod("000", "proc/100/cgroup");
        var out = box.compare();

        assertThat(verdict(out, "D12")).as(out.out()).isEqualTo("unread");
        assertThat(out.out()).contains("unread: cannot read /proc/100/cgroup: ");
    }

    @Test
    void aShortPasswdLineOfTheSubject_isTheFirstLineOfItsName_soTheRunIsRefused_notSkipped() throws Exception {
        box.mutate(() -> box.put("etc/passwd", "temper:x\n" + Files.readString(box.root.resolve("etc/passwd"))));
        assertRefused(box.compare(), "not an account line");
    }

    @Test
    void atqAbsent_isTolerated_whenNoAtSpoolDirectoryIs_aFileIsNoDirectory() throws Exception {
        box.removeTool("atq");
        box.mutate(() -> {
            Files.delete(box.root.resolve("var/spool/cron/atjobs/.keep"));
            Files.delete(box.root.resolve("var/spool/cron/atjobs"));
            box.put("var/spool/cron/atjobs", "");
        });
        var out = box.compare();

        assertThat(verdict(out, "D12")).as(out.out()).isEqualTo("green");
    }

    @Test
    void atqAbsent_isUnread_whenTheAtSpoolCannotBeTold() throws Exception {
        box.removeTool("atq");
        box.mutate(() -> {
            Files.delete(box.root.resolve("var/spool/cron/atjobs/.keep"));
            Files.delete(box.root.resolve("var/spool/cron/atjobs"));
            Files.createDirectories(box.root.resolve("var/spool/locked/sub"));
            Files.createSymbolicLink(box.root.resolve("var/spool/at"), Path.of("locked/sub"));
        });
        box.chmod("000", "var/spool/locked");
        var out = box.compare();

        assertThat(verdict(out, "D12")).as(out.out()).isEqualTo("unread");
        assertThat(out.out()).contains("cannot tell whether /var/spool/at is a directory");
    }

    @Test
    void aToolThatIsNotExecutable_orNotAFile_isSkipped_inTheNextToolDirectory() throws Exception {
        var first = Files.createDirectories(box.base.resolve("bin-first"));

        Files.writeString(first.resolve("id"), "#!/bin/sh\nexit 1\n");
        Files.createDirectories(first.resolve("sudo"));
        Files.setPosixFilePermissions(first.resolve("id"), java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"));
        box.binFirst(first);
        assertOnly(box.compare(), 0);
    }

    @Test
    void aToolDirectoryThatCannotBeRead_isUnread_notSkipped() throws Exception {
        var first = Files.createDirectories(box.base.resolve("bin-first"));

        box.binFirst(first);
        Files.setPosixFilePermissions(first, java.nio.file.attribute.PosixFilePermissions.fromString("---------"));
        try {
            var out = box.compare();

            assertThat(verdict(out, "D1")).as(out.out()).isEqualTo("unread");
            assertThat(out.out()).contains("unread: tool id unreadable");
        } finally {
            Files.setPosixFilePermissions(first, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
        }
    }

    private static void assertRefused(GateScripts.Out out, String why) {
        assertThat(out.rc()).isEqualTo(83);
        assertThat(out.out()).isEmpty();
        assertThat(out.err()).contains("refused").contains(why);
    }
}
