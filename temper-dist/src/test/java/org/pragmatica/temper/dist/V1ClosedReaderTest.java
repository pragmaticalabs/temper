package org.pragmatica.temper.dist;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.opentest4j.TestAbortedException;

import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// `ops/bb/v1-closed.sh` (design §13.2.3, temper v2 S0A) in a box: one arm per fact, each makes ONE fact false and names the line
/// that must then read not closed; the gate lines of every other key stay closed (an arm that moves a second line is a finding).
/// `v1_closed(h)` is the exact set of closed lines, so each arm compares the whole non-census listing, not a substring. The census
/// arms leave every gate line closed. The account `aether` has a per-box uid ([V1Box#uidBase]). Run on a build host (a box needs a
/// docker daemon); the V11 arms on cloudbb-10 itself are the owner's, this is their container form (frozen/design-v2-r13j/stages/S0A.md, `V1ClosedCheck`).
class V1ClosedReaderTest {
    private static final String HERE = "/opt/v1";
    private static final String HOME = "/home/aether";
    private static final String Q = HOME + "/work/queue";
    private static final String J = HOME + "/.temper/jobs";
    private static final String READER = HERE + "/v1-closed.sh";
    private static final String MARKER = "/etc/temper/v1-closed";
    // the design rows' md5 (frozen/design-v2-r13j/MD5SUMS): the shipped copies are byte copies
    private static final String IDENTITY_READ_MD5 = "2bd5ca8718ae4de8a081d0ca7f57d484";
    private static final String IDENTITY_CHECK_MD5 = "b1c923d2c8ffe19f0a16b7ca5a5d26c0";
    private static final List<String> DRAIN_CLOSED = List.of("lock closed", "drain.queue empty", "drain.units empty");
    private static final List<String> CLOSED_CLOSED = List.of("marker closed", "identity closed");

    private static V1Box box;
    private static String unmet;
    private static String uid;

    @BeforeAll
    static void startTheBox() throws Exception {
        unmet = V1Box.unmet();

        if (unmet != null) {
            return;
        }

        box = V1Box.start();
        uid = Integer.toString(box.uidBase);
        box.sh("mkdir -p " + HERE + " && chmod 755 " + HERE);
        // C-L2's owner cost, as the close's own arms do: root's and the admin groups' (ALL) runas narrowed to root, else `sudo -l -U` reaches aether
        box.sh("sed -i -E '/^(root|%sudo|%admin)[[:space:]]/ s/=\\(ALL(:ALL)?\\)/=(root:ALL)/' /etc/sudoers");
        box.put(BbFixtures.OPS_BB.resolve("v1-closed.sh"), READER, "755");
        box.put(BbFixtures.OPS_BB.resolve("identity-read.sh"), HERE + "/identity-read.sh", "755");
        box.put(BbFixtures.OPS_BB.resolve("identity-check.py"), HERE + "/identity-check.py", "644");
    }

    @AfterAll
    static void removeTheBox() {
        if (box != null) {
            box.close();
        }
    }

    @BeforeEach
    void freshFixture() throws Exception {
        if (BbFixtures.buildHost()) {
            assertThat(unmet).as("a bb build host must run the v1-closed box (no skip on a build host)").isNull();
        }

        assumeTrue(unmet == null, unmet);
        var r = box.sh(reset());

        assertThat(r.rc()).as("fixture reset: " + r.stderr()).isZero();

        var foreign = box.foreignHolders();

        assumeTrue(foreign.isEmpty(), "setup error, not a verdict: a process outside the box holds a uid of its block: " + foreign);
    }

    /// RESET with its kill confined to the box's mount namespace ([V1Box#killOwn]).
    private static String reset() {
        return RESET.replace("@KILL@", V1Box.killOwn(uid)).replace("@U@", uid);
    }

    /// The state both modes read closed: the drained and locked queue, units each with a marker and an rc or neither, the closed
    /// identity and the marker. Idempotent: each test begins by it.
    private static final String RESET = """
        export PATH=/usr/sbin:/usr/bin:/sbin:/bin
        @KILL@
        [ -e /usr/bin/systemctl.real ] && mv -f /usr/bin/systemctl.real /usr/bin/systemctl
        [ -e /usr/bin/python3.real ] && mv -f /usr/bin/python3.real /usr/bin/python3
        [ -e /usr/bin/id.real ] && mv -f /usr/bin/id.real /usr/bin/id
        [ -e /usr/bin/stat.real ] && mv -f /usr/bin/stat.real /usr/bin/stat
        rm -f /usr/bin/docker /var/run/docker.sock /etc/temper/standing /etc/systemd/system/v1plant.service /var/lib/systemd/linger/aether
        rm -rf /run/user/@U@ /tmp/stub-docker-state
        getent passwd aether >/dev/null || useradd -u @U@ -m -s /usr/sbin/nologin aether
        usermod -d /home/aether -s /usr/sbin/nologin -e 1 -L aether
        crontab -u aether -r 2>/dev/null
        rm -rf /home/aether/.ssh /home/aether/work /home/aether/.temper
        Q=/home/aether/work/queue; J=/home/aether/.temper/jobs
        mkdir -p $Q/waiting $Q/running $J/done $J/fresh
        touch $Q/CLOSED-V2 $J/done/marker $J/done/rc $J/fresh/rc
        printf 'waiting 755\\nrunning 755\\n' > $Q/CLOSED-V2.modes
        chown -R aether /home/aether
        chmod a-w $Q/waiting $Q/running
        mkdir -p /etc/temper; chown root:root /etc/temper; chmod 755 /etc/temper
        rm -f /etc/temper/v1-closed; touch /etc/temper/v1-closed; chown root:root /etc/temper/v1-closed; chmod 644 /etc/temper/v1-closed
        """;

