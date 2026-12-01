package org.pragmatica.temper.dist;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;


/// temper v2 stage S0A, `ops/bb/v1-quiet.sh`: the shell evaluator of design 13.2's h-local rows. One fixture host (a fake HOME, a fake
/// `/proc`, PATH shims for docker, systemctl, crontab and journalctl) reads `v1_quiet=true`; each row then goes false alone, and the
/// read must be false AND name that row (and no other). The not-v1 arms and `work/co/probe` change no row.
///
/// Acceptance arms of S0A.md that need cloudbb-10 itself (V11) are not here: a real container, a real timer, a real cron run.
///
/// Probes: each row below is red against a copy of the script that lacks the read it pins, see the lane's facts file; the
/// mutants of S0A.md's list are run through bb-mutate.
class V1QuietShTest {
    private static final Path SCRIPT = BbFixtures.OPS_BB.resolve("v1-quiet.sh");
    /// fake pids live above any real pid (pid_max is at most 2^22), so none can equal the evaluator's own `$$`
    private static final int PID_BASE = 5_000_000;
    private static final long TC = 1_796_098_594L;
    private static final String TOOL_BB_BUILD = "#!/usr/bin/env bash\n# closed_v2 refusal present\n";

    private static final Pattern ROW = Pattern.compile("^(\\w+)\\s+fence=(\\S+) confirm=(\\S+)$", Pattern.MULTILINE);

    record Read(int rc, String out, Map<String, String> fence, Map<String, String> confirm, String verdict) {}

    @TempDir
    Path dir;

    Path home;
    Path fake;
    Path proc;
    Path bin;
    Path queue;
    Path tools;
    int containers;
    final Map<String, String> extraEnv = new HashMap<>();

    @BeforeEach
    void closedHost() throws Exception {
        assumeTrue(BbFixtures.linux());
        home = dir.resolve("home");
        fake = dir.resolve("fake");
        proc = dir.resolve("proc");
        bin = dir.resolve("bin");
        queue = home.resolve("work/queue");
        tools = home.resolve("tools");
        Files.createDirectories(fake);
        Files.createDirectories(proc);
        Files.createDirectories(queue.resolve("waiting"));
        Files.createDirectories(queue.resolve("running"));
        Files.createDirectories(home.resolve(".ssh"));
        write(queue.resolve("CLOSED-V2"), "closed\n");
        write(queue.resolve("CLOSED-V2.modes"), "modes\n");
        write(fake.resolve("ps"), "");
        write(fake.resolve("docker-ps"), "");
        write(fake.resolve("docker-system"), "");
        write(proc.resolve("stat"), "cpu 1 1 1 1\nbtime 1000\n");
        write(home.resolve(".ssh/authorized_keys"),
              "command=\"exec ~/.temper/bin/worker-launch\",no-pty,no-port-forwarding ssh-ed25519 AAAA0 worker\n");
        write(fake.resolve("etc-crontab"), "# /etc/crontab: system-wide crontab\nSHELL=/bin/sh\n17 * * * * root cd / && run-parts /etc/cron.hourly\n");
        write(fake.resolve("etc-cron.d/e2scrub_all"), "30 3 * * 0 root test -e /run/systemd/system || /sbin/e2scrub_all\n");
        write(fake.resolve("etc-cron.d/sysstat"), "5-55/10 * * * * root command -v debian-sa1 > /dev/null\n");
        write(fake.resolve("list-timers"),
              "sysstat-collect.timer sysstat-collect.service\n"
             + "motd-news.timer motd-news.service\n"
             + "apt-daily.timer apt-daily.service\n");
        write(fake.resolve("atq"), "");
        write(fake.resolve("units-user/bb-co-gc.timer"), "disabled");
        write(fake.resolve("units-user/bb-co-gc-pressure.timer"), "disabled");
        shim("docker",
             """
                      #!/bin/bash
                      [ "$1" = -H ] || { echo "no -H: the caller's DOCKER_HOST would be used" >&2; exit 125; }
                      sock=${2#unix://}; shift 2
                      if [ "$sock" = "$V1Q_V2_DOCKER_SOCK" ]; then cat "$FAKE/docker-v2" 2>/dev/null; exit 0; fi
                      [ ! -e "$FAKE/docker-down" ] || { echo "Cannot connect to the Docker daemon" >&2; exit 1; }
                      grep 'temper[.]job=' "$FAKE/docker-system" 2>/dev/null || true
                      exit 0
                      """);
        shim("systemctl",
             """
                      #!/bin/bash
                      scope=system; if [ "$1" = --user ]; then scope=user; shift; fi
                      if [ "$1" = list-timers ]; then [ ! -e "$FAKE/list-timers-fail" ] || exit 1; awk 'BEGIN{printf "["} {printf "%s{\\\"unit\\\":\\\"%s\\\",\\\"activates\\\":\\\"%s\\\"}", (NR>1?",":""), $1, $2} END{print "]"}' "$FAKE/list-timers"; exit 0; fi
                      [ "$1" = is-enabled ] || exit 2
                      if [ -e "$FAKE/systemctl-down" ]; then echo "Failed to connect to bus: No medium found" >&2; exit 1; fi
                      f="$FAKE/units-$scope/$2"
                      if [ -e "$f" ]; then s=$(cat "$f"); echo "$s"; [ "$s" = enabled ]; exit; fi
                      echo "Failed to get unit file state for $2: No such file or directory" >&2; exit 1
                      """);
        shim("crontab",
             """
                      #!/bin/bash
                      [ "$1" = -l ] || exit 2
                      if [ -e "$FAKE/crontab" ]; then cat "$FAKE/crontab"; else echo "no crontab for aether" >&2; exit 1; fi
                      """);
        shim("atq",
             """
                      #!/bin/bash
                      [ ! -e "$FAKE/atq-fail" ] || exit 1
                      cat "$FAKE/atq"
                      """);
        shim("journalctl",
             """
                      #!/bin/bash
                      since=0
                      while [ $# -gt 0 ]; do case $1 in --since) since=${2#@}; shift;; esac; shift; done
                      [ ! -e "$FAKE/journal-fail" ] || { echo "Failed to open journal" >&2; exit 1; }
                      [ ! -e "$FAKE/journal-blind" ] || echo "Hint: You are currently not seeing messages from other users and the system."
                      if [ -e "$FAKE/journal" ]; then while read -r t m; do [ "$t" -ge "$since" ] && echo "$m"; done < "$FAKE/journal"; fi
                      exit 0
                      """);
        // ~/tools: installed files (executable, unlisted) and the snapshot's files (not installed: before 0755, now 0644)
        write(tools.resolve("bb-build"), TOOL_BB_BUILD);
        write(tools.resolve("bb-queue"), "#!/usr/bin/env bash\n");
        write(tools.resolve("bb-queue-lib.sh"),
              Files.readString(BbFixtures.OPS_BB.resolve("bb-queue-lib.sh")));
        write(tools.resolve("bb-sockwatch"), "#!/usr/bin/env bash\nsleep 1\n");
        write(tools.resolve("bb-checkout"), "#!/usr/bin/env bash\n");
        write(tools.resolve("bb-co-gc"), "#!/usr/bin/env bash\n");
        for (var installed : List.of("bb-build",
                                     "bb-queue",
                                     "bb-queue-lib.sh",
                                     "bb-sockwatch",
                                     "bb-checkout",
                                     "bb-co-gc")) {
            Files.setPosixFilePermissions(tools.resolve(installed), PosixFilePermissions.fromString("rwxr-xr-x"));
        }

        var snapshot = new StringBuilder();

        for (var listed : List.of("bb-build.bak-111", "bb-build.pre-222", "old-helper.sh")) {
            write(tools.resolve(listed), "#!/usr/bin/env bash\nsleep 600 # " + listed + "\n");
            snapshot.append("755 ")
                    .append(BbFixtures.md5(tools.resolve(listed)))
                    .append(' ')
                    .append(listed)
                    .append('\n');
            Files.setPosixFilePermissions(tools.resolve(listed), PosixFilePermissions.fromString("rw-r--r--"));
        }

        write(queue.resolve("CLOSED-V2.noexec"), snapshot.toString());
        write(queue.resolve("CLOSED-V2.since"), TC + "\n");
        baseline();
        lock(queue.resolve("waiting"));
        lock(queue.resolve("running"));
    }

