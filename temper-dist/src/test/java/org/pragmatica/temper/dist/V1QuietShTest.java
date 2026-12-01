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


/// temper v2 stage S0A, `ops/bb/v1-quiet.sh` as CTO ruling C-J4 restated it: every fence is a closed set read by EFFECT and compared
/// with its T_c baseline; anything new or changed is not quiet, and the read names the fence and the item. One fixture host (a fake
/// HOME, a fake `/proc`, PATH shims for docker, systemctl, crontab and journalctl) has its baselines written by the script's own
/// `--baseline` writer (the same code as the reader) and then reads `v1_quiet=true`; each fence then goes false alone, and the read
/// must be false AND name that fence (and no other).
///
/// No row here recognises v1 by the text of a launch: argv, option keys, slice names and file names are never read, so each bypass of
/// the verifier's round (S1, P1-P6, keys2) is a fixture that reads NOT quiet because it is NEW, whatever its spelling.
///
/// Acceptance arms of S0A.md that need cloudbb-10 itself (V11) are not here: a real container, a real timer, a real cron run.
class V1QuietShTest {
    private static final Path SCRIPT = BbFixtures.OPS_BB.resolve("v1-quiet.sh");
    private static final List<String> SETS = List.of("entrances", "keys", "procs", "containers", "routes");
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
    int me;
    int containers;
    final Map<String, String> extraEnv = new HashMap<>();