    private List<String> read(String mode) throws Exception {
        var r = box.sh(READER + " " + mode);

        assertThat(r.rc()).as("reader " + mode + " rc; stderr: " + r.stderr()).isZero();
        return r.stdout().lines().toList();
    }

    private static List<String> gate(List<String> lines) {
        return lines.stream().filter(l -> !l.startsWith("census")).toList();
    }

    private List<String> drain() throws Exception {
        return gate(read("drain"));
    }

    private List<String> closed() throws Exception {
        return gate(read("closed"));
    }

    private void sh(String script) throws Exception {
        var r = box.sh("export PATH=/usr/sbin:/usr/bin:/sbin:/bin; Q=" + Q + "; J=" + J + "; U=" + uid + "\n" + script);

        assertThat(r.rc()).as("arm setup: " + script + " -> " + r.stderr()).isZero();
    }

    /// Awaits of state, not of time (F-1, F-2, F-3): the `sleep` of the uid is running (its exec done), and a zombie of the uid exists.
    private static final String AWAIT_SLEEP = "w() { pgrep -u $U -x sleep >/dev/null; }; for i in $(seq 1 100); do w && break; sleep 0.1; done; w";
    private static final String AWAIT_ZOMBIE = "z() { for p in $(pgrep -u $U); do grep -q '^State:[[:space:]]*Z' /proc/$p/status 2>/dev/null && return 0; done; return 1; }; "
                                               + "for i in $(seq 1 100); do z && break; sleep 0.1; done; z";

    /// Awaits a process named `comm` holding the uid by any of its four ids.
    private static String awaitProcessOfUid(String comm) {
        return "w() { for s in /proc/[0-9]*/status; do awk -v u=" + uid + " '/^Name:/{n=$2} /^Uid:/{for(i=2;i<=5;i++) if($i==u) m=1} END{exit !(m && n==\"" + comm + "\")}' $s 2>/dev/null && return 0; done; return 1; }; "
               + "for i in $(seq 1 100); do w && break; sleep 0.1; done; w";
    }

    private String uidSleep(String command) {
        return "setpriv --reuid=" + uid + " --regid=" + uid + " --clear-groups " + command;
    }

    // ---- the helpers are the design's rows -------------------------------------------------------------------------------------

    @Test
    void theIdentityHelpersAreTheDesignRowsByteForByte() throws Exception {
        assertThat(BbFixtures.md5(BbFixtures.OPS_BB.resolve("identity-read.sh"))).isEqualTo(IDENTITY_READ_MD5);
        assertThat(BbFixtures.md5(BbFixtures.OPS_BB.resolve("identity-check.py"))).isEqualTo(IDENTITY_CHECK_MD5);
    }

    // ---- drain mode: lock, drain.queue, drain.units ----------------------------------------------------------------------------

    @Test
    void drain_aDrainedLockedHostReadsTheThreeClosedLines() throws Exception {
        assertThat(drain()).isEqualTo(DRAIN_CLOSED);
    }

    @Test
    void drain_lock_aWriteBitOnWaitingReadsLockWritable() throws Exception {
        sh("chmod u+w $Q/waiting");

        assertThat(drain()).containsExactly("lock writable " + Q + "/waiting", "drain.queue empty", "drain.units empty");
    }

    @Test
    void drain_lock_aWriteBitOnRunningAloneIsEnough() throws Exception {
        sh("chmod u+w $Q/running");

        assertThat(drain()).containsExactly("lock writable " + Q + "/running", "drain.queue empty", "drain.units empty");
    }

    @Test
    void drain_lock_aHandDeletedClosedV2MarkerReadsLockAbsent() throws Exception {
        sh("rm $Q/CLOSED-V2");

        assertThat(drain()).containsExactly("lock absent " + Q + "/CLOSED-V2", "drain.queue empty", "drain.units empty");
    }

    @Test
    void drain_lock_aMissingModeRecordReadsLockAbsent() throws Exception {
        sh("rm $Q/CLOSED-V2.modes");

        assertThat(drain()).containsExactly("lock absent " + Q + "/CLOSED-V2.modes", "drain.queue empty", "drain.units empty");
    }

    @Test
    void drain_lock_aMissingRunningDirectoryReadsLockAbsentAndTheQueueUnreadable() throws Exception {
        sh("rm -rf $Q/running");

        assertThat(drain()).containsExactly("lock absent " + Q + "/running", "unreadable " + Q + "/running", "drain.units empty");
    }

    @Test
    void drain_queue_aWaitingDirectoryThatIsNotADirectoryReadsUnreadable() throws Exception {
        sh("rm -rf $Q/waiting; touch $Q/waiting");

        assertThat(drain()).containsExactly("lock absent " + Q + "/waiting", "unreadable " + Q + "/waiting", "drain.units empty");
    }

    /// A walk error is never a shorter listing: `find` cannot open `waiting` (root-owned, mode 000, the reader's root without the two DAC
    /// capabilities, so the opendir fails as an I/O or access error would), the directory is not named empty and the gate is not closed.
    @Test
    void drain_queue_aDirectoryTheWalkCannotOpenReadsUnreadable_neverEmpty() throws Exception {
        // the home is 750 aether on the box: without the DAC capabilities root is "other" there and could not reach the queue at all
        sh("chmod 755 " + HOME + "; chown root:root $Q/waiting; chmod 000 $Q/waiting");
        var r = box.sh("setpriv --bounding-set=-dac_override,-dac_read_search " + READER + " drain");

        assertThat(r.rc()).as(r.stderr()).isZero();
        assertThat(gate(r.stdout().lines().toList())).containsExactly("lock closed", "unreadable " + Q + "/waiting", "drain.units empty");
    }