    /// The "changed after the snapshot" read (ctime newer than the snapshot) would flag any file a test adds; a test that pins a
    /// different read of the offq fence dates the snapshot ahead so that read stays quiet and only the pinned one can fire.
    private void snapshotNewerThanEveryFile() throws IOException {
        Files.setLastModifiedTime(queue.resolve("CLOSED-V2.noexec"), java.nio.file.attribute.FileTime.from(java.time.Instant.now().plusSeconds(3600)));
    }

    @AfterEach
    void unlock() throws IOException {
        for (var d : List.of(queue.resolve("waiting"), queue.resolve("running"))) {
            if (Files.exists(d)) {
                Files.setPosixFilePermissions(d, PosixFilePermissions.fromString("rwxr-xr-x"));
            }
        }
    }

    // ---- the closed host reads true -----------------------------------------------------------------------------------------
    @Test
    void aClosedQuietHost_readsTrue_nameingEveryRow_andWritesNothing() throws Exception {
        var before = tree();
        var r = read();

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.verdict()).isEqualTo("v1_quiet=true");
        assertThat(r.fence().keySet()).containsExactly("queue", "offq", "units", "accept", "sched", "resident", "routed");
        assertThat(r.fence()).containsEntry("queue", "closed")
                  .containsEntry("offq", "closed")
                  .containsEntry("units", "offhost")
                  .containsEntry("accept", "closed")
                  .containsEntry("sched", "closed")
                  .containsEntry("resident", "closed")
                  .containsEntry("routed", "offhost");
        assertThat(r.confirm().values()).containsOnly("empty");
        assertThat(tree()).as("the evaluator reads only").isEqualTo(before);
    }

    @Test
    void aProgramListedInTwoRows_refusesTheHost_namingTheLists() throws Exception {
        extraEnv.put("V1Q_RESIDENT_PROGRAMS", "bb-sockwatch bb-co-gc");
        var r = read();

        assertFalseNaming(r, "lists");
        assertThat(r.out()).contains("a program is listed in two rows: bb-co-gc");
    }

    // ---- queue ------------------------------------------------------------------------------------------------------------
    @Test
    void queue_aDirectoryMadeWritableByHand_readsHalf() throws Exception {
        Files.setPosixFilePermissions(queue.resolve("waiting"), PosixFilePermissions.fromString("rwxr-xr-x"));
        var r = read();

        assertFalseNaming(r, "queue");
        assertThat(r.fence()).containsEntry("queue", "half");
    }

    @Test
    void queue_aGroupWriteBitAlone_readsHalf() throws Exception {
        Files.setPosixFilePermissions(queue.resolve("running"), PosixFilePermissions.fromString("r-xrwxr-x"));
        var r = read();

        assertFalseNaming(r, "queue");
        assertThat(r.fence()).containsEntry("queue", "half");
    }

    @Test
    void queue_aFilePlacedInWaiting_byRoot_readsNotEmpty() throws Exception {
        place(queue.resolve("waiting/t1"));
        var r = read();

        assertFalseNaming(r, "queue");
        assertThat(r.confirm()).containsEntry("queue", "NOT-EMPTY");
        assertThat(r.fence()).containsEntry("queue", "closed");
    }

    @Test
    void queue_aTicketInRunning_isInFlight() throws Exception {
        place(queue.resolve("running/t2"));
        assertFalseNaming(read(), "queue");
    }

    @Test
    void queue_bothMarkersDeletedByHandOverLockedDirectories_readsHalf_neverOpen() throws Exception {
        Files.delete(queue.resolve("CLOSED-V2"));
        Files.delete(queue.resolve("CLOSED-V2.modes"));
        var r = read();

        assertFalseNaming(r, "queue");
        assertThat(r.fence()).containsEntry("queue", "half");
    }

    @Test
    void queue_oneMarkerMissing_readsHalf() throws Exception {
        Files.delete(queue.resolve("CLOSED-V2.modes"));
        var r = read();

        assertFalseNaming(r, "queue");
        assertThat(r.fence()).containsEntry("queue", "half");
    }

    @Test
    void queue_aReopenedQueue_readsOpen_andIsNotQuiet() throws Exception {
        Files.delete(queue.resolve("CLOSED-V2"));
        Files.delete(queue.resolve("CLOSED-V2.modes"));
        unlock();
        var r = read();

        assertFalseNaming(r, "queue");
        assertThat(r.fence()).containsEntry("queue", "open");
    }

    @Test
    void queue_aMissingDirectory_isNeverClosed() throws Exception {
        Files.delete(queue.resolve("running"));
        var r = read();

        assertFalseNaming(r, "queue");
        assertThat(r.fence()).containsEntry("queue", "half");
    }

    // ---- offq -------------------------------------------------------------------------------------------------------------
    @Test
    void offq_aHandMvnReactor_readsNotEmpty_andItsForkNamesNoOtherRow() throws Exception {
        reactor(900, "0::/user.slice/user-1000.slice/session-5.scope");
        fork(901, "java\u0000-jar\u0000/home/aether/work/co/probe/temper-acceptance/target/surefirebooter.jar\u0000");
        var r = read();

        assertFalseNaming(r, "offq");
        assertThat(r.confirm()).containsEntry("offq", "NOT-EMPTY");
        assertThat(r.fence()).containsEntry("offq", "closed");
    }

    @Test
    void offq_aReactorInTemperSlice_isV2s_andReadsEmpty() throws Exception {
        reactor(900, "0::/temper.slice/temper-job-7.scope");
        assertTrue(read());
    }

    @Test
    void offq_aReactorInATemperDockerScope_isV2s_andReadsEmpty() throws Exception {
        var id = "c".repeat(64);

        write(fake.resolve("docker-v2"), id + "\n");
        write(dir.resolve("v2.sock"), "");
        extraEnv.put("V1Q_V2_DOCKER_SOCK",
                     dir.resolve("v2.sock").toString());
        reactor(900, "0::/system.slice/docker-" + id + ".scope");
        assertTrue(read());
    }

    @Test
    void offq_aBashRunOfAnOldCopyListedInTheSnapshot_readsNotEmpty_whileItRuns() throws Exception {
        process(910,
                "bash\u0000" + tools.resolve("bb-build.pre-222") + "\u0000",
                "0::/user.slice/user-1000.slice/session-5.scope");
        var r = read();

        assertFalseNaming(r, "offq");
        assertThat(r.confirm()).containsEntry("offq", "NOT-EMPTY");
    }

    @Test
    void offq_aBashRunOfAnOldCopy_byRelativeName_readsNotEmpty() throws Exception {
        process(910, "bash\u0000old-helper.sh\u0000", "0::/user.slice/session-5.scope");
        assertFalseNaming(read(), "offq");
    }

    @Test
    void offq_aFileAddedUnderTools_afterTheSnapshot_readsHalf_whateverItsMode() throws Exception {
        Thread.sleep(60);
        write(tools.resolve("new-tool"), "#!/usr/bin/env bash\n");
        Files.setPosixFilePermissions(tools.resolve("new-tool"), PosixFilePermissions.fromString("rwxr-xr-x"));
        var r = read();

        assertFalseNaming(r, "offq");
        assertThat(r.fence()).containsEntry("offq", "half");
    }

    @Test
    void offq_aPlainFileUnderToolsThatIsNotExecutable_readsHalf() throws Exception {
        write(tools.resolve("notes.txt"), "x\n");
        snapshotNewerThanEveryFile();
        assertHalf(read(), "offq");
    }

    @Test
    void offq_anOldCopyNotInTheSnapshot_readsHalf() throws Exception {
        write(tools.resolve("bb-queue.bak-9"), "x\n");
        snapshotNewerThanEveryFile();
        Files.setPosixFilePermissions(tools.resolve("bb-queue.bak-9"), PosixFilePermissions.fromString("rwxr-xr-x"));
        assertHalf(read(), "offq");
    }

    @Test
    void offq_aSnapshotFileRestoredToExecutable_readsHalf() throws Exception {
        Files.setPosixFilePermissions(tools.resolve("old-helper.sh"), PosixFilePermissions.fromString("rwxr-xr-x"));
        assertHalf(read(), "offq");
    }

    @Test
    void offq_aSnapshotFileWithAnotherMd5_readsHalf() throws Exception {
        Files.writeString(tools.resolve("old-helper.sh"), "changed\n");
        assertHalf(read(), "offq");
    }

    @Test
    void offq_aSnapshotFileMissing_readsHalf() throws Exception {
        Files.delete(tools.resolve("bb-build.bak-111"));
        assertHalf(read(), "offq");
    }

    @Test
    void offq_bbBuildDirectPresent_readsHalf() throws Exception {
        write(tools.resolve("bb-build-direct"), "#!/usr/bin/env bash\n");
        snapshotNewerThanEveryFile();
        Files.setPosixFilePermissions(tools.resolve("bb-build-direct"), PosixFilePermissions.fromString("rwxr-xr-x"));
        assertHalf(read(), "offq");
    }

    @Test
    void offq_anInstalledBbBuildWithoutTheRefusal_readsHalf() throws Exception {
        Files.writeString(tools.resolve("bb-build"), "#!/usr/bin/env bash\n");
        snapshotNewerThanEveryFile();
        assertHalf(read(), "offq");
    }

    @Test
    void offq_noSnapshot_readsHalf() throws Exception {
        Files.delete(queue.resolve("CLOSED-V2.noexec"));
        assertHalf(read(), "offq");
    }

    @Test
    void offq_aMalformedSnapshot_readsHalf() throws Exception {
        write(queue.resolve("CLOSED-V2.noexec"), "755 nothex old-helper.sh\n");
        assertHalf(read(), "offq");
    }

    @Test
    void offq_theRestoredState_readsOpen() throws Exception {
        var snapshot = Files.readString(queue.resolve("CLOSED-V2.noexec"));

        Files.delete(queue.resolve("CLOSED-V2.noexec"));
        write(queue.resolve("CLOSED-V2.noexec.reopened"), snapshot);
        for (var listed : List.of("bb-build.bak-111", "bb-build.pre-222", "old-helper.sh")) {
            Files.setPosixFilePermissions(tools.resolve(listed), PosixFilePermissions.fromString("rwxr-xr-x"));
        }

        var r = read();

        assertThat(r.fence()).containsEntry("offq", "open");
        assertThat(r.rc()).isEqualTo(1);
        assertThat(r.verdict()).contains("offq");
    }

    // ---- units ------------------------------------------------------------------------------------------------------------
    @Test
    void units_aRunningContainerLabelledAsTheLiveInstance_readsNotEmpty() throws Exception {
        container("running", "temper.job=0,temper.instance=temper");
        var r = read();

        assertFalseNaming(r, "units");
        assertThat(r.confirm()).containsEntry("units", "NOT-EMPTY");
    }

    @Test
    void units_anExitedContainerOfTheLiveInstance_isStillInFlight() throws Exception {
        container("exited", "temper.job=41,temper.instance=temper");
        assertFalseNaming(read(), "units");
    }

    @Test
    void units_aPomProbeWithNoInstanceLabelAndASmallJobId_isTheLiveInstances() throws Exception {
        container("exited", "temper.job=41");
        assertFalseNaming(read(), "units");
    }

    @Test
    void units_anExitedAcceptanceContainer_leavesUnitsEmpty_andAcceptEmpty() throws Exception {
        container("exited", "temper.job=0,temper.instance=acceptance");
        container("exited", "temper.job=700000000001,temper.aux=pom");
        assertTrue(read());
    }

    @Test
    void units_aUnitDirectoryWithAMarkerAndNoRc_readsNotEmpty_andWithAnRcReadsEmpty() throws Exception {
        var unit = home.resolve(".temper/jobs/17/units/u1/.temper");

        write(unit.resolve("marker"), "123\n");
        assertFalseNaming(read(), "units");
        write(unit.resolve("rc"), "0\n");
        assertTrue(read());
    }

    @Test
    void units_theSystemDaemonCannotBeRead_isUnreadable_neverEmpty() throws Exception {
        write(fake.resolve("docker-down"), "");
        var r = read();

        assertFalseNaming(r, "units", "accept");
        assertThat(r.confirm()).containsEntry("units", "UNREADABLE").containsEntry("accept", "UNREADABLE");
    }

    @Test
    void units_aContainerWithoutATemperJobLabel_isNotV1s() throws Exception {
        write(fake.resolve("docker-system"),
              "{\"ID\":\"" + "d".repeat(64) + "\",\"Names\":\"login-box\",\"State\":\"running\",\"Labels\":\"a=b\"}\n");
        assertTrue(read());
    }

    // ---- accept -----------------------------------------------------------------------------------------------------------
    @Test
    void accept_aRunningContainerOfTheAcceptanceInstance_readsNotEmpty_andUnitsStaysEmpty() throws Exception {
        container("running", "temper.job=0,temper.instance=acceptance");
        var r = read();

        assertFalseNaming(r, "accept");
        assertThat(r.confirm()).containsEntry("accept", "NOT-EMPTY").containsEntry("units", "empty");
    }

    @Test
    void accept_aRunningContainerOfAJobIdFromTheAcceptanceOffset_namesAccept_notUnits() throws Exception {
        container("running", "temper.job=700000000001,temper.aux=pom");
        var r = read();

        assertFalseNaming(r, "accept");
        assertThat(r.confirm()).containsEntry("units", "empty");
    }

    @Test
    void accept_aWorkerRunCopyOutsideTheLiveHome_readsNotEmpty() throws Exception {
        process(920,
                "bash\u0000-c\u0000sleep 600\u0000java\u0000-jar\u0000/home/aether/acc-probe/.temper/run/worker-probe.1.jar\u0000",
                "0::/user.slice/session-5.scope");
        var r = read();

        assertFalseNaming(r, "accept");
        assertThat(r.confirm()).containsEntry("accept", "NOT-EMPTY");
    }

    @Test
    void accept_aWorkerRunCopyInsideTheLiveHome_isResidents_notAccepts() throws Exception {
        process(921,
                "java\u0000-jar\u0000" + home + "/.temper/run/worker-1.2.3.4.jar\u0000",
                "0::/user.slice/session-5.scope");
        var r = read();

        assertFalseNaming(r, "resident");
        assertThat(r.confirm()).containsEntry("accept", "empty");
    }

    @Test
    void accept_theHomeFastPath_readsHalfAtOnce() throws Exception {
        Files.createDirectories(home.resolve("temper-acceptance"));
        assertHalf(read(), "accept");
    }

    @Test
    void accept_aSecondKeyWithANonDefaultWorkerHome_readsHalf_whichNoGrepForTemperAcceptanceSees() throws Exception {
        Files.writeString(home.resolve(".ssh/authorized_keys"),
                          "command=\"exec ~/.temper/bin/worker-launch\" ssh-ed25519 AAAA0 worker\n"
                         + "command=\"TEMPER_WORKER_HOME=/home/aether/lane7/.temper exec /home/aether/lane7/.temper/bin/worker-launch\" "
                         + "ssh-ed25519 AAAA1 other\n");
        var r = read();

        assertFalseNaming(r, "accept");
        assertThat(r.fence()).containsEntry("accept", "half");
    }

    @Test
    void accept_aRecordedKeyMissing_readsHalf() throws Exception {
        Files.writeString(home.resolve(".ssh/authorized_keys"), "ssh-ed25519 AAAA0 plain\n");
        assertHalf(read(), "accept");
    }

    // ---- sched ------------------------------------------------------------------------------------------------------------
    // ---- sched: C-J1, five sources against the baseline made at T_c -------------------------------------------------------
    @Test
    void sched_theBaselineMatchesAllFiveSources_readsClosed_andPrintsTheResidual() throws Exception {
        var r = read();

        assertTrue(r);
        assertThat(r.out()).contains("residual").contains("by hand as root");
    }

    @Test
    void sched_aChangedCrontab_readsHalf_andNamesTheSource() throws Exception {
        write(fake.resolve("crontab"), "0 3 * * * /usr/bin/true\n");
        var r = read();

        assertHalf(r, "sched", "resident");
        assertThat(r.out()).contains("source crontab-l changed since T_c");
    }

    @Test
    void sched_aChangedEtcCrontab_readsHalf_andNamesTheSource() throws Exception {
        write(fake.resolve("etc-crontab"), Files.readString(fake.resolve("etc-crontab")) + "0 4 * * * root /usr/bin/true\n");
        var r = read();

        assertHalf(r, "sched", "resident");
        assertThat(r.out()).contains("source etc-crontab changed since T_c");
    }

    @Test
    void sched_aNewCronDFile_readsHalf_andNamesTheSource() throws Exception {
        write(fake.resolve("etc-cron.d/newjob"), "0 5 * * * root /usr/bin/true\n");
        var r = read();

        assertHalf(r, "sched", "resident");
        assertThat(r.out()).contains("source etc-cron.d changed since T_c");
    }

    @Test
    void sched_aNewTimer_readsHalf_andNamesTheSource() throws Exception {
        write(fake.resolve("list-timers"),
              Files.readString(fake.resolve("list-timers"))
             + "other.timer other.service\n");
        var r = read();

        assertHalf(r, "sched", "resident");
        assertThat(r.out()).contains("source list-timers changed since T_c");
    }

    @Test
    void sched_anAtJob_readsHalf_andNamesTheSource() throws Exception {
        write(fake.resolve("atq"), "7\tTue Dec  1 06:00:00 2026 a aether\n");
        var r = read();

        assertHalf(r, "sched", "resident");
        assertThat(r.out()).contains("source atq changed since T_c");
    }

    @Test
    void sched_aMissingBaseline_readsHalf_andNamesTheCause() throws Exception {
        Files.delete(queue.resolve("CLOSED-V2.sched"));
        var r = read();

        assertHalf(r, "sched", "resident");
        assertThat(r.out()).contains("no readable baseline");
    }

    @Test
    void sched_aBaselineWithoutALine_readsHalf_andNamesTheSource() throws Exception {
        var kept = Files.readString(queue.resolve("CLOSED-V2.sched")).lines().filter(l -> !l.endsWith(" atq")).toList();

        write(queue.resolve("CLOSED-V2.sched"), String.join("\n", kept) + "\n");
        var r = read();

        assertHalf(r, "sched", "resident");
        assertThat(r.out()).contains("baseline has no line for source atq");
    }

    @Test
    void sched_aSourceThatCannotBeRead_readsHalf_andNamesTheSource() throws Exception {
        write(fake.resolve("atq-fail"), "");
        var r = read();

        assertHalf(r, "sched", "resident");
        assertThat(r.out()).contains("source atq could not be read");
    }

    @Test
    void sched_aSourceThatStartsAListedTool_readsHalf_evenWhenTheBaselineHoldsIt() throws Exception {
        write(fake.resolve("etc-cron.d/sockwatch"), "@reboot aether " + tools.resolve("bb-sockwatch") + "\n");
        baseline();
        var r = read();

        assertHalf(r, "sched", "resident");
        assertThat(r.out()).contains("source etc-cron.d starts bb-sockwatch").doesNotContain("changed since T_c");
    }

    @Test
    void sched_aListedTimerInListTimers_readsHalf_evenWhenTheBaselineHoldsIt() throws Exception {
        write(fake.resolve("list-timers"),
              Files.readString(fake.resolve("list-timers"))
             + "bb-co-gc.timer bb-co-gc.service\n");
        baseline();
        var r = read();

        assertHalf(r, "sched", "resident");
        assertThat(r.out()).contains("source list-timers starts bb-co-gc").doesNotContain("changed since T_c");
    }

    @Test
    void sched_aListedUserTimerEnabled_readsHalf() throws Exception {
        write(fake.resolve("units-user/bb-probe-reap.timer"), "enabled");
        assertHalf(read(), "sched", "resident");
    }

    @Test
    void sched_aListedSystemUnitEnabled_readsHalf() throws Exception {
        extraEnv.put("V1Q_SYSTEM_UNITS", "bb-jdk-update.timer");
        write(fake.resolve("units-system/bb-jdk-update.timer"), "enabled");
        assertHalf(read(), "sched", "resident");
    }

    @Test
    void sched_theBusCannotBeRead_isNeverClosed() throws Exception {
        write(fake.resolve("systemctl-down"), "");
        assertHalf(read(), "sched", "resident");
    }

    @Test
    void sched_aCronLineOfAListedTool_readsHalf_andNamesItsStarterRows() throws Exception {
        write(fake.resolve("crontab"), "# keep\n@reboot setsid -f " + tools.resolve("bb-sockwatch") + "\n");
        var r = read();

        assertFalseNaming(r, "sched", "resident");
        assertThat(r.fence()).containsEntry("sched", "half").containsEntry("resident", "half");
    }

    @Test
    void sched_noCloseInstant_readsHalf_andTheJournalCannotBeRead() throws Exception {
        Files.delete(queue.resolve("CLOSED-V2.since"));
        var r = read();

        assertFalseNaming(r, "sched", "resident");
        assertThat(r.confirm()).containsEntry("sched", "UNREADABLE");
    }

    @Test
    void sched_aSinceFileThatIsNotAnInstant_readsHalf() throws Exception {
        write(queue.resolve("CLOSED-V2.since"), "yesterday\n");
        assertHalf(read(), "sched", "resident");
    }

    @Test
    void sched_aCronCommandInTheJournalSinceTc_keepsTheRowFalse_atEveryLaterRead() throws Exception {
        write(fake.resolve("journal"), (TC + 100) + " (aether) CMD (setsid -f " + tools.resolve("bb-sockwatch") + ")\n");
        var first = read();
        var second = read();

        assertFalseNaming(first, "sched");
        assertFalseNaming(second, "sched");
        assertThat(second.confirm()).containsEntry("sched", "NOT-EMPTY");
        assertThat(second.fence()).containsEntry("sched", "closed");
    }

    @Test
    void sched_aCronCommandBeforeTc_isNotCounted() throws Exception {
        write(fake.resolve("journal"), (TC - 100) + " (aether) CMD (setsid -f " + tools.resolve("bb-sockwatch") + ")\n");
        assertTrue(read());
    }

    @Test
    void sched_aStartOfAListedUnitSinceTc_readsNotEmpty() throws Exception {
        write(fake.resolve("journal"), (TC + 5) + " Started bb-co-gc.service - Docker checkout gc.\n");
        assertFalseNaming(read(), "sched");
    }

    @Test
    void sched_aJournalThatCannotBeRead_isUnreadable_neverEmpty() throws Exception {
        write(fake.resolve("journal-fail"), "");
        var r = read();

        assertFalseNaming(r, "sched");
        assertThat(r.confirm()).containsEntry("sched", "UNREADABLE");
    }

    @Test
    void sched_anOwnUidOnlyJournal_isMarked_andDoesNotTurnTheRowFalseByItself() throws Exception {
        write(fake.resolve("journal-blind"), "");
        var r = read();

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out()).contains("journal=own-uid-only");
    }

    @Test
    void sched_aRunningProcessOfAListedProgram_readsNotEmpty() throws Exception {
        process(930, "bb-co-gc\u0000--once\u0000", "0::/user.slice/session-5.scope");
        var r = read();

        assertFalseNaming(r, "sched");
        assertThat(r.confirm()).containsEntry("sched", "NOT-EMPTY");
    }

    @Test
    void sched_theRestoredState_readsOpen() throws Exception {
        Files.delete(queue.resolve("CLOSED-V2.since"));
        write(fake.resolve("crontab"), "@reboot setsid -f x/bb-sockwatch\n");
        write(home.resolve("work/crontab.pre-s0a"), "@reboot setsid -f x/bb-sockwatch\n");
        write(fake.resolve("units-user/bb-co-gc.timer"), "enabled");
        var r = read();

        assertThat(r.fence()).containsEntry("sched", "open");
        assertThat(r.rc()).isEqualTo(1);
    }

    // ---- resident, routed -------------------------------------------------------------------------------------------------
    @Test
    void resident_aSleepUnderTheArgvOfSockwatch_readsNotEmpty() throws Exception {
        process(940, "bb-sockwatch\u0000600\u0000", "0::/user.slice/session-5.scope");
        var r = read();

        assertFalseNaming(r, "resident");
        assertThat(r.confirm()).containsEntry("resident", "NOT-EMPTY");
    }

    @Test
    void resident_theScriptRunByBashAtItsAbsolutePath_readsNotEmpty() throws Exception {
        process(941, "bash\u0000" + tools.resolve("bb-sockwatch") + "\u0000", "0::/user.slice/session-5.scope");
        assertFalseNaming(read(), "resident");
    }

    @Test
    void resident_aSockwatchInsideTemperSlice_isV2s_andNamesNoRow() throws Exception {
        process(942, "bb-sockwatch\u0000", "0::/temper.slice/temper-job-3.scope");
        assertTrue(read());
    }

    @Test
    void routed_aBbCheckoutByItsAbsolutePath_isReadAtOnce() throws Exception {
        process(950, "bash\u0000" + tools.resolve("bb-checkout") + "\u0000lane\u0000", "0::/user.slice/session-5.scope");
        var r = read();

        assertFalseNaming(r, "routed");
        assertThat(r.confirm()).containsEntry("routed", "NOT-EMPTY");
    }

    @Test
    void routed_aBbCheckoutByRelativeName_isReadAtOnce() throws Exception {
        process(951, "bb-checkout\u0000lane\u0000", "0::/user.slice/session-5.scope");
        assertFalseNaming(read(), "routed");
    }

    @Test
    void routed_aGitReceivePackOfTheProbesRepository_isReadAtOnce() throws Exception {
        process(952, "git-receive-pack\u0000" + home + "/work/probes.git\u0000", "0::/user.slice/session-5.scope");
        assertFalseNaming(read(), "routed");
    }

    @Test
    void routed_aGitReceivePackOfAnotherRepository_isNotRouted() throws Exception {
        process(953, "git-receive-pack\u0000" + home + "/work/other.git\u0000", "0::/user.slice/session-5.scope");
        assertTrue(read());
    }

    @Test
    void routed_aProcessWhoseArgvNamesWorkCoProbe_readsNoRow() throws Exception {
        process(954,
                "bash\u0000-c\u0000sleep 600\u0000git\u0000/home/aether/work/co/probe\u0000",
                "0::/user.slice/session-5.scope");
        assertTrue(read());
    }

    // ---- round 1 (verifier REJECT of 783c71014): each input below is one finding's breaking input ----------------------------------
    // P1: v2's party is the TOP-LEVEL temper.slice; a user unit run with --slice=temper has a cgroup path that merely contains the name
    @Test
    void p1_aReactorInAUserManagersTemperSlice_isNotV2s_readsNotEmpty() throws Exception {
        reactor(900, "0::/user.slice/user-1000.slice/user@1000.service/temper.slice/run-u1.service");
        var r = read();

        assertFalseNaming(r, "offq");
        assertThat(r.confirm()).containsEntry("offq", "NOT-EMPTY");
    }

    @Test
    void p1_aReactorInASliceWhoseNameEndsInTemperSlice_isNotV2s_readsNotEmpty() throws Exception {
        reactor(900, "0::/user.slice/user-1000.slice/user@1000.service/mytemper.slice/run-u2.service");
        assertFalseNaming(read(), "offq");
    }

    @Test
    void p1_aSockwatchInAUserManagersTemperSlice_isNotV2s_readsResidentNotEmpty() throws Exception {
        process(943, "bb-sockwatch\u0000", "0::/user.slice/user-1000.slice/user@1000.service/temper.slice/run-u3.service");
        assertFalseNaming(read(), "resident");
    }

    @Test
    void p1_aProcessInTemperSliceItself_isV2s_andNamesNoRow() throws Exception {
        process(944, "bb-sockwatch\u0000", "0::/temper.slice");
        assertTrue(read());
    }

    // P2: an interpreter's options, and the arguments they take, come before the script
    private void oldCopyRunBy(String... interpreterArgs) throws IOException {
        var cmd = new StringBuilder();

        for (var a : interpreterArgs) {
            cmd.append(a).append('\u0000');
        }
        cmd.append(tools.resolve("bb-build.pre-222")).append('\u0000');
        process(910, cmd.toString(), "0::/user.slice/user-1000.slice/session-5.scope");
    }

    @Test
    void p2_bashWithOOptionAndItsArgument_beforeAnOldCopy_readsNotEmpty() throws Exception {
        oldCopyRunBy("bash", "-o", "pipefail");
        assertFalseNaming(read(), "offq");
    }

    @Test
    void p2_bashWithAPlusOption_beforeAnOldCopy_readsNotEmpty() throws Exception {
        oldCopyRunBy("bash", "+x");
        assertFalseNaming(read(), "offq");
    }

    @Test
    void p2_bashWithBigOOptionAndItsArgument_beforeAnOldCopy_readsNotEmpty() throws Exception {
        oldCopyRunBy("bash", "-O", "extglob");
        assertFalseNaming(read(), "offq");
    }

    @Test
    void p2_bashWithRcfileAndItsArgument_beforeAnOldCopy_readsNotEmpty() throws Exception {
        oldCopyRunBy("bash", "--rcfile", "/dev/null");
        assertFalseNaming(read(), "offq");
    }

    @Test
    void p2_envWithUnsetAndItsArgument_beforeBashAndAnOldCopy_readsNotEmpty() throws Exception {
        oldCopyRunBy("env", "-u", "FOO", "bash");
        assertFalseNaming(read(), "offq");
    }

    @Test
    void p2_bashWithAClusterEndingInO_beforeAnOldCopy_readsNotEmpty() throws Exception {
        oldCopyRunBy("bash", "-eo", "pipefail");
        assertFalseNaming(read(), "offq");
    }

    @Test
    void p2_bashWithDoubleDash_beforeAnOldCopy_readsNotEmpty() throws Exception {
        process(910,
                "bash\u0000--\u0000" + tools.resolve("bb-build.pre-222") + "\u0000",
                "0::/user.slice/user-1000.slice/session-5.scope");
        assertFalseNaming(read(), "offq");
    }

    @Test
    void p2_pythonWithWAndItsArgument_beforeAnOldCopy_readsNotEmpty() throws Exception {
        oldCopyRunBy("python3", "-W", "ignore");
        assertFalseNaming(read(), "offq");
    }

    @Test
    void p2_perlWithISeparatedFromItsDirectory_beforeAnOldCopy_readsNotEmpty() throws Exception {
        oldCopyRunBy("perl", "-I", "/opt/lib");
        assertFalseNaming(read(), "offq");
    }

    @Test
    void p2_rubyWithRAndItsLibrary_beforeAnOldCopy_readsNotEmpty() throws Exception {
        oldCopyRunBy("ruby", "-r", "set");
        assertFalseNaming(read(), "offq");
    }

    @Test
    void p2_pythonDashMWithAModuleName_namesNoRow() throws Exception {
        process(912, "python3\u0000-m\u0000bb-sockwatch\u0000", "0::/user.slice/session-5.scope");
        assertTrue(read());
    }

    @Test
    void p2_perlDashEWithACommandString_namesNoRow() throws Exception {
        process(913, "perl\u0000-e\u0000bb-sockwatch\u0000", "0::/user.slice/session-5.scope");
        assertTrue(read());
    }

    @Test
    void p2_rubyDashEWithACommandString_namesNoRow() throws Exception {
        process(914, "ruby\u0000-e\u0000bb-sockwatch\u0000", "0::/user.slice/session-5.scope");
        assertTrue(read());
    }

    @Test
    void p2_bashDashCWithAClusterAndACommandString_namesNoRow() throws Exception {
        process(911, "bash\u0000-xc\u0000bb-sockwatch\u0000", "0::/user.slice/session-5.scope");
        assertTrue(read());
    }

    // P3: sshd matches option names case-insensitively, and reads authorized_keys2 as well
    @Test
    void p3_anUppercaseCommandKey_isAForcedCommand_readsHalf() throws Exception {
        Files.writeString(home.resolve(".ssh/authorized_keys"),
                          "command=\"exec ~/.temper/bin/worker-launch\" ssh-ed25519 AAAA0 worker\n"
                         + "COMMAND=\"TEMPER_WORKER_HOME=/home/aether/lane7/.temper exec /home/aether/lane7/.temper/bin/worker-launch\" ssh-ed25519 AAAA1 other\n");
        var r = read();

        assertFalseNaming(r, "accept");
        assertThat(r.fence()).containsEntry("accept", "half");
    }

    @Test
    void p3_aMixedCaseCommandAfterRestrict_isAForcedCommand_readsHalf() throws Exception {
        Files.writeString(home.resolve(".ssh/authorized_keys"),
                          "command=\"exec ~/.temper/bin/worker-launch\" ssh-ed25519 AAAA0 worker\n"
                         + "restrict,Command=\"exec /home/aether/lane7/.temper/bin/worker-launch\" ssh-ed25519 AAAA1 other\n");
        assertHalf(read(), "accept");
    }

    @Test
    void p3_aKeyInAuthorizedKeys2_isReadToo_readsHalf() throws Exception {
        write(home.resolve(".ssh/authorized_keys2"),
              "command=\"TEMPER_WORKER_HOME=/home/aether/lane7/.temper exec /home/aether/lane7/.temper/bin/worker-launch\" ssh-ed25519 AAAA1 other\n");
        assertHalf(read(), "accept");
    }

    @Test
    void p3_anAbsentAuthorizedKeys2_isNotAFinding() throws Exception {
        assertThat(Files.exists(home.resolve(".ssh/authorized_keys2"))).isFalse();
        assertTrue(read());
    }

    // P4: ~/tools, ~/.temper/jobs and the queue's two directories may be symlinks; find does not enter a symlink named on its command line
    private void symlinked(Path link, String realName) throws IOException {
        var real = dir.resolve(realName);

        Files.createDirectories(real.getParent());
        Files.setPosixFilePermissions(link, PosixFilePermissions.fromString("rwxr-xr-x"));   // a directory's `..` entry changes with a move
        Files.move(link, real);
        Files.createSymbolicLink(link, real);
    }

    @Test
    void p4_aSymlinkedToolsDirectoryWithNothingNew_readsTrue() throws Exception {
        symlinked(tools, "realtools");
        assertTrue(read());
    }

    @Test
    void p4_anExecutableAddedAfterTheSnapshot_toASymlinkedToolsDirectory_readsHalf() throws Exception {
        symlinked(tools, "realtools");
        Thread.sleep(60);
        write(dir.resolve("realtools/new-tool"), "#!/usr/bin/env bash\n");
        Files.setPosixFilePermissions(dir.resolve("realtools/new-tool"), PosixFilePermissions.fromString("rwxr-xr-x"));
        var r = read();

        assertFalseNaming(r, "offq");
        assertThat(r.fence()).containsEntry("offq", "half");
    }

    @Test
    void p4_anOldCopyNotInTheSnapshot_inASymlinkedToolsDirectory_readsHalf() throws Exception {
        symlinked(tools, "realtools");
        write(dir.resolve("realtools/bb-queue.bak-9"), "x\n");
        snapshotNewerThanEveryFile();
        Files.setPosixFilePermissions(dir.resolve("realtools/bb-queue.bak-9"), PosixFilePermissions.fromString("rwxr-xr-x"));
        assertHalf(read(), "offq");
    }

    @Test
    void p4_aClosedV2FileLeftInASymlinkedToolsDirectory_isNotOpen() throws Exception {
        var snapshot = Files.readString(queue.resolve("CLOSED-V2.noexec"));

        Files.delete(queue.resolve("CLOSED-V2.noexec"));
        write(queue.resolve("CLOSED-V2.noexec.reopened"), snapshot);
        for (var listed : List.of("bb-build.bak-111", "bb-build.pre-222", "old-helper.sh")) {
            Files.setPosixFilePermissions(tools.resolve(listed), PosixFilePermissions.fromString("rwxr-xr-x"));
        }
        symlinked(tools, "realtools");
        write(dir.resolve("realtools/bb-build-direct.closed-v2"), "x\n");
        var r = read();

        assertThat(r.fence()).containsEntry("offq", "half");
    }

    @Test
    void p4_aUnitMarkerWithNoRc_underASymlinkedJobsDirectory_readsNotEmpty() throws Exception {
        write(dir.resolve("realjobs/17/units/u1/.temper/marker"), "123\n");
        Files.createDirectories(home.resolve(".temper"));
        Files.createSymbolicLink(home.resolve(".temper/jobs"), dir.resolve("realjobs"));
        assertFalseNaming(read(), "units");
    }

    @Test
    void p4_aTicketInASymlinkedWaitingDirectory_readsNotEmpty() throws Exception {
        symlinked(queue.resolve("waiting"), "realwaiting");
        write(dir.resolve("realwaiting/t9"), "id=x\n");
        lock(dir.resolve("realwaiting"));
        var r = read();

        assertFalseNaming(r, "queue");
        assertThat(r.confirm()).containsEntry("queue", "NOT-EMPTY");
    }

    // P5: git resolves `work/probes` to `work/probes.git`; ssh hands the path as the pusher spelled it
    @Test
    void p5_aGitReceivePackOfTheProbesRepositoryWithoutTheGitSuffix_isReadAtOnce() throws Exception {
        process(960, "git-receive-pack\u0000" + home + "/work/probes\u0000", "0::/user.slice/session-5.scope");
        assertFalseNaming(read(), "routed");
    }

    @Test
    void p5_aGitReceivePackOfARelativeProbesPath_isReadAtOnce() throws Exception {
        process(961, "git-receive-pack\u0000work/probes\u0000", "0::/user.slice/session-5.scope");
        assertFalseNaming(read(), "routed");
    }

    @Test
    void p5_aGitReceivePackOfATildeProbesPath_isReadAtOnce() throws Exception {
        process(962, "git-receive-pack\u0000~/work/probes\u0000", "0::/user.slice/session-5.scope");
        assertFalseNaming(read(), "routed");
    }

    @Test
    void p5_aGitReceivePackOfAQuotedProbesPathWithASlash_isReadAtOnce() throws Exception {
        process(963, "git-receive-pack\u0000'" + home + "/work/probes/'\u0000", "0::/user.slice/session-5.scope");
        assertFalseNaming(read(), "routed");
    }

    @Test
    void p5_aGitReceivePackOfASymlinkToTheProbesRepository_isReadAtOnce() throws Exception {
        Files.createDirectories(home.resolve("work/probes.git"));
        Files.createSymbolicLink(home.resolve("work/alias.git"), home.resolve("work/probes.git"));
        process(964, "git-receive-pack\u0000" + home + "/work/alias\u0000", "0::/user.slice/session-5.scope");
        assertFalseNaming(read(), "routed");
    }

    @Test
    void p5_aGitReceivePackOfATildeSpelledSymlinkToTheProbesRepository_isReadAtOnce() throws Exception {
        Files.createDirectories(home.resolve("work/probes.git"));
        Files.createSymbolicLink(home.resolve("work/alias.git"), home.resolve("work/probes.git"));
        process(967, "git-receive-pack\u0000~/work/alias\u0000", "0::/user.slice/session-5.scope");
        assertFalseNaming(read(), "routed");
    }

    @Test
    void p5_aGitReceivePackOfARelativeSymlinkToTheProbesRepository_isReadAtOnce() throws Exception {
        Files.createDirectories(home.resolve("work/probes.git"));
        Files.createSymbolicLink(home.resolve("work/alias.git"), home.resolve("work/probes.git"));
        process(968, "git-receive-pack\u0000work/alias\u0000", "0::/user.slice/session-5.scope");
        assertFalseNaming(read(), "routed");
    }

    @Test
    void p5_aGitReceivePackOfAnotherRepositoryWithoutTheGitSuffix_isNotRouted() throws Exception {
        Files.createDirectories(home.resolve("work/probes.git"));
        process(965, "git-receive-pack\u0000" + home + "/work/probes-other\u0000", "0::/user.slice/session-5.scope");
        assertTrue(read());
    }

    // P6: an argv element may hold a newline; the second pass over a process's argv must not stop at it
    @Test
    void p6_aNewlineInAnArgvElementBeforeJar_stillReadsTheWorkerRunCopy() throws Exception {
        process(970,
                "java\u0000-Dx=a\nb\u0000-jar\u0000/home/aether/acc-probe/.temper/run/worker-probe.1.jar\u0000",
                "0::/user.slice/session-5.scope");
        var r = read();

        assertFalseNaming(r, "accept");
        assertThat(r.confirm()).containsEntry("accept", "NOT-EMPTY");
    }

    @Test
    void p6_aNewlineInTheLiveHomesWorkerArgv_stillReadsResident() throws Exception {
        process(971,
                "java\u0000-Dx=\n\u0000-jar\u0000" + home + "/.temper/run/worker-1.2.3.4.jar\u0000",
                "0::/user.slice/session-5.scope");
        assertFalseNaming(read(), "resident");
    }

    @Test
    void p6_aNewlineInAnArgvElementBeforeAReceivePackOfProbes_stillReadsRouted() throws Exception {
        process(972,
                "git\u0000-c\u0000a=b\nc\u0000receive-pack\u0000" + home + "/work/probes.git\u0000",
                "0::/user.slice/session-5.scope");
        assertFalseNaming(read(), "routed");
    }

    // ---- work that is not v1 ----------------------------------------------------------------------------------------------
    @Test
    void notV1_aSetsidSleep_aTransientUserUnit_andAPersistentOne_changeNoRow() throws Exception {
        process(960, "sleep\u0000600\u0000", "0::/user.slice/user-1000.slice/session-5.scope");
        process(961,
                "sleep\u0000600\u0000",
                "0::/user.slice/user-1000.slice/user@1000.service/app.slice/temper-lq-probe.service");
        process(962, "sleep\u0000600\u0000", "0::/user.slice/user-1000.slice/user@1000.service/app.slice/keepme.service");
        assertTrue(read());
    }

    @Test
    void notV1_aHandDockerRunWithoutATemperJobLabel_changesNoRow() throws Exception {
        write(fake.resolve("docker-system"), "");
        assertTrue(read());
    }

    @Test
    void theCallersDockerHost_isNeverRead() throws Exception {
        extraEnv.put("DOCKER_HOST", "unix:///poison/docker.sock");
        container("running", "temper.job=0,temper.instance=temper");
        assertFalseNaming(read(), "units");
    }

    // ---- harness ----------------------------------------------------------------------------------------------------------
    private boolean isTrue(Read r) {
        return r.rc() == 0 && "v1_quiet=true".equals(r.verdict());
    }

    private void assertTrue(Read r) {
        assertThat(isTrue(r)).as(r.out()).isTrue();
    }

    private void assertHalf(Read r, String... rows) {
        assertFalseNaming(r, rows);
        assertThat(r.fence().get(rows[0])).isEqualTo("half");
    }

    private void assertFalseNaming(Read r, String... rows) {
        assertThat(r.rc()).as(r.out()).isEqualTo(1);
        assertThat(r.verdict()).as(r.out()).startsWith("v1_quiet=false rows: ");
        assertThat(new TreeSet<>(List.of(r.verdict().substring("v1_quiet=false rows: ".length()).split(",")))).as(r.out())
                  .isEqualTo(new TreeSet<>(List.of(rows)));
    }

    private Read read() throws Exception {
        var env = new HashMap<String, String>();

        env.put("HOME", home.toString());
        env.put("PATH", bin + ":/usr/local/bin:/usr/bin:/bin");
        env.put("FAKE", fake.toString());
        env.put("V1Q_PROC", proc.toString());
        env.put("V1Q_V2_DOCKER_SOCK",
                dir.resolve("absent-v2.sock").toString());
        env.put("BB_TEST_PS",
                fake.resolve("ps").toString());
        env.put("BB_TEST_DOCKER_PS",
                fake.resolve("docker-ps").toString());
        env.put("TZ", "UTC");
        env.put("V1Q_ETC_CRONTAB", fake.resolve("etc-crontab").toString());
        env.put("V1Q_ETC_CROND", fake.resolve("etc-cron.d").toString());
        env.putAll(extraEnv);
        var o = BbFixtures.run(List.of("bash", "-s"), env, dir, Files.readString(SCRIPT, StandardCharsets.UTF_8));
        var fence = new LinkedHashMap<String, String>();
        var confirm = new LinkedHashMap<String, String>();
        var m = ROW.matcher(o.stdout());

        while (m.find()) {
            fence.put(m.group(1), m.group(2));
            confirm.put(m.group(1), m.group(3));
        }

        var lines = o.stdout().strip().split("\n");

        return new Read(o.rc(),
                        o.stdout() + o.stderr(),
                        fence,
                        confirm,
                        lines[lines.length - 1]);
    }

    /// The baseline made at T_c from the five sources as they now stand: `<md5> <name>`, the forms of the baseline generator
    /// (V5-sched-src.sh: cron.d as `== <path>` plus each file, list-timers as its sorted `unit activates` pairs).
    private void baseline() throws IOException {
        var cron = fake.resolve("crontab");
        var forms = new LinkedHashMap<String, String>();

        forms.put("crontab-l", Files.exists(cron) ? Files.readString(cron) : "");
        forms.put("etc-crontab", Files.readString(fake.resolve("etc-crontab")));
        var crond = new StringBuilder();

        try (var s = Files.list(fake.resolve("etc-cron.d"))) {
            for (var f : s.sorted().toList()) {
                crond.append("== ").append(f).append("\n").append(Files.readString(f));
            }
        }

        forms.put("etc-cron.d", crond.toString());
        var pairs = new ArrayList<String>();

        for (var l : Files.readString(fake.resolve("list-timers")).split("\n")) {
            var f = l.trim().split("\\s+");

            if (f.length >= 2) {
                pairs.add(f[f.length - 2] + " " + f[f.length - 1]);
            }
        }

        java.util.Collections.sort(pairs);
        forms.put("list-timers", pairs.isEmpty() ? "" : String.join("\n", pairs) + "\n");
        forms.put("atq", Files.readString(fake.resolve("atq")));
        var out = new StringBuilder();

        forms.forEach((n, f) -> out.append(BbFixtures.md5(f.getBytes(StandardCharsets.UTF_8))).append(' ').append(n).append('\n'));
        write(queue.resolve("CLOSED-V2.sched"), out.toString());
    }

    private void shim(String name, String body) throws IOException {
        var f = bin.resolve(name);

        write(f, body);
        Files.setPosixFilePermissions(f, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private static void lock(Path d) throws IOException {
        Files.setPosixFilePermissions(d, PosixFilePermissions.fromString("r-xr-xr-x"));
    }

    /// A ticket file placed in a locked directory, the way root can.
    private void place(Path file) throws IOException {
        var parent = file.getParent();

        Files.setPosixFilePermissions(parent, PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.writeString(file, "id=x\n");
        lock(parent);
    }

    private void container(String state, String labels) throws IOException {
        var id = String.format("%064x", ++containers);

        Files.writeString(fake.resolve("docker-system"),
                          Files.readString(fake.resolve("docker-system"))
                         + "{\"ID\":\"" + id
                         + "\",\"Names\":\"temper-" + containers
                         + "-u\",\"State\":\"" + state
                         + "\",\"Labels\":\"" + labels
                         + "\"}\n");
    }

    private void process(int pid, String cmdline, String cgroup) throws IOException {
        write(proc.resolve((PID_BASE + pid) + "/cmdline"), cmdline);
        write(proc.resolve((PID_BASE + pid) + "/cgroup"), cgroup + "\n");
    }

    /// A maven launcher the queue did not start: one `ps` line, the `/proc` files `offqueue_reactors` reads, and a cwd.
    private void reactor(int pid, String cgroup) throws IOException {
        var cwd = Files.createDirectories(home.resolve("work/co/probe"));

        process(pid,
                "java\u0000-classpath\u0000x\u0000org.codehaus.plexus.classworlds.launcher.Launcher\u0000clean\u0000",
                cgroup);
        Files.createSymbolicLink(proc.resolve((PID_BASE + pid) + "/cwd"), cwd);
        write(proc.resolve((PID_BASE + pid) + "/stat"),
              (PID_BASE + pid) + " (java) S 1 1 1 0 -1 4194560 100 0 0 0 1 1 0 0 20 0 1 0 5000 1 1\n");
        Files.writeString(fake.resolve("ps"),
                          Files.readString(fake.resolve("ps")) + (PID_BASE + pid)
                         + " 1 2048 /usr/bin/java -classpath x org.codehaus.plexus.classworlds.launcher.Launcher clean\n");
    }

    /// A surefire fork of a reactor: a child that carries no creator mark of its own.
    private void fork(int pid, String cmdline) throws IOException {
        process(pid, cmdline, "0::/user.slice/user-1000.slice/session-5.scope");
        Files.writeString(fake.resolve("ps"),
                          Files.readString(fake.resolve("ps")) + (PID_BASE + pid)
                         + " " + (PID_BASE + 900)
                         + " 1024 java -jar surefirebooter.jar\n");
    }

    /// Every file under HOME with its mode, size and mtime: an evaluator that reads must leave this unchanged.
    private List<String> tree() throws IOException {
        var out = new ArrayList<String>();

        try (Stream<Path> s = Files.walk(home)) {
            for (var p : (Iterable<Path>) s::iterator) {
                out.add(home.relativize(p)
                       + " " + PosixFilePermissions.toString(Files.getPosixFilePermissions(p))
                       + " " + (Files.isDirectory(p)
                                ? 0
                                : Files.size(p))
                       + " " + Files.getLastModifiedTime(p));
            }
        }

        return out;
    }
}