    @BeforeEach
    void closedHost() throws Exception {
        assumeTrue(BbFixtures.linux());
        me = (Integer) Files.getAttribute(dir, "unix:uid");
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
        write(fake.resolve("docker-system"), "");
        write(proc.resolve("sys/kernel/random/boot_id"), "11111111-2222-3333-4444-555555555555\n");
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
        write(fake.resolve("user-units"),
              "dbus.socket loaded active running D-Bus User Message Bus Socket\n"
             + "app.slice loaded active active Slice /app\n");
        write(fake.resolve("user-unitfiles"), "dbus.socket static -\napp.slice static -\n");
        write(fake.resolve("units-user/bb-co-gc.timer"), "disabled");
        write(fake.resolve("units-user/bb-co-gc-pressure.timer"), "disabled");
        shim("docker",
             """
                      #!/bin/bash
                      [ "$1" = -H ] || { echo "no -H: the caller's DOCKER_HOST would be used" >&2; exit 125; }
                      [ "$2" = unix:///var/run/docker.sock ] || { echo "wrong daemon $2" >&2; exit 125; }
                      [ ! -e "$FAKE/docker-down" ] || { echo "Cannot connect to the Docker daemon" >&2; exit 1; }
                      shift 2
                      [ "$1" = ps ] || { echo "not ps: $1" >&2; exit 125; }
                      shift
                      all=0; trunc=1
                      while [ $# -gt 0 ]; do case $1 in -a) all=1 ;; --no-trunc) trunc=0 ;; --format) shift ;; esac; shift; done
                      while read -r cid cst; do
                        [ -n "$cid" ] || continue
                        [ $all = 1 ] || [ "$cst" = running ] || continue
                        [ $trunc = 0 ] || cid=${cid:0:12}
                        echo "$cid $cst"
                      done < "$FAKE/docker-system"
                      exit 0
                      """);
        shim("systemctl",
             """
                      #!/bin/bash
                      scope=system; if [ "$1" = --user ]; then scope=user; shift; fi
                      types=""; for a in "$@"; do case $a in --type=*) types=${a#--type=} ;; esac; done
                      typed() { [ -z "$types" ] && { cat "$1"; return; }; while read -r l; do t=${l%% *}; t=${t##*.}; case ",$types," in *",$t,"*) echo "$l" ;; esac; done < "$1"; }
                      if [ "$1" = list-units ]; then [ ! -e "$FAKE/units-fail" ] || exit 1; typed "$FAKE/user-units"; exit 0; fi
                      if [ "$1" = list-unit-files ]; then [ ! -e "$FAKE/unitfiles-fail" ] || exit 1; typed "$FAKE/user-unitfiles"; exit 0; fi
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
        schedBaseline();
        baselines();
        lock(queue.resolve("waiting"));
        lock(queue.resolve("running"));
    }

    @AfterEach
    void unlock() throws IOException {
        for (var d : List.of(queue.resolve("waiting"), queue.resolve("running"))) {
            if (Files.exists(d)) {
                Files.setPosixFilePermissions(d, PosixFilePermissions.fromString("rwxr-xr-x"));
            }
        }
    }

    // ---- the closed host reads true; the writer ---------------------------------------------------------------------------
    @Test
    void aClosedQuietHost_readsTrue_nameingEveryRow_andWritesNothing() throws Exception {
        var before = tree();
        var r = read();

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.verdict()).isEqualTo("v1_quiet=true");
        assertThat(r.fence().keySet()).containsExactly("queue", "offq", "sched", "entrances", "keys", "procs", "routes", "units", "routed");
        assertThat(r.fence()).containsEntry("queue", "closed")
                  .containsEntry("offq", "closed")
                  .containsEntry("sched", "closed")
                  .containsEntry("entrances", "closed")
                  .containsEntry("keys", "closed")
                  .containsEntry("procs", "closed")
                  .containsEntry("routes", "closed")
                  .containsEntry("units", "offhost")
                  .containsEntry("routed", "offhost");
        assertThat(r.confirm().values()).containsOnly("empty", "n/a");
        assertThat(tree()).as("the evaluator reads only: the default mode is read-only").isEqualTo(before);
    }

    @Test
    void writer_writesTheFiveBaselines_readOnly_withTheirHeaders_andTheRecordsOfTheFixture() throws Exception {
        for (var s : SETS) {
            var f = queue.resolve("CLOSED-V2." + s);

            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(f))).as(s).isEqualTo("r--r--r--");
            assertThat(Files.readAllLines(f).get(0)).as(s).startsWith("# v1-quiet baseline " + s + " v1 host=").contains(" at=");
        }

        assertThat(Files.readString(queue.resolve("CLOSED-V2.entrances")))
                  .containsPattern(" 755 \\d+ " + BbFixtures.md5(tools.resolve("bb-build")) + " " + Pattern.quote(tools.resolve("bb-build").toString()) + "\n");
        assertThat(Files.readString(queue.resolve("CLOSED-V2.keys")))
                  .contains(BbFixtures.md5(home.resolve(".ssh/authorized_keys")) + " " + home.resolve(".ssh/authorized_keys") + "\n")
                  .contains("absent " + home.resolve(".ssh/authorized_keys2") + "\n");
        assertThat(Files.readString(queue.resolve("CLOSED-V2.procs"))).contains("unit dbus.socket loaded active running\n")
                  .contains("unitfile app.slice static\n");
        assertThat(Files.readString(queue.resolve("CLOSED-V2.sched"))).as("C-J1's baseline is kept, never rewritten by the writer").contains(" crontab-l\n");
    }

    @Test
    void writer_schedBaselineItWrites_isNotAChangedEntranceOnTheNextRead() throws Exception {
        deleteBaselines();
        Files.delete(queue.resolve("CLOSED-V2.sched"));
        var w = run("--baseline");

        assertThat(w.rc()).as(w.out()).isZero();
        assertThat(w.out()).contains("wrote " + queue.resolve("CLOSED-V2.sched"));
        var r = read();

        assertThat(r.fence()).as(r.out()).containsEntry("entrances", "closed");
    }

    @Test
    void writer_refusesWhenABaselineExists_andChangesNothing() throws Exception {
        var before = tree();
        var w = run("--baseline");

        assertThat(w.rc()).as(w.out()).isEqualTo(3);
        assertThat(w.out()).contains("refused").contains("CLOSED-V2.keys exists");
        assertThat(tree()).isEqualTo(before);
    }

    @Test
    void writer_refusesWhenAFenceCannotBeRead_andWritesNoBaseline() throws Exception {
        for (var s : SETS) {
            Files.delete(queue.resolve("CLOSED-V2." + s));
        }

        write(fake.resolve("docker-down"), "");
        var w = run("--baseline");

        assertThat(w.rc()).as(w.out()).isEqualTo(3);
        assertThat(w.out()).contains("refused: containers: ");
        for (var s : SETS) {
            assertThat(queue.resolve("CLOSED-V2." + s)).as(s).doesNotExist();
        }
    }

    @Test
    void writer_refusesAToolsFileItCannotRead_andWritesNoBaseline() throws Exception {
        assumeTrue(me != 0);
        for (var s : SETS) {
            Files.delete(queue.resolve("CLOSED-V2." + s));
        }

        Files.setPosixFilePermissions(tools.resolve("bb-queue"), PosixFilePermissions.fromString("--x------"));
        var w = run("--baseline");

        assertThat(w.rc()).as(w.out()).isEqualTo(3);
        assertThat(w.out()).contains("refused: entrances: a file under ~/tools cannot be read");
        assertThat(queue.resolve("CLOSED-V2.entrances")).doesNotExist();
    }

    @Test
    void anArgumentOtherThanBaseline_isUsage() throws Exception {
        var w = run("--rewrite");

        assertThat(w.rc()).isEqualTo(2);
        assertThat(w.out()).contains("usage: v1-quiet.sh [--baseline]");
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

        assertFalseNaming(r, "queue", "entrances");
        assertThat(r.confirm()).containsEntry("queue", "NOT-EMPTY");
        assertThat(r.fence()).containsEntry("queue", "closed");
    }

    @Test
    void queue_aTicketInRunning_isInFlight() throws Exception {
        place(queue.resolve("running/t2"));
        assertFalseNaming(read(), "queue", "entrances");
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

    // ---- offq: the listed snapshot and the ~/tools closure (an executable added or changed is also entrances') ----------------
    @Test
    void offq_aFileAddedUnderTools_afterTheSnapshot_readsHalf_whateverItsMode() throws Exception {
        exec(tools.resolve("new-tool"), "#!/usr/bin/env bash\n");
        var r = read();

        assertFalseNaming(r, "offq", "entrances");
        assertThat(r.fence()).containsEntry("offq", "half").containsEntry("entrances", "half");
        assertNames(r, "offq", "new-tool");
        assertNames(r, "entrances", "new-tool");
    }

    @Test
    void offq_aPlainFileUnderToolsThatIsNotExecutable_readsHalf() throws Exception {
        write(tools.resolve("notes.txt"), "x\n");
        var r = read();

        assertHalf(r, "offq", "entrances");
        assertNames(r, "offq", "notes.txt");
    }

    @Test
    void offq_anOldCopyNotInTheSnapshot_readsHalf() throws Exception {
        exec(tools.resolve("bb-queue.bak-9"), "x\n");
        assertHalf(read(), "offq", "entrances");
    }

    @Test
    void offq_aSnapshotFileRestoredToExecutable_readsHalf() throws Exception {
        Files.setPosixFilePermissions(tools.resolve("old-helper.sh"), PosixFilePermissions.fromString("rwxr-xr-x"));
        assertHalf(read(), "offq", "entrances");
    }

    @Test
    void offq_aSnapshotFileWithAnotherMd5_readsHalf() throws Exception {
        Files.writeString(tools.resolve("old-helper.sh"), "changed\n");
        assertHalf(read(), "offq", "entrances");
    }

    @Test
    void offq_aSnapshotFileMissing_readsHalf() throws Exception {
        Files.delete(tools.resolve("bb-build.bak-111"));
        assertHalf(read(), "offq");
    }

    @Test
    void offq_bbBuildDirectPresent_readsHalf() throws Exception {
        exec(tools.resolve("bb-build-direct"), "#!/usr/bin/env bash\n");
        assertHalf(read(), "offq", "entrances");
    }

    // restates offq_anInstalledBbBuildWithoutTheRefusal (a grep of the file for `closed_v2`): the effect is that an installed tool
    // changed since T_c, whatever it says; its record's md5 differs, so entrances names it
    @Test
    void entrances_anInstalledToolWhoseContentChangedAfterTc_readsHalf_whateverItContains() throws Exception {
        Files.writeString(tools.resolve("bb-build"), "#!/usr/bin/env bash\n# closed_v2 refusal present, a different file\n");
        var r = read();

        assertHalf(r, "entrances");
        assertNames(r, "entrances", "bb-build");
    }

    @Test
    void offq_noSnapshot_readsHalf() throws Exception {
        Files.delete(queue.resolve("CLOSED-V2.noexec"));
        assertHalf(read(), "offq");
    }

    @Test
    void offq_aMalformedSnapshot_readsHalf() throws Exception {
        write(queue.resolve("CLOSED-V2.noexec"), "755 nothex old-helper.sh\n");
        assertHalf(read(), "offq", "entrances");
    }

    @Test
    void offq_noEntrancesBaseline_cannotReadTheToolsClosure() throws Exception {
        Files.delete(queue.resolve("CLOSED-V2.entrances"));
        var r = read();

        assertFalseNaming(r, "offq", "entrances");
        assertThat(r.out()).contains("no entrances baseline");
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

    // P4, restated: ~/tools, ~/.temper/jobs and the queue's two directories may be symlinks
    @Test
    void p4_aSymlinkedToolsDirectoryWithNothingNew_readsTrue() throws Exception {
        symlinked(tools, "realtools");
        rebaseline();
        assertTrue(read());
    }

    @Test
    void p4_anExecutableAddedToASymlinkedToolsDirectory_readsHalf() throws Exception {
        symlinked(tools, "realtools");
        rebaseline();
        exec(dir.resolve("realtools/new-tool"), "#!/usr/bin/env bash\n");
        assertHalf(read(), "offq", "entrances");
    }

    @Test
    void p4_anOldCopyNotInTheSnapshot_inASymlinkedToolsDirectory_readsHalf() throws Exception {
        symlinked(tools, "realtools");
        rebaseline();
        exec(dir.resolve("realtools/bb-queue.bak-9"), "x\n");
        assertHalf(read(), "offq", "entrances");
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
        assertFalseNaming(read(), "units", "entrances");
    }

    @Test
    void p4_aTicketInASymlinkedWaitingDirectory_readsNotEmpty() throws Exception {
        symlinked(queue.resolve("waiting"), "realwaiting");
        write(dir.resolve("realwaiting/t9"), "id=x\n");
        lock(dir.resolve("realwaiting"));
        var r = read();

        assertFalseNaming(r, "queue", "entrances");
        assertThat(r.confirm()).containsEntry("queue", "NOT-EMPTY");
    }

    // ---- entrances: every executable aether controls, found by effect (C-J4 1) ---------------------------------------------
    @Test
    void entrances_anExecutableUnderAnyNameAnywhereUnderTheRoots_readsHalf_namingTheFenceAndTheItem() throws Exception {
        exec(home.resolve("work/co/plain-name"), "#!/bin/sh\necho hi\n");
        var r = read();

        assertHalf(r, "entrances");
        assertNames(r, "entrances", "work/co/plain-name");
    }

    // C-J4 (i): an executable under a NEW hidden subdirectory, reached through a symlink that existed at T_c
    @Test
    void entrances_anExecutableUnderANewHiddenSubdirReachedViaASymlink_readsHalf() throws Exception {
        Files.createDirectories(dir.resolve("ext"));
        Files.createSymbolicLink(home.resolve("ext"), dir.resolve("ext"));
        rebaseline();
        assertTrue(read());
        exec(dir.resolve("ext/.cache/.run/x"), "#!/bin/sh\n");
        var r = read();

        assertHalf(r, "entrances");
        assertNames(r, "entrances", "ext/.cache/.run/x");
    }

    @Test
    void entrances_anExecutableUnderANewHiddenSubdir_readsHalf() throws Exception {
        exec(home.resolve(".hidden/.deeper/z"), "#!/bin/sh\n");
        assertHalf(read(), "entrances");
    }

    @Test
    void entrances_aNonExecutableFileMadeExecutableAfterTc_readsHalf() throws Exception {
        write(home.resolve("work/script.txt"), "#!/bin/sh\n");
        rebaseline();
        assertTrue(read());
        x(home.resolve("work/script.txt"));
        assertHalf(read(), "entrances");
    }

    @Test
    void entrances_anExecutableChangedAfterTc_readsHalf_andOneUnchangedOrGoneDoesNot() throws Exception {
        exec(home.resolve("work/gone"), "#!/bin/sh\n");
        rebaseline();
        assertTrue(read());
        Files.delete(home.resolve("work/gone"));
        assertThat(isTrue(read())).as("a record gone since T_c starts nothing").isTrue();
        Files.writeString(tools.resolve("bb-queue"), "#!/usr/bin/env bash\necho changed\n");
        assertHalf(read(), "entrances");
    }

    // ---- entrances, C-J4.1: EVERY regular file, identity (path, dev:ino, ctime, mode, size), md5 only under ~/tools -------------
    // `bash <copy>` and `java -jar <copy>` run a file that is not executable (P2): the set is not the executables
    @Test
    void entrances_aNonExecutableFileAddedAfterTc_readsHalf_namingTheFenceAndTheItem() throws Exception {
        write(home.resolve("work/data.txt"), "plain\n");
        var r = read();

        assertHalf(r, "entrances");
        assertNames(r, "entrances", "work/data.txt");
    }

    @Test
    void entrances_aNonExecutableCopyOfBbBuild_readsHalf() throws Exception {
        write(home.resolve("work/co/c1/bb-build.copy"), TOOL_BB_BUILD);
        var r = read();

        assertHalf(r, "entrances");
        assertNames(r, "entrances", "work/co/c1/bb-build.copy");
    }

    // the content changes, the mode and the size do not: only the kernel-set ctime moves
    @Test
    void entrances_contentRewrittenInPlaceKeepingModeAndSize_readsHalf() throws Exception {
        write(home.resolve("work/data.txt"), "aaaa\n");
        rebaseline();
        assertTrue(read());
        Files.writeString(home.resolve("work/data.txt"), "bbbb\n");
        var r = read();

        assertHalf(r, "entrances");
        assertNames(r, "entrances", "work/data.txt");
    }

    // mtime is the caller's to set; ctime is not: the touched file has the same content, mode, size and (rewound) mtime
    @Test
    void entrances_anExistingFileTouchedWithMtimeRewound_readsHalf() throws Exception {
        var f = home.resolve("work/stable");

        exec(f, "#!/bin/sh\n");
        var before = Files.getLastModifiedTime(f);

        rebaseline();
        assertTrue(read());
        Files.setLastModifiedTime(f, java.nio.file.attribute.FileTime.fromMillis(before.toMillis() - 86_400_000L));
        var r = read();

        assertHalf(r, "entrances");
        assertNames(r, "entrances", "work/stable");
    }

    @Test
    void entrances_aNonExecutableUnderANewHiddenSubdirReachedViaASymlink_readsHalf() throws Exception {
        Files.createDirectories(dir.resolve("ext"));
        Files.createSymbolicLink(home.resolve("ext"), dir.resolve("ext"));
        rebaseline();
        assertTrue(read());
        write(dir.resolve("ext/.cache/.run/data"), "x\n");
        var r = read();

        assertHalf(r, "entrances");
        assertNames(r, "entrances", "ext/.cache/.run/data");
    }

    @Test
    void entrances_aFileReachedOnlyThroughASymlinkToAFileOutsideTheRoots_isFollowed() throws Exception {
        write(dir.resolve("outside/payload.sh"), "echo one\n");
        Files.createSymbolicLink(home.resolve("work/link-to-payload"), dir.resolve("outside/payload.sh"));
        rebaseline();
        assertTrue(read());
        Files.writeString(dir.resolve("outside/payload.sh"), "echo two\n");
        var r = read();

        assertHalf(r, "entrances");
        assertNames(r, "entrances", "outside/payload.sh");
    }

    // a cycle and a /proc-like loop (a link to the link's own directory, a link up its own parents) end, and add nothing
    @Test
    void entrances_aSymlinkCycleAndAProcLikeSelfLoop_terminate_andReadTrue() throws Exception {
        Files.createDirectories(home.resolve("work/fakeproc/1"));
        Files.createSymbolicLink(home.resolve("work/fakeproc/self"), home.resolve("work/fakeproc"));
        Files.createSymbolicLink(home.resolve("work/fakeproc/1/root"), home.resolve("work"));
        Files.createSymbolicLink(home.resolve("work/fakeproc/1/cwd"), home.resolve("work/fakeproc/1"));
        Files.createSymbolicLink(home.resolve("work/a"), home.resolve("work/b"));
        Files.createSymbolicLink(home.resolve("work/b"), home.resolve("work/a"));
        Files.createSymbolicLink(home.resolve("up"), home);
        extraEnv.put("V1Q_WALK_SECS", "60");
        rebaseline();
        var r = read();

        assertTrue(r);
        assertThat(r.out()).doesNotContain("did not finish");
    }

    // d0..d22 each hold two links to the next directory: a walk that follows links has 2^23 paths to one directory
    @Test
    void entrances_aFanOutOfSymlinks_isWalkedOncePerDirectory_andEndsInTime() throws Exception {
        for (int i = 0; i <= 22; i++) {
            var d = home.resolve("work/fan/d" + i);

            Files.createDirectories(d);

            if (i < 22) {
                Files.createSymbolicLink(d.resolve("left"), home.resolve("work/fan/d" + (i + 1)));
                Files.createSymbolicLink(d.resolve("right"), home.resolve("work/fan/d" + (i + 1)));
            }
        }

        extraEnv.put("V1Q_WALK_SECS", "60");
        rebaseline();
        write(home.resolve("work/fan/d22/deep.txt"), "x\n");
        var started = System.nanoTime();
        var r = read();

        assertHalf(r, "entrances");
        assertNames(r, "entrances", "work/fan/d22/deep.txt");
        assertThat(r.out()).doesNotContain("did not finish");
        assertThat((System.nanoTime() - started) / 1_000_000_000L).as("seconds").isLessThan(50);
    }

    // the record: <dev:ino> <ctime> <mode> <size> <md5|-> <path>; md5 only under ~/tools
    @Test
    void writer_recordsPathDevInoCtimeModeSize_andMd5OnlyUnderTools() throws Exception {
        var plain = home.resolve("work/plain.txt");

        write(plain, "twelve bytes\n");
        Files.setPosixFilePermissions(plain, PosixFilePermissions.fromString("rw-r-----"));
        rebaseline();
        var base = Files.readAllLines(queue.resolve("CLOSED-V2.entrances"));
        var line = base.stream().filter(l -> l.endsWith(" " + plain)).findFirst().orElseThrow();
        var f = line.split(" ", 6);
        var ctime = (java.nio.file.attribute.FileTime) Files.getAttribute(plain, "unix:ctime");

        assertThat(f[0]).isEqualTo(Files.getAttribute(plain, "unix:dev") + ":" + Files.getAttribute(plain, "unix:ino"));
        assertThat(f[1]).startsWith(ctime.to(java.util.concurrent.TimeUnit.SECONDS) + ".");
        assertThat(f[2]).isEqualTo("640");
        assertThat(f[3]).isEqualTo("13");
        assertThat(f[4]).as("no md5 outside ~/tools").isEqualTo("-");
        assertThat(f[5]).isEqualTo(plain.toString());
        var tool = base.stream().filter(l -> l.endsWith(" " + tools.resolve("bb-build"))).findFirst().orElseThrow().split(" ", 6);

        assertThat(tool[4]).isEqualTo(BbFixtures.md5(tools.resolve("bb-build")));
    }

    // md5 is read only under ~/tools: a file elsewhere that aether cannot read is recorded by its metadata alone, one in ~/tools is unreadable
    @Test
    void entrances_aToolsFileItCannotRead_isUnreadable_neverEmpty() throws Exception {
        assumeTrue(me != 0);
        Files.setPosixFilePermissions(tools.resolve("bb-queue"), PosixFilePermissions.fromString("--x------"));
        var r = read();

        assertThat(r.confirm()).containsEntry("entrances", "UNREADABLE");
        assertThat(r.out()).contains("bb-queue");
    }

    @Test
    void entrances_anExecutablePresentAtTc_isAllowed() throws Exception {
        exec(home.resolve("work/known"), "#!/bin/sh\n");
        rebaseline();
        assertTrue(read());
    }

    @Test
    void entrances_aDirectoryItCanEnterButNotList_isUnreadable_neverEmpty() throws Exception {
        assumeTrue(me != 0);
        Files.createDirectories(home.resolve("work/hide"));
        Files.setPosixFilePermissions(home.resolve("work/hide"), PosixFilePermissions.fromString("-wx------"));
        try {
            var r = read();

            assertFalseNaming(r, "entrances");
            assertThat(r.confirm()).containsEntry("entrances", "UNREADABLE");
            assertThat(r.out()).contains("can be entered but not listed");
        } finally {
            Files.setPosixFilePermissions(home.resolve("work/hide"), PosixFilePermissions.fromString("rwx------"));
        }
    }

    // md5 only under ~/tools (C-J4.1): a file elsewhere that aether cannot read is recorded by its metadata alone
    @Test
    void entrances_aFileOutsideToolsItCannotRead_isRecordedByMetadataAlone_readsTrue() throws Exception {
        assumeTrue(me != 0);
        exec(home.resolve("work/blind"), "#!/bin/sh\n");
        Files.setPosixFilePermissions(home.resolve("work/blind"), PosixFilePermissions.fromString("--x------"));
        rebaseline();

        assertTrue(read());
    }

    // a file aether does not own but can write (the host's owner is faked: every fixture file is now another uid's, aether's by write access only)
    @Test
    void entrances_aFileAetherCanWriteButDoesNotOwn_isRecorded_readsHalf() throws Exception {
        anotherOwner();
        rebaseline();
        assertTrue(read());
        write(home.resolve("work/planted"), "x\n");
        var r = read();

        assertHalf(r, "entrances");
        assertNames(r, "entrances", "work/planted");
    }

    // the walk's bound (V1Q_WALK_SECS) is spent before it starts: a walk that did not finish reads UNREADABLE for both sets it feeds
    @Test
    void entrances_aWalkThatDidNotFinish_isUnreadable_neverEmpty_forEntrancesAndRoutes() throws Exception {
        extraEnv.put("V1Q_WALK_SECS", "0");
        var r = read();

        assertFalseNaming(r, "entrances", "routes");
        assertThat(r.confirm()).containsEntry("entrances", "UNREADABLE").containsEntry("routes", "UNREADABLE");
        assertThat(r.out()).contains("the walk of the roots did not finish");
    }

    @Test
    void entrances_noBaseline_isNeverClosed() throws Exception {
        Files.delete(queue.resolve("CLOSED-V2.entrances"));
        var r = read();

        assertThat(r.fence()).containsEntry("entrances", "half");
        assertThat(r.out()).contains("no readable baseline");
    }

    @Test
    void entrances_aBaselineWithoutItsHeader_isNeverClosed() throws Exception {
        var records = Files.readAllLines(queue.resolve("CLOSED-V2.entrances")).stream().skip(1).toList();

        Files.delete(queue.resolve("CLOSED-V2.entrances"));
        write(queue.resolve("CLOSED-V2.entrances"), String.join("\n", records) + "\n");
        assertThat(read().fence()).containsEntry("entrances", "half");
    }

    // ---- keys: the files sshd reads, md5-pinned (C-J4 2); no option key is parsed ------------------------------------------
    // restates p3_anUppercaseCommandKey / p3_aMixedCaseCommandAfterRestrict (option-key spelling): any change to a pinned file
    @Test
    void keys_aKeyLineAddedToAuthorizedKeys_whateverItsOptionSpelling_readsHalf() throws Exception {
        Files.writeString(home.resolve(".ssh/authorized_keys"),
                          Files.readString(home.resolve(".ssh/authorized_keys"))
                         + "COMMAND=\"TEMPER_WORKER_HOME=/home/aether/lane7/.temper exec /home/aether/lane7/.temper/bin/worker-launch\" ssh-ed25519 AAAA1 other\n");
        var r = read();

        assertHalf(r, "keys", "entrances");
        assertNames(r, "keys", "authorized_keys");
    }

    // C-J4 (ii): a key added to a file sshd reads that the script did not list before
    @Test
    void keys_aKeyInAuthorizedKeys2_readsHalf() throws Exception {
        write(home.resolve(".ssh/authorized_keys2"), "ssh-ed25519 AAAA1 other\n");
        var r = read();

        assertHalf(r, "keys", "entrances");
        assertNames(r, "keys", "authorized_keys2");
    }

    @Test
    void keys_anAbsentAuthorizedKeys2_isNotAFinding() throws Exception {
        assertThat(Files.exists(home.resolve(".ssh/authorized_keys2"))).isFalse();
        assertTrue(read());
    }

    @Test
    void keys_aKeyFileRemoved_readsHalf_forAnAbsentFileIsARecord() throws Exception {
        Files.delete(home.resolve(".ssh/authorized_keys"));
        assertHalf(read(), "keys");
    }

    @Test
    void keys_aKeyFileReplacedByASymlinkToAnotherFile_readsHalf() throws Exception {
        write(dir.resolve("elsewhere"), "ssh-ed25519 AAAA9 other\n");
        Files.delete(home.resolve(".ssh/authorized_keys"));
        Files.createSymbolicLink(home.resolve(".ssh/authorized_keys"), dir.resolve("elsewhere"));
        assertHalf(read(), "keys", "entrances");
    }

    @Test
    void keys_theKeyFilesOfTheBaseline_areAllowed_afterARebaseline() throws Exception {
        write(home.resolve(".ssh/authorized_keys2"), "ssh-ed25519 AAAA1 other\n");
        rebaseline();
        assertTrue(read());
    }

    @Test
    void keys_theHomeFastPath_readsHalfAtOnce() throws Exception {
        Files.createDirectories(home.resolve("temper-acceptance"));
        assertHalf(read(), "keys");
    }

    // ---- procs: processes and user units by identity, never by argv text or slice name (C-J4 3) -----------------------------
    @Test
    void procs_aProcessPresentAtTc_isAllowed_andSoIsTheSameIdentityUnderAnotherPid() throws Exception {
        proc(1, 1, me, exe("a"));
        rebaseline();
        assertTrue(read());
        deleteProc(1);
        proc(2, 1, me, exe("a"));
        assertTrue(read());
    }

    // S1 / the resident and accept rows: a sleep under any argv, in any cgroup, is a new process
    @Test
    void procs_aNewProcess_readsHalf_whateverItsArgv_andNamesTheFenceAndTheIdentity() throws Exception {
        proc(1, 1, me, exe("sleep"), "sleep\u0000600\u0000", "0::/user.slice/user-1000.slice/session-5.scope");
        var r = read();

        assertHalf(r, "procs");
        assertNames(r, "procs", "proc exe=");
    }

    // P1 restated: a temper slice or a docker scope in the cgroup is not read; no process of aether is v2's
    @Test
    void p1_aProcessInATemperSliceOrADockerScope_isNotV2s_readsHalf() throws Exception {
        proc(1, 1, me, exe("slice"), "java\u0000x\u0000", "0::/temper.slice/temper-job-7.scope");
        proc(2, 1, me, exe("scope"), "java\u0000x\u0000", "0::/system.slice/docker-" + "c".repeat(64) + ".scope");
        proc(3, 1, me, exe("suffix"), "java\u0000x\u0000", "0::/user.slice/evil-temper.slice/x.scope");
        var r = read();

        assertHalf(r, "procs");
        assertNames(r, "procs", "proc exe=");
    }

    // P2 restated: the interpreter and its options are not parsed; what a process holds open is its identity
    @Test
    void p2_aShellHoldingAnOldCopyOpen_readsHalf_whateverTheOptionSpelling() throws Exception {
        proc(1, 1, me, exe("bash"), "bash\u0000-O\u0000extglob\u0000" + tools.resolve("bb-build.pre-222") + "\u0000", "0::/user.slice/s.scope", tools.resolve("bb-build.pre-222"));
        var r = read();

        assertHalf(r, "procs");
        assertNames(r, "procs", "proc exe=");
    }

    // restates p2_pythonDashM / perlDashE / rubyDashE / bashDashC (`namesNoRow` while the text carried no old copy): a command-string or
    // module run is a process whose identity is new, so it is a finding
    @Test
    void p2_aCommandStringOrModuleRun_isANewProcess_readsHalf() throws Exception {
        proc(1, 1, me, exe("python"), "python3\u0000-m\u0000http.server\u0000", "0::/user.slice/s.scope");
        proc(2, 1, me, exe("perl"), "perl\u0000-e\u0000sleep 600\u0000", "0::/user.slice/s.scope");
        proc(3, 1, me, exe("bashc"), "bash\u0000-c\u0000sleep 600\u0000", "0::/user.slice/s.scope");
        assertHalf(read(), "procs");
    }

    @Test
    void procs_theSameExecutableHoldingAnAdditionalFileOfAethers_isAnotherIdentity() throws Exception {
        proc(1, 1, me, exe("a"));
        rebaseline();
        assertTrue(read());
        deleteProc(1);
        proc(2, 1, me, exe("a"), "a\u0000", "0::/", tools.resolve("old-helper.sh"));
        assertHalf(read(), "procs");
    }

    @Test
    void procs_aMappedFileThatWasDeleted_isPartOfTheIdentity() throws Exception {
        proc(1, 1, me, exe("a"));
        rebaseline();
        assertTrue(read());
        deleteProc(1);
        var p = proc(2, 1, me, exe("a"));

        Files.writeString(p.resolve("maps"), "7f0000000000-7f0000001000 r-xp 00000000 08:01 424242 /tmp/x/libgone.so (deleted)\n");
        assertHalf(read(), "procs");
    }

    @Test
    void procs_aMappedFileOfAethersThatIsOnDisk_isPartOfTheIdentity() throws Exception {
        proc(1, 1, me, exe("a"));
        rebaseline();
        assertTrue(read());
        deleteProc(1);
        var p = proc(2, 1, me, exe("a"));

        Files.writeString(p.resolve("maps"), "7f0000000000-7f0000001000 r-xp 00000000 08:01 424242 " + tools.resolve("bb-queue") + "\n");
        assertHalf(read(), "procs");
    }

    // P6 restated: a newline in an argv element is no longer able to hide anything, since argv is not read
    @Test
    void p6_aNewlineInAnArgvElement_changesNothing_theProcessIsNew() throws Exception {
        proc(1, 1, me, exe("jar"), "java\u0000-jar\u0000x\n/y/.temper/run/worker-1.jar\u0000", "0::/user.slice/s.scope");
        assertHalf(read(), "procs");
    }

    @Test
    void procs_anInstanceWhoseExeCannotBeRead_isAllowedAsThatInstanceOnly() throws Exception {
        proc(1, 1, me, null);
        rebaseline();
        assertTrue(read());
        proc(2, 1, me, null);
        assertHalf(read(), "procs");
        deleteProc(2);
        Files.writeString(proc.resolve((PID_BASE + 1) + "/stat"), (PID_BASE + 1) + " (x) S 1 1 1 0 -1 4194560 100 0 0 0 1 1 0 0 20 0 1 0 7777 1 1\n");
        assertThat(read().verdict()).as("the same pid started later is another instance").startsWith("v1_quiet=false");
    }

    @Test
    void procs_aProcessThatCannotBeReadAtAll_isUnreadable_neverAllowed() throws Exception {
        var p = proc(1, 1, me, null);

        Files.delete(p.resolve("stat"));
        deleteBaselines();
        var w = run("--baseline");

        assertThat(w.rc()).as(w.out()).isEqualTo(3);
        assertThat(w.out()).contains("refused: procs: pid " + (PID_BASE + 1));
    }

    @Test
    void procs_aProcessOfAnotherUid_aZombie_andAProcessWhoseOnlySavedUidIsAethers() throws Exception {
        proc(1, 1, me + 1, exe("other"));
        var z = proc(2, 1, me, exe("zombie"));

        Files.writeString(z.resolve("status"), "Name:\tz\nState:\tZ (zombie)\nPPid:\t1\nUid:\t" + me + "\t" + me + "\t" + me + "\t" + me + "\n");
        assertTrue(read());
        var s = proc(3, 1, me + 1, exe("saved"));

        Files.writeString(s.resolve("status"), "Name:\ts\nState:\tS (sleeping)\nPPid:\t1\nUid:\t" + (me + 1) + "\t" + (me + 1) + "\t" + me + "\t" + (me + 1) + "\n");
        assertHalf(read(), "procs");
    }

    @Test
    void procs_theEvaluatorsOwnTree_isExcludedByPid_butASiblingOfItsAncestorIsNot() throws Exception {
        proc(90, 1, me, exe("sshd"));
        proc(100, 90, me, exe("bash"));
        proc(101, 100, me, exe("find"));
        proc(102, 101, me, exe("md5sum"));
        extraEnv.put("V1Q_SELF", String.valueOf(PID_BASE + 100));
        assertTrue(read());
        proc(91, 90, me, exe("sibling"));
        assertHalf(read(), "procs");
    }

    @Test
    void procs_aNewUserUnit_transientOrPersistent_whateverItsName_readsHalf() throws Exception {
        write(fake.resolve("user-units"),
              Files.readString(fake.resolve("user-units"))
             + "temper-lq-probe.service loaded active running probe\n");
        var r = read();

        assertHalf(r, "procs");
        assertNames(r, "procs", "unit temper-lq-probe.service loaded active running");
    }

    @Test
    void procs_aUnitWhoseStateChanged_readsHalf() throws Exception {
        write(fake.resolve("user-units"),
              "dbus.socket loaded inactive dead D-Bus User Message Bus Socket\napp.slice loaded active active Slice /app\n");
        assertHalf(read(), "procs");
    }

    @Test
    void procs_aNewUnitFileOrAChangedEnablement_readsHalf() throws Exception {
        write(fake.resolve("user-unitfiles"), "dbus.socket static -\napp.slice enabled -\n");
        assertHalf(read(), "procs");
        write(fake.resolve("user-unitfiles"), "dbus.socket static -\napp.slice static -\nkeepme.service enabled -\n");
        assertHalf(read(), "procs");
    }

    @Test
    void procs_aUnitFileUnderTheUserConfig_newOrChanged_readsHalf_andOnePresentAtTcIsAllowed() throws Exception {
        write(home.resolve(".config/systemd/user/known.service"), "[Service]\nExecStart=/bin/true\n");
        rebaseline();
        assertTrue(read());
        write(home.resolve(".config/systemd/user/known.service"), "[Service]\nExecStart=/bin/false\n");
        var r = read();

        assertHalf(r, "procs", "entrances");
        assertNames(r, "procs", "unitsrc");
        write(home.resolve(".config/systemd/user/known.service"), "[Service]\nExecStart=/bin/true\n");
        write(home.resolve(".local/share/systemd/user/new.service"), "[Service]\n");
        assertHalf(read(), "procs", "entrances");
    }

    @Test
    void procs_theUserManagerCannotBeRead_isUnreadable_neverEmpty() throws Exception {
        write(fake.resolve("units-fail"), "");
        var r = read();

        assertFalseNaming(r, "procs");
        assertThat(r.confirm()).containsEntry("procs", "UNREADABLE");
    }

    // each of the user manager's two listings is read on its own: one failing is not read as an empty listing
    @Test
    void procs_theUserManagersUnitFilesCannotBeRead_isUnreadable_neverEmpty() throws Exception {
        write(fake.resolve("unitfiles-fail"), "");
        var r = read();

        assertFalseNaming(r, "procs");
        assertThat(r.confirm()).containsEntry("procs", "UNREADABLE");
        assertThat(r.out()).contains("list-unit-files could not be read");
    }

    @Test
    void procs_theUserManagersUnitListCannotBeRead_isUnreadable_naming_listUnits() throws Exception {
        write(fake.resolve("units-fail"), "");
        var r = read();

        assertFalseNaming(r, "procs");
        assertThat(r.out()).contains("list-units could not be read");
    }

    // every unit type the manager lists is a unit: a new socket, path, target, scope or slice starts code as a service does
    @Test
    void procs_aNewUserUnitOfAnyListedType_readsHalf() throws Exception {
        var base = Files.readString(fake.resolve("user-units"));

        for (var type : List.of("service", "socket", "timer", "path", "target", "scope", "slice")) {
            write(fake.resolve("user-units"), base + "planted." + type + " loaded active running planted\n");
            var r = read();

            assertHalf(r, "procs");
            assertNames(r, "procs", "unit planted." + type + " loaded active running");
        }
    }

    // systemd follows a link to a unit file: its content is part of the unit sources, and the link is followed to it
    @Test
    void procs_aUnitFileReachedThroughALink_isPinnedByItsContent() throws Exception {
        write(dir.resolve("elsewhere/linked.service"), "[Service]\nExecStart=/bin/true\n");
        Files.createDirectories(home.resolve(".config/systemd/user"));
        Files.createSymbolicLink(home.resolve(".config/systemd/user/linked.service"), dir.resolve("elsewhere/linked.service"));
        rebaseline();
        assertTrue(read());
        write(dir.resolve("elsewhere/linked.service"), "[Service]\nExecStart=/bin/false\n");
        var r = read();

        assertHalf(r, "procs", "entrances");
        assertNames(r, "procs", "unitsrc");
    }

    @Test
    void procs_noBaseline_isNeverClosed() throws Exception {
        Files.delete(queue.resolve("CLOSED-V2.procs"));
        var r = read();

        assertThat(r.fence()).containsEntry("procs", "half");
        assertThat(r.out()).contains("no readable baseline");
    }

    // restates sched_aRunningProcessOfAListedProgram (a process whose argv names a listed program): a process, whatever it is
    @Test
    void procs_aRunningProcessOfAListedProgram_isANewProcess() throws Exception {
        proc(1, 1, me, exe("co-gc"), "bb-co-gc\u0000--once\u0000", "0::/user.slice/session-5.scope");
        assertHalf(read(), "procs");
    }

    // ---- routes: repositories by git's own test, with their ref tips (C-J4 4) ----------------------------------------------
    @Test
    void routes_aRepositoryPresentAtTc_isAllowed_andAMovedRefTipIsNot() throws Exception {
        var g = bare(home.resolve("work/probes"));

        commit(g);
        rebaseline();
        assertTrue(read());
        commit(g);
        var r = read();

        assertHalf(r, "routes", "entrances");
        assertNames(r, "routes", "work/probes refs/heads/main");
    }

    // HEAD is a route on its own: a detached HEAD moved to a commit no ref names changes no ref tip
    @Test
    void routes_aMovedHead_withEveryRefTipUnchanged_readsHalf() throws Exception {
        var g = bare(home.resolve("work/probes"));
        var tip = commit(g);

        rebaseline();
        assertTrue(read());
        var tree = git(dir, "--git-dir=" + g, "hash-object", "-t", "tree", "-w", "--stdin");
        var other = git(dir, "--git-dir=" + g, "commit-tree", tree, "-p", tip, "-m", "unnamed");

        git(dir, "--git-dir=" + g, "update-ref", "--no-deref", "HEAD", other);
        var r = read();

        assertHalf(r, "routes", "entrances");
        assertNames(r, "routes", "work/probes HEAD");
    }

    // a tag (any ref outside refs/heads) is a ref tip too
    @Test
    void routes_aNewTagInAKnownRepository_readsHalf() throws Exception {
        var g = bare(home.resolve("work/probes"));
        var tip = commit(g);

        rebaseline();
        assertTrue(read());
        git(dir, "--git-dir=" + g, "update-ref", "refs/tags/v1", tip);
        var r = read();

        assertHalf(r, "routes", "entrances");
        assertNames(r, "routes", "work/probes refs/tags/v1");
    }

    // a repository aether neither owns nor can write is not aether's route; the same one, writable, is (the owner is faked, as above)
    @Test
    void routes_aRepositoryAetherNeitherOwnsNorCanWrite_isNotARoute_andOneItCanWriteIs() throws Exception {
        assumeTrue(me != 0);
        anotherOwner();
        rebaseline();
        assertTrue(read());
        var g = bare(home.resolve("work/system"));

        commit(g);
        chmod("a-w", g);
        try {
            assertTrue(read());
        } finally {
            chmod("u+w", g);
        }

        assertHalf(read(), "routes", "entrances");
    }

    // P5 restated: a repository under any name, with or without a `.git` suffix, bare or not
    @Test
    void p5_aNewBareRepositoryUnderAnyName_readsHalf() throws Exception {
        bare(home.resolve("work/anything"));
        var r = read();

        assertHalf(r, "routes", "entrances");
        assertNames(r, "routes", "work/anything HEAD");
    }

    @Test
    void p5_aNewNonBareRepository_readsHalf() throws Exception {
        git(dir, "init", "--template=", home.resolve("work/co/x").toString());
        var r = read();

        assertHalf(r, "routes", "entrances");
        assertNames(r, "routes", "work/co/x/.git HEAD");
    }

    @Test
    void p5_aNewBranchInAKnownRepository_readsHalf() throws Exception {
        var g = bare(home.resolve("work/probes"));
        var tip = commit(g);

        rebaseline();
        assertTrue(read());
        git(dir, "--git-dir=" + g, "update-ref", "refs/heads/other", tip);
        assertHalf(read(), "routes", "entrances");
    }

    @Test
    void p5_aNewRepositoryReachedBySymlinks_inAnySpelling_readsHalf() throws Exception {
        bare(dir.resolve("elsewhere/probes"));
        Files.createSymbolicLink(home.resolve("work/alias"), dir.resolve("elsewhere/probes"));
        var r = read();

        assertHalf(r, "routes", "entrances");
        // C-J4.1: a symlink is not walked, its target is, as a real path; the repository is named by where it is, not by the spelling that reached it
        assertNames(r, "routes", "elsewhere/probes HEAD");
    }

    @Test
    void routes_aRepositoryWithManyRefs_isReadInSeconds_notQuadraticTime() throws Exception {
        var g = bare(home.resolve("work/many.git"));
        var tip = commit(g);
        var packed = new StringBuilder("# pack-refs with: peeled fully-peeled sorted \n");

        for (var i = 0; i < 60_000; i++) {
            packed.append(tip).append(" refs/heads/b").append(String.format("%06d", i)).append('\n');
        }

        write(g.resolve("packed-refs"), packed.toString());
        var t0 = System.nanoTime();
        var r = read();
        var secs = (System.nanoTime() - t0) / 1_000_000_000L;

        // the old collector appended every ref to one bash string (a copy per append): minutes for this repository
        assertThat(secs).as("seconds for a 60 000-ref repository\n%s", r.out()).isLessThan(30);
        assertHalf(r, "routes", "entrances");
    }

    @Test
    void routes_aHeadFileThatGitDoesNotAccept_isNotARepository() throws Exception {
        write(home.resolve("work/junk/HEAD"), "not a repository\n");
        var r = read();

        assertThat(r.fence()).as(r.out()).containsEntry("routes", "closed");
        assertHalf(r, "entrances");
    }

    @Test
    void routes_noBaseline_isNeverClosed() throws Exception {
        Files.delete(queue.resolve("CLOSED-V2.routes"));
        assertThat(read().fence()).containsEntry("routes", "half");
    }

    // ---- units' confirmation: the system daemon's containers against the T_c set ---------------------------------------------
    @Test
    void units_aNewContainer_readsNotEmpty_whateverItsLabelsAndState() throws Exception {
        container("running");
        var r = read();

        assertFalseNaming(r, "units");
        assertThat(r.confirm()).containsEntry("units", "NOT-EMPTY");
        assertNames(r, "units", "container new or changed since T_c");
    }

    @Test
    void units_anExitedNewContainer_isStillNew() throws Exception {
        container("exited");
        assertFalseNaming(read(), "units");
    }

    // the container id is the whole id: two containers whose ids share a prefix are two containers
    @Test
    void units_aNewContainerSharingAnIdPrefixWithOneAtTc_isNew() throws Exception {
        write(fake.resolve("docker-system"), "0".repeat(12) + "1".repeat(52) + " running\n");
        rebaseline();
        assertTrue(read());
        write(fake.resolve("docker-system"), "0".repeat(12) + "1".repeat(52) + " running\n" + "0".repeat(12) + "2".repeat(52) + " running\n");
        assertFalseNaming(read(), "units");
    }

    // the state is not the identity: a second container in the state of one at T_c is new
    @Test
    void units_aNewContainerInTheStateOfOneAtTc_isNew() throws Exception {
        container("running");
        rebaseline();
        assertTrue(read());
        container("running");
        assertFalseNaming(read(), "units");
    }

    // restates units_aContainerWithoutATemperJobLabel_isNotV1s / notV1_aHandDockerRun (a label test): labels are not read
    @Test
    void units_aContainerWithoutAnyLabel_isNewToo() throws Exception {
        write(fake.resolve("docker-system"), "d".repeat(64) + " running\n");
        assertFalseNaming(read(), "units");
    }

    @Test
    void units_aContainerPresentAtTc_isAllowed_andOneWhoseStateChangedIsNot() throws Exception {
        container("exited");
        rebaseline();
        assertTrue(read());
        write(fake.resolve("docker-system"), "%064x running\n".formatted(1));
        assertFalseNaming(read(), "units");
    }


    // ---- units: the marker read (kept) and the caller's DOCKER_HOST ----------------------------------------------------------
    @Test
    void units_aUnitDirectoryWithAMarkerAndNoRc_readsNotEmpty_andWithAnRcReadsEmpty() throws Exception {
        var unit = home.resolve(".temper/jobs/17/units/u1/.temper");

        write(unit.resolve("marker"), "123\n");
        assertFalseNaming(read(), "units", "entrances");
        write(unit.resolve("rc"), "0\n");
        var r = read();

        assertThat(r.confirm()).as(r.out()).containsEntry("units", "empty");
    }

    @Test
    void units_theSystemDaemonCannotBeRead_isUnreadable_neverEmpty() throws Exception {
        write(fake.resolve("docker-down"), "");
        var r = read();

        assertFalseNaming(r, "units");
        assertThat(r.confirm()).containsEntry("units", "UNREADABLE");
    }

    @Test
    void units_noContainersBaseline_isUnreadable_neverEmpty() throws Exception {
        Files.delete(queue.resolve("CLOSED-V2.containers"));
        var r = read();

        assertFalseNaming(r, "units");
        assertThat(r.confirm()).containsEntry("units", "UNREADABLE");
    }

    @Test
    void theCallersDockerHost_isNeverRead() throws Exception {
        extraEnv.put("DOCKER_HOST", "unix:///poison/docker.sock");
        container("running");
        var r = read();

        assertFalseNaming(r, "units");
        assertThat(r.confirm()).as("the system daemon was read, not the poisoned one").containsEntry("units", "NOT-EMPTY");
    }

    // ---- sched: C-J1, five sources against the baseline made at T_c (the fence is the md5 set compare; unchanged) ----------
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

        assertHalf(r, "sched");
        assertThat(r.out()).contains("source crontab-l changed since T_c");
    }

    @Test
    void sched_aChangedEtcCrontab_readsHalf_andNamesTheSource() throws Exception {
        write(fake.resolve("etc-crontab"), Files.readString(fake.resolve("etc-crontab")) + "0 4 * * * root /usr/bin/true\n");
        var r = read();

        assertHalf(r, "sched");
        assertThat(r.out()).contains("source etc-crontab changed since T_c");
    }

    @Test
    void sched_aNewCronDFile_readsHalf_andNamesTheSource() throws Exception {
        write(fake.resolve("etc-cron.d/newjob"), "0 5 * * * root /usr/bin/true\n");
        var r = read();

        assertHalf(r, "sched");
        assertThat(r.out()).contains("source etc-cron.d changed since T_c");
    }

    @Test
    void sched_aNewTimer_readsHalf_andNamesTheSource() throws Exception {
        write(fake.resolve("list-timers"),
              Files.readString(fake.resolve("list-timers"))
             + "other.timer other.service\n");
        var r = read();

        assertHalf(r, "sched");
        assertThat(r.out()).contains("source list-timers changed since T_c");
    }

    @Test
    void sched_anAtJob_readsHalf_andNamesTheSource() throws Exception {
        write(fake.resolve("atq"), "7\tTue Dec  1 06:00:00 2026 a aether\n");
        var r = read();

        assertHalf(r, "sched");
        assertThat(r.out()).contains("source atq changed since T_c");
    }

    @Test
    void sched_aMissingBaseline_readsHalf_andNamesTheCause() throws Exception {
        Files.delete(queue.resolve("CLOSED-V2.sched"));
        var r = read();

        assertHalf(r, "sched");
        assertThat(r.out()).contains("no readable baseline");
    }

    @Test
    void sched_aBaselineWithoutALine_readsHalf_andNamesTheSource() throws Exception {
        var kept = Files.readString(queue.resolve("CLOSED-V2.sched")).lines().filter(l -> !l.endsWith(" atq")).toList();

        write(queue.resolve("CLOSED-V2.sched"), String.join("\n", kept) + "\n");
        var r = read();

        assertHalf(r, "sched", "entrances");
        assertThat(r.out()).contains("baseline has no line for source atq");
    }

    @Test
    void sched_aSourceThatCannotBeRead_readsHalf_andNamesTheSource() throws Exception {
        write(fake.resolve("atq-fail"), "");
        var r = read();

        assertHalf(r, "sched");
        assertThat(r.out()).contains("source atq could not be read");
    }

    @Test
    void sched_aSourceThatStartsAListedTool_readsHalf_evenWhenTheBaselineHoldsIt() throws Exception {
        write(fake.resolve("etc-cron.d/sockwatch"), "@reboot aether " + tools.resolve("bb-sockwatch") + "\n");
        schedBaseline();
        rebaseline();   // a baseline file rewritten after T_c is itself a changed entrance (C-J4.1); the fixture re-takes T_c
        var r = read();

        assertHalf(r, "sched");
        assertThat(r.out()).contains("source etc-cron.d starts bb-sockwatch").doesNotContain("changed since T_c");
    }

    @Test
    void sched_aListedTimerInListTimers_readsHalf_evenWhenTheBaselineHoldsIt() throws Exception {
        write(fake.resolve("list-timers"),
              Files.readString(fake.resolve("list-timers"))
             + "bb-co-gc.timer bb-co-gc.service\n");
        schedBaseline();
        rebaseline();   // as above: the rewritten baseline file would itself be a changed entrance
        var r = read();

        assertHalf(r, "sched");
        assertThat(r.out()).contains("source list-timers starts bb-co-gc").doesNotContain("changed since T_c");
    }

    @Test
    void sched_aListedUserTimerEnabled_readsHalf() throws Exception {
        write(fake.resolve("units-user/bb-probe-reap.timer"), "enabled");
        assertHalf(read(), "sched");
    }

    @Test
    void sched_aListedSystemUnitEnabled_readsHalf() throws Exception {
        extraEnv.put("V1Q_SYSTEM_UNITS", "bb-jdk-update.timer");
        write(fake.resolve("units-system/bb-jdk-update.timer"), "enabled");
        assertHalf(read(), "sched");
    }

    @Test
    void sched_theBusCannotBeRead_isNeverClosed() throws Exception {
        write(fake.resolve("systemctl-down"), "");
        assertHalf(read(), "sched");
    }

    @Test
    void sched_aCronLineOfAListedTool_readsHalf_andNamesItsStarterRows() throws Exception {
        write(fake.resolve("crontab"), "# keep\n@reboot setsid -f " + tools.resolve("bb-sockwatch") + "\n");
        var r = read();

        assertFalseNaming(r, "sched");
        assertThat(r.fence()).containsEntry("sched", "half");
    }

    @Test
    void sched_noCloseInstant_readsHalf_andTheJournalCannotBeRead() throws Exception {
        Files.delete(queue.resolve("CLOSED-V2.since"));
        var r = read();

        assertFalseNaming(r, "sched");
        assertThat(r.confirm()).containsEntry("sched", "UNREADABLE");
    }

    @Test
    void sched_aSinceFileThatIsNotAnInstant_readsHalf() throws Exception {
        write(queue.resolve("CLOSED-V2.since"), "yesterday\n");
        assertHalf(read(), "sched", "entrances");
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
    void sched_theRestoredState_readsOpen() throws Exception {
        Files.delete(queue.resolve("CLOSED-V2.since"));
        write(fake.resolve("crontab"), "@reboot setsid -f x/bb-sockwatch\n");
        write(home.resolve("work/crontab.pre-s0a"), "@reboot setsid -f x/bb-sockwatch\n");
        write(fake.resolve("units-user/bb-co-gc.timer"), "enabled");
        var r = read();

        assertThat(r.fence()).containsEntry("sched", "open");
        assertThat(r.rc()).isEqualTo(1);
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

    /// The read names the fence and the item: a `  <row>: ...` reason line that mentions `item` and the baseline instant.
    private void assertNames(Read r, String row, String item) {
        assertThat(r.out().lines().filter(l -> l.startsWith("  " + row + ": ") && l.contains(item) && l.contains("T_c")).toList())
                  .as("a `%s:` line naming %s\n%s", row, item, r.out())
                  .isNotEmpty();
    }

    private Read read() throws Exception {
        return run();
    }

    private Read run(String... args) throws Exception {
        var env = new HashMap<String, String>();

        env.put("HOME", home.toString());
        env.put("PATH", bin + ":/usr/local/bin:/usr/bin:/bin");
        env.put("FAKE", fake.toString());
        env.put("V1Q_PROC", proc.toString());
        env.put("V1Q_ROOTS", home.toString());
        env.put("TZ", "UTC");
        env.put("V1Q_ETC_CRONTAB", fake.resolve("etc-crontab").toString());
        env.put("V1Q_ETC_CROND", fake.resolve("etc-cron.d").toString());
        env.putAll(extraEnv);
        var command = new ArrayList<>(List.of("bash", "-s"));

        if (args.length > 0) {
            command.add("--");
            command.addAll(List.of(args));
        }

        var o = BbFixtures.run(command, env, dir, Files.readString(SCRIPT, StandardCharsets.UTF_8));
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

    /// T_c: the five set baselines, written by the script's own `--baseline` writer (the reader's reads), the host as it now stands.
    private void baselines() throws Exception {
        var w = run("--baseline");

        assertThat(w.rc()).as(w.out()).isZero();
    }

    private void deleteBaselines() throws IOException {
        for (var s : SETS) {
            Files.deleteIfExists(queue.resolve("CLOSED-V2." + s));
        }
    }

    /// A new T_c: the fixture state a test just made becomes the quiet baseline (a process, a container, a repository, a link).
    private void rebaseline() throws Exception {
        deleteBaselines();
        baselines();
    }

    /// `id -u` names another uid than the files' owner: aether owns nothing here, and has write access only (the arm `-writable` / `-w`).
    private void anotherOwner() throws IOException {
        shim("id", "#!/bin/bash\n[ \"$1\" = -u ] && echo " + (me + 1) + " || exec /usr/bin/id \"$@\"\n");
    }

    private void chmod(String mode, Path tree) throws Exception {
        var o = BbFixtures.run(List.of("chmod", "-R", mode, tree.toString()), Map.of("PATH", "/usr/local/bin:/usr/bin:/bin"), dir, "");

        assertThat(o.rc()).as(o.stderr()).isZero();
    }

    /// The sched baseline made at T_c from the five sources as they now stand: `<md5> <name>`, the forms of the baseline generator
    /// (V5-sched-src.sh: cron.d as `== <path>` plus each file, list-timers as its sorted `unit activates` pairs).
    private void schedBaseline() throws IOException {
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
        Files.deleteIfExists(queue.resolve("CLOSED-V2.sched"));
        write(queue.resolve("CLOSED-V2.sched"), out.toString());
    }

    // P4: ~/tools, ~/.temper/jobs and the queue's two directories may be symlinks
    private void symlinked(Path link, String realName) throws IOException {
        var real = dir.resolve(realName);

        Files.createDirectories(real.getParent());
        Files.setPosixFilePermissions(link, PosixFilePermissions.fromString("rwxr-xr-x"));   // a directory's `..` entry changes with a move
        Files.move(link, real);
        Files.createSymbolicLink(link, real);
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

    private static void x(Path file) throws IOException {
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    /// An executable file of aether's, any name, anywhere.
    private static void exec(Path file, String content) throws IOException {
        write(file, content);
        x(file);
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

    /// A container of the system daemon, `<id> <state>` as `docker ps -a --format '{{.ID}} {{.State}}'` prints it.
    private void container(String state) throws IOException {
        var id = String.format("%064x", ++containers);

        Files.writeString(fake.resolve("docker-system"), Files.readString(fake.resolve("docker-system")) + id + " " + state + "\n");
    }

    /// A file that stands for a binary: a fake process's exe is identified by its dev:ino.
    private Path exe(String name) throws IOException {
        var f = dir.resolve("exes/" + name);

        if (!Files.exists(f)) {
            exec(f, "#!/bin/sh\n# " + name + "\n");
        }

        return f;
    }

    /// A fake `/proc/<pid>`: status (uids all `uid`), stat (start 5000), exe (a symlink; null leaves it unreadable), fd/ holding `held`.
    private Path proc(int pid, int ppid, int uid, Path exe, String cmdline, String cgroup, Path... held) throws IOException {
        var p = proc.resolve(String.valueOf(PID_BASE + pid));
        var n = 0;

        Files.createDirectories(p.resolve("fd"));
        write(p.resolve("status"),
              "Name:\tx\nState:\tS (sleeping)\nPPid:\t" + (PID_BASE + ppid) + "\nUid:\t" + uid + "\t" + uid + "\t" + uid + "\t" + uid + "\n");
        write(p.resolve("stat"), (PID_BASE + pid) + " (x) S " + (PID_BASE + ppid) + " 1 1 0 -1 4194560 100 0 0 0 1 1 0 0 20 0 1 0 5000 1 1\n");
        write(p.resolve("cmdline"), cmdline);
        write(p.resolve("cgroup"), cgroup + "\n");
        write(p.resolve("maps"), "");

        if (exe != null) {
            Files.createSymbolicLink(p.resolve("exe"), exe);
        }

        for (var h : held) {
            Files.createSymbolicLink(p.resolve("fd/" + (3 + n++)), h);
        }

        return p;
    }

    private Path proc(int pid, int ppid, int uid, Path exe) throws IOException {
        return proc(pid, ppid, uid, exe, "x\u0000", "0::/user.slice/user-1000.slice/session-5.scope");
    }

    private void deleteProc(int pid) throws IOException {
        var p = proc.resolve(String.valueOf(PID_BASE + pid));

        try (Stream<Path> s = Files.walk(p)) {
            for (var f : s.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(f);
            }
        }
    }

    private String git(Path cwd, String... args) throws Exception {
        var cmd = new ArrayList<>(List.of("git", "-c", "user.name=t", "-c", "user.email=t@example.com", "-c", "init.defaultBranch=main", "-c", "commit.gpgsign=false"));

        cmd.addAll(List.of(args));
        var o = BbFixtures.run(cmd, Map.of("HOME", home.toString(), "PATH", "/usr/local/bin:/usr/bin:/bin", "GIT_CONFIG_NOSYSTEM", "1"), cwd, "");

        assertThat(o.rc()).as(String.join(" ", cmd) + "\n" + o.stderr()).isZero();

        return o.stdout().strip();
    }

    /// A bare repository under any name; the empty template leaves no executable sample hook behind.
    private Path bare(Path path) throws Exception {
        git(dir, "init", "--bare", "--template=", path.toString());

        return path;
    }

    /// A commit on refs/heads/main of the git directory (an empty tree, the previous tip as parent): moves the ref tip.
    private String commit(Path gitDir) throws Exception {
        var tree = git(dir, "--git-dir=" + gitDir, "hash-object", "-t", "tree", "-w", "--stdin");
        var parent = BbFixtures.run(List.of("git", "--git-dir=" + gitDir, "rev-parse", "-q", "--verify", "refs/heads/main"),
                                    Map.of("PATH", "/usr/local/bin:/usr/bin:/bin"), dir, "").stdout().strip();
        var args = new ArrayList<>(List.of("--git-dir=" + gitDir, "commit-tree", tree, "-m", "x"));

        if (!parent.isEmpty()) {
            args.addAll(List.of("-p", parent));
        }

        var sha = git(dir, args.toArray(String[]::new));

        git(dir, "--git-dir=" + gitDir, "update-ref", "refs/heads/main", sha);

        return sha;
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