    @Test
    void drain_queue_aTicketFileInRunningReadsEntry_andTheLockStaysClosed() throws Exception {
        sh("touch $Q/running/probe");

        assertThat(drain()).containsExactly("lock closed", "drain.queue entry " + Q + "/running/probe", "drain.units empty");
    }

    @Test
    void drain_queue_aTicketFileInWaitingReadsEntry() throws Exception {
        sh("touch $Q/waiting/probe");

        assertThat(drain()).containsExactly("lock closed", "drain.queue entry " + Q + "/waiting/probe", "drain.units empty");
    }

    @Test
    void drain_queue_anEntryNameWithANewlineCannotForgeALine() throws Exception {
        sh("touch \"$Q/running/x\"$'\\n'\"lock closed\"");

        assertThat(drain()).containsExactly("lock closed", "drain.queue entry " + Q + "/running/x lock closed", "drain.units empty");
    }

    /// FINDING N13: frozen/design-v2-r13j/stages/S0A.md's N13 arm expects `unreadable .../probe-d` for a root:root 0000 file. The reader runs as root, to whom the
    /// file is readable, so it reads an entry (gate false all the same); `unreadable` is the reader's line for a queue directory it
    /// cannot walk (the two tests above).
    @Test
    void drain_queue_aRootOwnedZeroModeFileReadsEntry_gateFalse() throws Exception {
        sh("touch $Q/running/probe-d; chown root:root $Q/running/probe-d; chmod 0000 $Q/running/probe-d");

        assertThat(drain()).containsExactly("lock closed", "drain.queue entry " + Q + "/running/probe-d", "drain.units empty");
    }

    @Test
    void drain_units_aUnitWithAMarkerAndNoRcReadsOpen_aUnitWithAnRcAndNoMarkerDoesNot() throws Exception {
        sh("mkdir -p $J/a $J/b; touch $J/a/marker $J/b/rc");

        assertThat(drain()).containsExactly("lock closed", "drain.queue empty", "drain.units open " + J + "/a");
    }

    /// vc-units-notdir: a stray non-directory entry in the jobs directory is no unit (`continue`), never a unit whose `marker` cannot be
    /// stated: `stat stray/marker` is ENOTDIR (UNREAD), so a walk that does not skip it prints `unreadable <stray>/marker`.
    @Test
    void drain_units_aRegularFileInTheJobsDirectoryIsNotAUnit_neverUnreadable() throws Exception {
        sh("touch $J/stray");

        assertThat(drain()).containsExactly("lock closed", "drain.queue empty", "drain.units empty");
    }

    @Test
    void drain_units_aMissingJobsDirectoryFailsClosedAsUnreadable() throws Exception {
        sh("rm -rf " + HOME + "/.temper");

        assertThat(drain()).containsExactly("lock closed", "drain.queue empty", "unreadable " + J);
    }

    /// A walk error is never a shorter listing: `find` cannot open the jobs directory (root-owned, mode 000, the reader's root without
    /// the two DAC capabilities), so the units are not named empty. The home is opened to other: without the capabilities root is "other" there.
    @Test
    void drain_units_aJobsDirectoryTheWalkCannotOpenReadsUnreadable_neverEmpty() throws Exception {
        sh("chmod 755 " + HOME + " " + HOME + "/.temper; chown root:root $J; chmod 000 $J");
        var r = box.sh("setpriv --bounding-set=-dac_override,-dac_read_search " + READER + " drain");

        assertThat(r.rc()).as(r.stderr()).isZero();
        assertThat(gate(r.stdout().lines().toList())).containsExactly("lock closed", "drain.queue empty", "unreadable " + J);
    }

    /// P7 (vs0ab M-1): a unit directory the reader cannot search (aether's, mode 700, the reader's root without the two DAC capabilities)
    /// holds a `marker` and no `rc`. "Cannot see" is not "no marker": the unit is `unreadable`, never `drain.units empty`.
    @Test
    void drain_units_aUnitDirectoryTheReaderCannotSearchReadsUnreadable_neverEmpty() throws Exception {
        sh("chmod 755 " + HOME + " " + HOME + "/.temper; mkdir $J/u1; touch $J/u1/marker; chown aether $J/u1 $J/u1/marker; chmod 700 $J/u1");
        var r = box.sh("setpriv --bounding-set=-dac_override,-dac_read_search " + READER + " drain");

        assertThat(r.rc()).as(r.stderr()).isZero();
        assertThat(gate(r.stdout().lines().toList())).containsExactly("lock closed", "drain.queue empty", "unreadable " + J + "/u1/marker");
    }

    /// M-1, the same class by an input that needs no capability: a path whose stat fails with ELOOP (a symlink to itself) cannot be seen, and
    /// "cannot see" is `unreadable`, never absent and never "not a directory". One arm per three-way site.
    @Test
    void drain_lock_aMarkerFileThatCannotBeStatedReadsUnreadable_neverAbsent() throws Exception {
        sh("rm $Q/CLOSED-V2; ln -s CLOSED-V2 $Q/CLOSED-V2");

        assertThat(drain()).containsExactly("unreadable " + Q + "/CLOSED-V2", "drain.queue empty", "drain.units empty");
    }

    @Test
    void drain_lock_aQueueDirectoryThatCannotBeStatedReadsUnreadable_neverAbsent() throws Exception {
        sh("rm -rf $Q/running; ln -s running $Q/running");

        assertThat(drain()).containsExactly("unreadable " + Q + "/running", "unreadable " + Q + "/running", "drain.units empty");
    }

    @Test
    void drain_units_anEntryThatCannotBeStatedReadsUnreadable_neverSkipped() throws Exception {
        sh("ln -s loop $J/loop");

        assertThat(drain()).containsExactly("lock closed", "drain.queue empty", "unreadable " + J + "/loop");
    }

    @Test
    void drain_units_aMarkerThatCannotBeStatedReadsUnreadable_neverNoMarker() throws Exception {
        sh("mkdir $J/u2; ln -s marker $J/u2/marker");

        assertThat(drain()).containsExactly("lock closed", "drain.queue empty", "unreadable " + J + "/u2/marker");
    }

    @Test
    void drain_units_anRcThatCannotBeStatedReadsUnreadable_neverNoRc() throws Exception {
        sh("mkdir $J/u3; touch $J/u3/marker; ln -s rc $J/u3/rc");

        assertThat(drain()).containsExactly("lock closed", "drain.queue empty", "unreadable " + J + "/u3/rc");
    }

    @Test
    void closed_standing_aStandingFileThatCannotBeStatedReadsUnreadable_neverNoneKept() throws Exception {
        sh("ln -s standing /etc/temper/standing");

        assertThat(closed()).containsExactly("marker closed", "unreadable /etc/temper/standing", "identity closed");
    }

    @Test
    void census_aUserRuntimeDirThatCannotBeStatedReadsUnreadable_neverNoUserManager() throws Exception {
        sh("mkdir -p /run/user; ln -s $U /run/user/$U");

        assertThat(drain()).containsExactly("lock closed", "drain.queue empty", "drain.units empty", "unreadable /run/user/" + uid);
    }

    /// S0A r2 item 3 (:143, the three-way /proc walk): a pid whose `status` cannot be stated for a reason other than ENOENT (here a symlink loop)
    /// is `census-unreadable`, never "the process is gone".
    @Test
    void census_aProcStatusThatCannotBeStatedReadsCensusUnreadable_neverGone() throws Exception {
        var lines = overProc("1", "mkdir /proc/41 && ln -s status /proc/41/status; ");

        assertThat(gate(lines)).isEqualTo(DRAIN_CLOSED);
        assertThat(lines).contains("census-unreadable 41");
    }

    /// S0A r2 item 3 (:145): a status with no Uid line whose pid directory cannot be stated (not ENOENT) is unreadable; whose directory is
    /// proven absent (ENOENT: the process exited) is gone, listed nowhere.
    @Test
    void census_aStatusWithNoUidLineAndADirectoryThatCannotBeStatedReadsCensusUnreadable_aVanishedOneIsGone() throws Exception {
        statSays(42, "Permission denied");
        var lines = overProc("1", "for p in 42 43; do mkdir /proc/$p && echo Name:x > /proc/$p/status; done; ");

        assertThat(lines).contains("census-unreadable 42");
        assertThat(lines).contains("census-unreadable 43");
        statSays(43, "No such file or directory");
        var gone = overProc("1", "for p in 42 43; do mkdir /proc/$p && echo Name:x > /proc/$p/status; done; ");

        assertThat(gone).doesNotContain("census-unreadable 43");
    }

    /// S0A r2 item 3 (:152): a process of the uid whose exe/stat cannot be read, its pid directory unstatable (not ENOENT), is unreadable; a
    /// vanished one (ENOENT) is gone.
    @Test
    void census_aProcessOfTheUidWhoseDirectoryCannotBeStatedReadsCensusUnreadable_aVanishedOneIsGone() throws Exception {
        var mine = "for p in 44 45; do mkdir /proc/$p && printf \"Uid:\\t" + uid + "\\t" + uid + "\\t" + uid + "\\t" + uid + "\\n\" > /proc/$p/status; done; ";

        statSays(44, "Permission denied");
        assertThat(overProc("1", mine)).contains("census-unreadable 44");
        statSays(45, "No such file or directory");
        assertThat(overProc("1", mine)).doesNotContain("census-unreadable 45");
    }

    /// S0A r2 item 3 (:140): a boot_id that cannot be read is a census read that cannot be made, never an empty boot in every identity.
    @Test
    void census_aBootIdThatCannotBeReadReadsUnreadable_neverAnEmptyBoot() throws Exception {
        var lines = overProc("1", "rm /proc/sys/kernel/random/boot_id; ");

        assertThat(gate(lines)).isEqualTo(List.of("lock closed", "drain.queue empty", "drain.units empty", "unreadable /proc/sys/kernel/random/boot_id"));
    }

    /// S0A r2 item 3 (:161-162, vs0ad L1): a user runtime dir that is there and no systemctl on the pinned PATH is a read that cannot be made,
    /// never "no user units" (the docker-socket-without-CLI case again).
    @Test
    void census_aUserRuntimeDirAndNoSystemctlReadsUnreadable_neverNoUserUnits() throws Exception {
        sh("mkdir -p /run/user/$U; mv /usr/bin/systemctl /usr/bin/systemctl.real");

        assertThat(drain()).containsExactly("lock closed", "drain.queue empty", "drain.units empty", "unreadable systemctl /run/user/" + uid);
        assertThat(closed()).containsExactly("marker closed", "identity closed", "unreadable systemctl /run/user/" + uid);
    }

    /// The same site's third arm: a user runtime path that is not a directory (and not absent) is unreadable, not "no user manager".
    @Test
    void census_aUserRuntimePathThatIsNotADirectoryReadsUnreadable_neverNoUserManager() throws Exception {
        sh("mkdir -p /run/user; touch /run/user/$U");

        assertThat(drain()).containsExactly("lock closed", "drain.queue empty", "drain.units empty", "unreadable /run/user/" + uid);
    }

    @Test
    void census_aDockerSocketPathThatIsNotASocketReadsUnreadable_neverNoDaemon() throws Exception {
        sh("touch /var/run/docker.sock");

        assertThat(drain()).containsExactly("lock closed", "drain.queue empty", "drain.units empty", "unreadable /var/run/docker.sock");
    }

    /// vc-skipu: a walk that skips its last entry. A jobs directory with ONE open unit, and one with five open units (whichever the walk
    /// puts last), must list every open unit.
    @Test
    void drain_units_aSingleOpenUnitIsListed_neverEmpty() throws Exception {
        sh("rm -rf $J/*; mkdir $J/only; touch $J/only/marker");

        assertThat(drain()).containsExactly("lock closed", "drain.queue empty", "drain.units open " + J + "/only");
    }

    @Test
    void drain_units_everyOpenUnitIsListed_theLastOfTheWalkToo() throws Exception {
        sh("rm -rf $J/*; for n in 1 2 3 4 5; do mkdir $J/u$n; touch $J/u$n/marker; done");

        assertThat(drain()).containsExactlyInAnyOrder("lock closed", "drain.queue empty", "drain.units open " + J + "/u1", "drain.units open " + J + "/u2",
                                                      "drain.units open " + J + "/u3", "drain.units open " + J + "/u4", "drain.units open " + J + "/u5");
    }

    /// JobGc.java:41-45: a unit directory is open only with a `marker` and no `rc`; one with neither (just created) is not.
    @Test
    void drain_units_aUnitDirectoryWithNeitherMarkerNorRcIsNotOpen() throws Exception {
        sh("mkdir $J/bare");

        assertThat(drain()).isEqualTo(DRAIN_CLOSED);
    }

    // ---- closed mode: marker, identity -----------------------------------------------------------------------------------------

    @Test
    void closed_aClosedHostReadsTheTwoClosedLines() throws Exception {
        assertThat(closed()).isEqualTo(CLOSED_CLOSED);
    }

    @Test
    void closed_marker_chownedToAetherReadsMarkerOwner() throws Exception {
        sh("chown aether " + MARKER);

        assertThat(closed()).containsExactly("marker owner=aether " + MARKER, "identity closed");
    }

    @Test
    void closed_marker_aWrongGroupReadsMarkerGroup() throws Exception {
        sh("chgrp aether " + MARKER);

        assertThat(closed()).containsExactly("marker group=aether " + MARKER, "identity closed");
    }

    @Test
    void closed_marker_aWrongModeReadsMarkerMode() throws Exception {
        sh("chmod 664 " + MARKER);

        assertThat(closed()).containsExactly("marker mode=664 " + MARKER, "identity closed");
    }

    @Test
    void closed_marker_aLinkIsItsOwnTypeAndNeverFollowed() throws Exception {
        sh("rm " + MARKER + "; ln -s /etc/hostname " + MARKER);

        assertThat(closed().get(0)).isEqualTo("marker type=symbolic_link " + MARKER);
    }

    @Test
    void closed_marker_aDirectoryNotRootsOrNot755ReadsMarkerDirMode() throws Exception {
        sh("chmod 777 /etc/temper");

        assertThat(closed()).contains("marker dir-mode=777 /etc/temper").doesNotContain("marker closed");
    }

    @Test
    void closed_marker_aDeletedMarkerReadsMarkerAbsent() throws Exception {
        sh("rm " + MARKER);

        assertThat(closed().get(0)).isEqualTo("marker absent " + MARKER);
    }

    /// The absent case without moving the live marker aside (r13e): the reader in a mount namespace with an empty directory bound
    /// over /etc/temper; a fixture path through the namespace, the reader has no path option.
    @Test
    void closed_marker_anEmptyDirectoryBoundOverEtcTemperReadsMarkerAbsent_theLiveMarkerStays() throws Exception {
        var r = box.sh("mkdir -p /tmp/empty-v1; unshare -m bash -c 'mount --bind /tmp/empty-v1 /etc/temper && " + READER + " closed'; test -e " + MARKER);

        assertThat(r.rc()).as(r.stderr()).isZero();
        assertThat(gate(r.stdout().lines().toList()).get(0)).isEqualTo("marker absent " + MARKER);
    }

    /// C-CLOSE-ACT: the marker is written at `commit`, so a marker over an identity that is not closed must read not closed.
    @Test
    void closed_identity_aShellReadsRedAccountShell_evenWithTheMarkerPresent() throws Exception {
        sh("usermod -s /bin/bash aether");

        assertThat(closed()).containsExactly("marker closed", "identity RED account shell /bin/bash");
    }

    @Test
    void closed_identity_anUnexpiredAccountReadsRedAccountExpire() throws Exception {
        sh("chage -E -1 aether");
        var lines = closed();

        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).isEqualTo("marker closed");
        assertThat(lines.get(1)).startsWith("identity RED account expire");
    }

    @Test
    void closed_identity_aKeyMovedBackReadsRedKeysPresent() throws Exception {
        sh("install -d -o aether -m 700 " + HOME + "/.ssh; echo 'ssh-ed25519 AAAAprobe probe' > " + HOME + "/.ssh/authorized_keys");

        assertThat(closed()).containsExactly("marker closed", "identity RED keys present " + HOME + "/.ssh/authorized_keys");
    }

    @Test
    void closed_identity_aLingerFileReadsRedLingerPresent() throws Exception {
        sh("install -d /var/lib/systemd/linger; touch /var/lib/systemd/linger/aether");

        assertThat(closed()).containsExactly("marker closed", "identity RED linger present");
    }

    @Test
    void closed_identity_aProcessOfTheUidReadsRedProcesses_andIsInTheCensus() throws Exception {
        sh(uidSleep("sleep 600") + " >/dev/null 2>&1 </dev/null &\n" + AWAIT_SLEEP);
        var lines = read("closed");

        assertThat(gate(lines)).containsExactly("marker closed", "identity RED processes with uid " + uid + ": 1");
        assertThat(lines).anyMatch(l -> l.startsWith("census process ") && l.endsWith(" sleep 600"));
        assertThat(lines).noneMatch(l -> l.contains("sleep 3600"));
    }

    @Test
    void closed_identity_aSystemUnitRunAsAetherReadsRedUnitUser() throws Exception {
        sh("printf '[Service]\\nUser=aether\\nExecStart=/bin/true\\n' > /etc/systemd/system/v1plant.service");
        var lines = closed();

        assertThat(lines).hasSize(2);
        assertThat(lines.get(1)).startsWith("identity RED unit user").contains("/etc/systemd/system/v1plant.service");
    }

    @Test
    void closed_identity_aLiveContainerWithoutADispositionReadsRed_aKeptOneReadsClosed() throws Exception {
        stubDocker("running");

        assertThat(closed()).containsExactly("marker closed", "identity RED container web restart=no state=running: no kept disposition");

        sh("printf 'container web kept standing-service\\n' > /etc/temper/standing");

        assertThat(closed()).isEqualTo(CLOSED_CLOSED);
    }

    /// Identity is closed on the wanted five lines, not on rc 0 alone: identity-check.py's stderr is merged into the result, so a
    /// warning it prints while exiting 0 (a python3 that writes one line to stderr first) is a result that is not the five lines.
    @Test
    void closed_identity_rcZeroWithAResultThatIsNotTheFiveLinesIsNotClosed() throws Exception {
        sh("mv /usr/bin/python3 /usr/bin/python3.real; printf '#!/bin/sh\\necho check-warning >&2\\nexec /usr/bin/python3.real \"$@\"\\n' > /usr/bin/python3; chmod 755 /usr/bin/python3");

        assertThat(closed()).containsExactly("marker closed", "unreadable identity-read rc=0");
    }

    // ---- census arms: presence, never a verdict (each leaves the gate lines closed) --------------------------------------------

    @Test
    void census_aBackgroundSleepOfTheUidIsListed_andNoGateLineMoves() throws Exception {
        sh(uidSleep("sleep 600") + " >/dev/null 2>&1 </dev/null &\n" + AWAIT_SLEEP);
        var lines = read("drain");

        assertThat(gate(lines)).isEqualTo(DRAIN_CLOSED);
        assertThat(lines).anyMatch(l -> l.startsWith("census process ") && l.endsWith(" sleep 600"));
        assertThat(lines).as("a process of another uid is never listed (the box's own root sleep)").noneMatch(l -> l.contains("sleep 3600"));
    }

    /// The reader's own ancestry is not listed: run with a real uid of aether and an effective uid 0 (`bash -p` keeps it, the reader itself is started with `bash -p` because a shebang start would drop the effective uid), the way a
    /// root close under an `aether` shell would; the census must not name the reader or its shell, though both carry the uid.
    @Test
    void census_theReadersOwnAncestryChainIsNotListed() throws Exception {
        var r = box.sh("setpriv --ruid=" + uid + " --euid=0 --clear-groups bash -p -c 'bash -p " + READER + " drain'");

        assertThat(r.rc()).as(r.stderr()).isZero();
        assertThat(gate(r.stdout().lines().toList())).isEqualTo(DRAIN_CLOSED);
        assertThat(r.stdout().lines()).noneMatch(l -> l.startsWith("census") && (l.contains("v1-closed.sh") || l.contains("bash -p")));
    }

    @Test
    void census_aUserUnitIsListedWithItsFragmentPath() throws Exception {
        sh("mkdir -p /run/user/" + uid + "; mv /usr/bin/systemctl /usr/bin/systemctl.real; cat > /usr/bin/systemctl <<'EOS'\n"
           + "#!/bin/sh\ncase \"$*\" in\n *list-units*) echo 'temper-lq-probe.service loaded active running probe' ;;\n"
           + " *FragmentPath*) echo /run/user/" + uid + "/systemd/transient/temper-lq-probe.service ;;\nesac\nEOS\nchmod 755 /usr/bin/systemctl");
        var lines = read("drain");

        assertThat(gate(lines)).isEqualTo(DRAIN_CLOSED);
        assertThat(lines).contains("census unit temper-lq-probe.service /run/user/" + uid + "/systemd/transient/temper-lq-probe.service");
    }

    @Test
    void census_anExitedContainerIsListed_andNoGateLineMoves() throws Exception {
        stubDocker("exited");
        var lines = read("drain");

        assertThat(gate(lines)).isEqualTo(DRAIN_CLOSED);
        assertThat(lines).contains("census container abc123 img k=v");
    }

    @Test
    void census_aZombieOfTheUidReadsCensusUnreadable_andNoGateLineMoves() throws Exception {
        sh(uidSleep("bash -c '(sleep 1 & exec sleep 600)'") + " >/dev/null 2>&1 </dev/null &\n" + AWAIT_ZOMBIE);
        var lines = read("drain");

        assertThat(gate(lines)).isEqualTo(DRAIN_CLOSED);
        assertThat(lines).anyMatch(l -> Pattern.matches("census-unreadable [0-9]+", l));
    }

    /// vs0ab M-2: a live docker socket decides "a daemon is here"; the CLI missing on the reader's PATH is a read that cannot be made.
    @Test
    void census_aDockerSocketWithNoCliReadsUnreadable_neverNoDaemon() throws Exception {
        sh("python3 -c \"import socket; s=socket.socket(socket.AF_UNIX); s.bind('/var/run/docker.sock')\"");

        assertThat(drain()).containsExactly("lock closed", "drain.queue empty", "drain.units empty", "unreadable docker-cli /var/run/docker.sock");
        assertThat(closed()).containsExactly("marker closed", "identity closed", "unreadable docker-cli /var/run/docker.sock");
    }

    /// P8 (vs0ab M-3): the box shares the host's pid namespace, so a foreign container whose process holds a uid of the box's block is
    /// visible to the box. RESET must not kill it, and the fixture must name it as a setup error (the arm is then skipped, never a verdict).
    @Test
    void box_aForeignContainerWithAUidOfTheBlockSurvivesReset_andIsNamedAsASetupError() throws Exception {
        var foreign = box.name + "-foreign";
        var image = V1Box.run(60, null, "docker", "inspect", "--format", "{{.Config.Image}}", box.name).stdout().strip();
        var up = V1Box.run(120, null, "docker", "run", "-d", "--rm", "--user", uid, "--name", foreign, "--label", "v1box=" + BbFixtures.RUN, image, "sleep", "600");

        assertThat(up.rc()).as("foreign container: " + up.stderr()).isZero();

        try {
            var reset = box.sh(reset());

            assertThat(reset.rc()).as("fixture reset: " + reset.stderr()).isZero();
            assertThat(V1Box.run(60, null, "docker", "inspect", "--format", "{{.State.Running}}", foreign).stdout().strip())
                .as("the foreign container survives RESET").isEqualTo("true");
            assertThat(box.foreignHolders()).as("the foreign holder of uid " + uid + " is a setup error").anyMatch(l -> l.contains("uid=" + uid));
            // S0A r2 item 4 (vs0ad L3): the fixture's own guard turns that holder into a skipped arm; deleting the `assumeTrue` in freshFixture
            // makes it return and this go red
            assertThatThrownBy(this::freshFixture).as("freshFixture skips the arm while a foreign holder of the block exists")
                .isInstanceOf(TestAbortedException.class).hasMessageContaining("setup error, not a verdict");
        } finally {
            V1Box.run(120, null, "docker", "rm", "-f", foreign);
        }
    }

    /// A /proc census that saw no process, or not pid 1, is not a census: the reader in a mount namespace over a tmpfs /proc holding
    /// `pids` (each a `status` with a root Uid line) and a boot_id, then `extra` (a shell fragment, no single quote). The gate lines stay
    /// closed; the census read is what is reported unreadable.
    private List<String> overProc(String pids, String extra) throws Exception {
        var mk = "mkdir -p /proc/sys/kernel/random && echo 0-boot > /proc/sys/kernel/random/boot_id; "
                 + (pids.isEmpty() ? "" : "for p in " + pids + "; do mkdir /proc/$p && printf \"Uid:\\t0\\t0\\t0\\t0\\n\" > /proc/$p/status; done; ");
        var r = box.sh("unshare -m sh -c 'mount -t tmpfs none /proc && " + mk + extra + READER + " drain'");

        assertThat(r.rc()).as(r.stderr()).isZero();
        return r.stdout().lines().toList();
    }

    private List<String> drainOverProc(String pids) throws Exception {
        return overProc(pids, "");
    }

    /// A `stat` that answers `verdict` ("Permission denied" or "No such file or directory") for exactly the path `/proc/<pid>` and is the real one
    /// for every other path (the reader's `st3` reads the pid directory through it). RESET puts the real `stat` back.
    private void statSays(int pid, String verdict) throws Exception {
        sh("[ -e /usr/bin/stat.real ] || mv /usr/bin/stat /usr/bin/stat.real; printf '#!/bin/sh\\nfor a in \"$@\"; do l=$a; done\\n"
           + "[ \"$l\" = /proc/" + pid + " ] && { echo \"stat: cannot statx $l: " + verdict + "\" >&2; exit 1; }\\nexec /usr/bin/stat.real \"$@\"\\n' > /usr/bin/stat; chmod 755 /usr/bin/stat");
    }

    @Test
    void census_aProcWithNoProcessReadsUnreadableProc_andNoGateLineMoves() throws Exception {
        var lines = drainOverProc("");

        assertThat(gate(lines)).isEqualTo(List.of("lock closed", "drain.queue empty", "drain.units empty", "unreadable /proc"));
    }

    @Test
    void census_aProcWithoutPidOneReadsUnreadableProc_andNoGateLineMoves() throws Exception {
        var lines = drainOverProc("41 42");

        assertThat(gate(lines)).isEqualTo(List.of("lock closed", "drain.queue empty", "drain.units empty", "unreadable /proc"));
    }

    /// The control of the two above: the same fake /proc holding pid 1 reads no `unreadable /proc`.
    @Test
    void census_aProcWithPidOneIsNotReportedUnread() throws Exception {
        var lines = drainOverProc("1 42");

        assertThat(gate(lines)).isEqualTo(DRAIN_CLOSED);
    }

    // ---- the reader's own contract -------------------------------------------------------------------------------------------

    @Test
    void reader_asAnotherUserIsRefusedWithRc4_andPrintsNoVerdict() throws Exception {
        var r = box.sh("runuser -u nobody -- " + READER + " drain");

        assertThat(r.rc()).isEqualTo(4);
        assertThat(r.stdout()).isEmpty();
    }

    /// vc-uidrefuse: no `aether` account, or one with an empty home, is a read that cannot be made: `unreadable passwd aether`, rc 3, no verdict line.
    @Test
    void reader_withNoAetherAccountReadsUnreadablePasswd_rc3() throws Exception {
        sh("userdel aether");
        var r = box.sh(READER + " drain");

        assertThat(r.rc()).as(r.stderr()).isEqualTo(3);
        assertThat(r.stdout().lines().toList()).containsExactly("unreadable passwd aether");
    }

    /// The two tests above fail later in the script too (an absent account has no home), so they cannot tell a refused `id -u` from a
    /// tolerated one. Here the account and its home are intact and only `id -u aether` fails: the reader refuses (rc 3), it does not read on with an empty uid.
    @Test
    void reader_whenIdOfTheAccountFailsButThePasswdEntryIsIntactReadsUnreadablePasswd_rc3() throws Exception {
        sh("mv /usr/bin/id /usr/bin/id.real; printf '#!/bin/sh\\n[ \"$1\" = -u ] && [ -n \"${2:-}\" ] && exit 1\\nexec /usr/bin/id.real \"$@\"\\n' > /usr/bin/id; chmod 755 /usr/bin/id; "
           + "getent passwd aether | cut -d: -f6 | grep -qx /home/aether");
        var r = box.sh(READER + " drain");

        assertThat(r.rc()).as(r.stderr()).isEqualTo(3);
        assertThat(r.stdout().lines().toList()).containsExactly("unreadable passwd aether");
    }

    @Test
    void reader_withAnEmptyHomeReadsUnreadablePasswd_rc3() throws Exception {
        sh("sed -i -E 's#^(aether:[^:]*:[^:]*:[^:]*:[^:]*:)[^:]*:#\\1:#' /etc/passwd; getent passwd aether | cut -d: -f6 | grep -qx ''");
        var r = box.sh(READER + " closed");

        assertThat(r.rc()).as(r.stderr()).isEqualTo(3);
        assertThat(r.stdout().lines().toList()).containsExactly("unreadable passwd aether");
    }

    /// vc-standrefuse: a standing file that exists but cannot be read (root-owned, mode 000, the reader's root without the two DAC
    /// capabilities) is `unreadable`; it is never "none kept". The identity lines after it are not this test's claim.
    @Test
    void closed_standing_aStandingFileTheReaderCannotReadReadsUnreadable() throws Exception {
        sh("printf 'container web kept x\\n' > /etc/temper/standing; chmod 000 /etc/temper/standing");
        var r = box.sh("setpriv --bounding-set=-dac_override,-dac_read_search " + READER + " closed");

        assertThat(r.rc()).as(r.stderr()).isZero();
        assertThat(r.stdout().lines().toList()).contains("unreadable /etc/temper/standing");
    }

    /// vc-xargs: the census lists a process by ANY of its four uids. Real uid root, effective aether; and real root, saved aether.
    @Test
    void census_aProcessWhoseEffectiveUidIsTheUidIsListed() throws Exception {
        sh("python3 -c 'import os; os.setresuid(0, " + uid + ", 0); os.execvp(\"sleep\", [\"sleep\", \"600\"])' >/dev/null 2>&1 </dev/null &\n" + awaitProcessOfUid("sleep"));

        assertThat(read("drain")).anyMatch(l -> l.startsWith("census process ") && l.endsWith(" sleep 600"));
    }

    /// An exec sets the saved uid to the effective one, so this process stays in python3 (no exec) and sleeps there.
    @Test
    void census_aProcessWhoseSavedUidIsTheUidIsListed() throws Exception {
        sh("python3 -c 'import os, time; os.setresuid(0, 0, " + uid + "); time.sleep(600)' >/dev/null 2>&1 </dev/null &\n" + awaitProcessOfUid("python3"));

        assertThat(read("drain")).anyMatch(l -> l.startsWith("census process ") && l.contains("os.setresuid(0, 0, " + uid + ")"));
    }

    /// vc-ticks: the census identity is `boot/pid/ticks/dev:ino`, ticks being /proc/<pid>/stat field 22 (the start time).
    @Test
    void census_theIdentityIsBootPidStartTicksAndExeDeviceInode() throws Exception {
        sh(uidSleep("sleep 600") + " >/dev/null 2>&1 </dev/null &\n" + AWAIT_SLEEP);
        var pid = box.sh("pgrep -u " + uid + " -x sleep").stdout().strip();
        var expect = box.sh("echo \"$(tr -d '\\n' < /proc/sys/kernel/random/boot_id)/" + pid + "/$(awk '{print $22}' /proc/" + pid + "/stat)/$(stat -L -c %d:%i /proc/" + pid + "/exe)\"")
                        .stdout().strip();

        assertThat(pid).matches("[0-9]+");
        assertThat(expect).matches("[0-9a-f-]+/" + pid + "/[0-9]+/[0-9]+:[0-9]+");
        assertThat(read("drain")).contains("census process " + expect + " sleep 600");
    }

    @Test
    void reader_withoutAValidModeIsAUsageError() throws Exception {
        assertThat(box.sh(READER).rc()).isEqualTo(2);
        assertThat(box.sh(READER + " both").rc()).isEqualTo(2);
    }

    @Test
    void reader_writesNothing_neitherModeChangesTheHomeOrTheMarker() throws Exception {
        var snap = "find " + HOME + " /etc/temper /var/lib/systemd -printf '%p %m %u:%g %s %T@\\n' 2>/dev/null | sort | md5sum";
        var before = box.sh(snap).stdout();

        read("drain");
        read("closed");

        assertThat(box.sh(snap).stdout()).isEqualTo(before);
    }

    /// A docker on the box's PATH and its socket: `ps -aq` one id, `inspect` the line the real format prints, `ps -a` the census row.
    private void stubDocker(String state) throws Exception {
        sh("cat > /usr/bin/docker <<'EOS'\n#!/bin/sh\ncase \"$*\" in\n *\"ps -aq\"*) echo abc123 ;;\n"
           + " *inspect*) echo \"container /web user=image restart=no state=" + state + " image=img\" ;;\n"
           + " *\"ps -a --no-trunc\"*) echo 'abc123 img k=v' ;;\nesac\nEOS\n"
           + "chmod 755 /usr/bin/docker; python3 -c \"import socket; s=socket.socket(socket.AF_UNIX); s.bind('/var/run/docker.sock')\"");
    }
}
