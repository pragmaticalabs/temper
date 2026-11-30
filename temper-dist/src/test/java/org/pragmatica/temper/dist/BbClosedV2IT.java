package org.pragmatica.temper.dist;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// temper v2 stage S0A, the v1 refusal line: a host whose queue root holds `CLOSED-V2` (`~/work/queue/CLOSED-V2`) takes no v1 work.
/// `bb-queue-lib.sh`'s `closed_v2` is called at every point that writes a ticket: `bb-build` and `bb-hold`, each under the queue lock
/// before the ticket file is written (and, for bb-build, before reap and before dedup can attach). Both refuse with exit 77 (EX_NOPERM; rc 3 keeps its v1 meanings: a duplicate holder, a queued ticket) and
/// `closed for v2: use temper` on stderr and leave the queue tree byte-for-byte as it was. `BB_QUEUE=0` writes no ticket but runs a
/// build all the same: it is refused too, before `bb-build-direct` is reached. bb-test, bb-mutate, bb-submit and bb-temper reach one of
/// those two sites; the rows below drive bb-submit (through an ssh stub that runs the remote command locally) and a bb-mutate-marked
/// bb-build call (BB_VIA bb-mutate:..., no dedup key), the rest are the same bb-build call.
///
/// I1 refuses at every enqueue, I2 the check is inert while the file is absent, I3 the file's removal alone restores enqueue.
///
/// Fix round 1: the check reads the production root (`<home>/work/queue`) whatever `BB_TEST_QUEUE_ROOT` says, and the test root too; a directory named
/// `CLOSED-V2` closes; a refused `BB_QUEUE=0` call leaves `<co>/.bb/ticket` alone. Probes: read only `$Q` in `closed_v2` -> the `*_productionRootClosed_*` rows
/// red; read only the production root -> [#bbBuild_aClosedTestRoot_isRefused_whileTheProductionRootIsOpen] red; `-e` to `-f` ->
/// [#aDirectoryNamedClosedV2_closesTheHost] red; the BB_QUEUE=0 check after `rm -f "$B/ticket"` ->
/// [#queueOff_refusedOnAClosedHost_leavesTheCheckoutsTicketFileUntouched] red; the lock matcher on the inode alone ->
/// [#aQueuedLockOnAnotherDeviceWithTheSameInode_isNotTheHoldersLock] red.
///
/// Probes: remove the call in bb-hold -> [#bbHold_onAClosedHost_isRefused_andLeavesTheQueueUntouched] and
/// [#bbHold_closedWhileItWaitsForTheQueueLock_isRefused] red; remove it in bb-build -> every bb-build row of I1 red; move it after the ticket write
/// -> [#bbBuild_onAClosedHost_isRefused_andLeavesTheQueueUntouched] red (a ticket appears); move it after dedup ->
/// [#bbBuild_closedHost_refusesBeforeDedupCanAttachToAnOpenTicket] red (exit 7); move it before `flock 8` ->
/// [#bbBuild_closedWhileItWaitsForTheQueueLock_isRefused] and [#bbHold_closedWhileItWaitsForTheQueueLock_isRefused] red; make it
/// refuse always -> the I2 rows red; remove the BB_QUEUE=0 call -> [#queueOff_onAClosedHost_isRefused_beforeBbBuildDirectRuns] red.
class BbClosedV2IT {
    private static final Path BB_BUILD = BbFixtures.OPS_BB.resolve("bb-build");
    private static final Path BB_HOLD = BbFixtures.OPS_BB.resolve("bb-hold");
    private static final String TEXT = "closed for v2: use temper";
    /// amend-3: the closed-host refusal is EX_NOPERM at every site (bb-build enqueue, bb-hold, BB_QUEUE=0); 3 stays the v1 duplicate/queued code.
    private static final int CLOSED_RC = 77;
    /// closed_v2_close: marker written, lockdown of waiting/ and running/ still pending (tickets in flight, or the queue lock busy); run it again.
    private static final int CLOSE_PENDING_RC = 75;
    /// closed_v2_close: the lockdown ran but the read-back of waiting/ and running/ still shows a write bit; rc 0 means locked, so this is never 0 (L1, CTO ruling 2026-11-30).
    private static final int CLOSE_UNVERIFIED_RC = 76;
    private static final Pattern QUEUED = Pattern.compile("queued ticket=(\\S+)");
    private static final String OWNER = "s0a";

    @TempDir
    Path dir;

    private Path home;
    private Path queue;
    private final List<String> tickets = new ArrayList<>();
    private final List<Process> processes = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        assumeTrue(BbFixtures.linux(), "bb-build and bb-hold need GNU tools, flock and pgrep");
        home = Files.createDirectories(dir.resolve("home"));
        queue = home.resolve("work/queue");
        for (var sub : List.of("waiting", "running", "done")) {
            Files.createDirectories(queue.resolve(sub));
        }
        Files.createFile(queue.resolve(".lock"));
    }

    @AfterEach
    void cleanUp() throws Exception {
        for (var sub : List.of("waiting", "running")) {   // a closed root is read-only: let the temp dir be deleted
            queue.resolve(sub).toFile().setWritable(true);
        }
        processes.forEach(BbClosedV2IT::destroyTree);
        for (var id : tickets) {
            BbFixtures.kill(BbFixtures.waiters(id));
        }
    }

    /// flock(1) forks its command, so the lock lives as long as the child: stop the descendants with the process.
    private static void destroyTree(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    // ---- the harness ---------------------------------------------------------------------------------------------------------
    private Path checkout(String name) throws Exception {
        var co = Files.createDirectories(dir.resolve("work").resolve(OWNER + "-" + name));

        Files.writeString(co.resolve(".gitignore"), ".bb/\n");
        for (var step : List.of(List.of("init", "-q"),
                                List.of("add", "."),
                                List.of("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-qm", "c"))) {
            var git = new ArrayList<>(List.of("git", "-C", co.toString()));

            git.addAll(step);
            assertThat(BbFixtures.run(git, Map.of(), null, null).rc()).isZero();
        }

        return co;
    }

    private Map<String, String> env(Map<String, String> extra) throws IOException {
        var mvn = BbFixtures.executable(dir.resolve("stub/mvn"), "#!/bin/sh\necho stubbed \"$@\"\n");
        var env = new HashMap<String, String>();

        env.put("PATH", System.getenv("PATH"));
        env.put("HOME", home.toString());
        env.put("USER", System.getProperty("user.name"));
        env.put("BB_OWNER", OWNER);
        env.put("BB_TEST_QUEUE_ROOT", queue.toString());
        env.put("BB_TEST_PRIORITIES", dir.resolve("none-priorities").toString());
        env.put("BB_TEST_PORT_MODULES", dir.resolve("none-modules").toString());
        env.put("BB_TEST_REACTOR_PATTERN", "[n]o-such-maven-reactor");
        env.put("BB_TEST_MVN", mvn.toString());
        env.put("BB_TEST_LOADAVG", Files.writeString(dir.resolve("loadavg"), "0.00 0.00 0.00 1/100 1\n").toString());
        env.put("BB_PORT_GROUP", "0");
        env.put("BB_MAX_REACTORS", "0");   // an admitted build stays in waiting/ so its file can be read
        env.putAll(extra);

        return env;
    }

    private BbFixtures.Outcome build(Map<String, String> extra, Path co, String... args) throws Exception {
        var command = new ArrayList<String>(List.of(BB_BUILD.toString(), co.toString()));

        command.addAll(List.of(args));
        var outcome = BbFixtures.run(command, env(extra), null, null);
        var matcher = QUEUED.matcher(outcome.stdout());

        if (matcher.find()) {
            tickets.add(matcher.group(1));
        }

        return outcome;
    }

    private List<String> holdCommand(String name, Path ran) {
        return List.of(BB_HOLD.toString(), OWNER, "1", "--container", name, "--", "touch", ran.toString());
    }

    private BbFixtures.Outcome hold(String name, Path ran) throws Exception {
        return hold(name, ran, Map.of());
    }

    private BbFixtures.Outcome hold(String name, Path ran, Map<String, String> extra) throws Exception {
        return BbFixtures.run(holdCommand(name, ran), env(extra), null, null);
    }

    /// The host operation itself (bb-queue-lib.sh `closed_v2_close` / `closed_v2_reopen`), sourced as a host's shell would: the ITs never hand-write the marker.
    private BbFixtures.Outcome hostOp(String function, Map<String, String> extra) throws Exception {
        var lib = BbFixtures.OPS_BB.resolve("bb-queue-lib.sh");

        var all = new HashMap<>(extra);

        all.putIfAbsent("CLOSED_V2_LOCK_WAIT", "1");   // a polling waiter takes the lock for a moment: wait for it, but not 5 s per call

        return BbFixtures.run(List.of("bash", "-c", ". '" + lib + "'; " + function), env(all), null, null);
    }

    private BbFixtures.Outcome closeHost() throws Exception {
        return hostOp("closed_v2_close", Map.of());
    }

    /// Close a host that may be mid-race or have tickets in flight: the marker is written whatever the lockdown could do (rc 0, or 75 = lockdown pending).
    private void close() throws Exception {
        var out = closeHost();

        assertThat(out.rc()).as(out.stdout() + out.stderr()).isIn(0, CLOSE_PENDING_RC);
        assertThat(queue.resolve("CLOSED-V2")).exists();
    }

    private void open() throws Exception {
        var out = hostOp("closed_v2_reopen", Map.of());

        assertThat(out.rc()).as(out.stdout() + out.stderr()).isZero();
        assertThat(queue.resolve("CLOSED-V2")).doesNotExist();
    }

    /// Every path under the queue root but the marker itself: the refusal leaves exactly this set.
    private List<String> snapshot() throws IOException {
        try (Stream<Path> all = Files.walk(queue)) {
            return all.map(p -> queue.relativize(p).toString())
                      .filter(name -> !name.startsWith("CLOSED-V2"))   // the marker and its mode record: the close itself
                      .filter(name -> !name.startsWith("launches"))   // the ledger: a pre-S0A bb-build's reap rewrites it in the root before its ticket write fails; not a ticket
                      .sorted()
                      .toList();
        }
    }

    private List<String> files(String sub) throws IOException {
        try (Stream<Path> all = Files.list(queue.resolve(sub))) {
            return all.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    private void assertRefused(String what, int code, String stdout, String stderr, List<String> before) throws IOException {
        assertThat(code).as(what + "\n" + stdout + stderr).isEqualTo(CLOSED_RC);
        assertThat(stderr).contains(TEXT);
        assertThat(stdout).doesNotContain("queued ticket");
        assertThat(files("waiting")).isEmpty();
        assertThat(files("running")).isEmpty();
        assertThat(snapshot()).as("the queue tree is as it was").isEqualTo(before);
    }

    private void assertRefused(String what, BbFixtures.Outcome outcome, List<String> before) throws IOException {
        assertRefused(what, outcome.rc(), outcome.stdout(), outcome.stderr(), before);
    }

    // ---- the queue-lock race harness ------------------------------------------------------------------------------------------
    /// A process that holds the queue lock until destroyed (one process: `exec sleep` after taking the lock).
    private Process holdTheQueueLock() throws Exception {
        var held = dir.resolve("lock-held");
        var holder = BbFixtures.process(List.of("flock",
                                                queue.resolve(".lock").toString(),
                                                "sh",
                                                "-c",
                                                "touch '" + held + "'; exec sleep 300"),
                                        Map.of()).start();

        processes.add(holder);
        awaitTrue("the lock holder runs", () -> Files.exists(held));

        return holder;
    }

    /// Some process is queued on the SAME lock the holder holds: a "->" row of /proc/locks whose `MAJOR:MINOR:INODE` is the one on the holder's
    /// own row (device and inode, read from the kernel's row, so no filesystem's stat device numbering enters). The caller has then passed
    /// everything before its flock.
    private void awaitBlockedOnTheQueueLock(Process holder) throws Exception {
        var pids = new HashSet<Long>();

        pids.add(holder.pid());
        holder.descendants().forEach(h -> pids.add(h.pid()));
        awaitTrue("a process waits for the queue lock",
                  () -> {
                      try {
                          return blockedOnTheHoldersLock(Files.readAllLines(Path.of("/proc/locks")), pids);
                      } catch (IOException e) {
                          return false;
                      }
                  });
    }

    private static final Pattern LOCK_ID = Pattern.compile("^[0-9a-f]+:[0-9a-f]+:\\d+$");

    /// `lines` in /proc/locks format ("1: -> FLOCK ADVISORY WRITE <pid> <maj>:<min>:<inode> 0 EOF" is queued, no "->" is held): is a row queued on
    /// the device and inode of a lock one of `holderPids` holds? A queued lock on another device with the same inode number is not.
    static boolean blockedOnTheHoldersLock(List<String> lines, Set<Long> holderPids) {
        var held = new HashSet<String>();

        for (var line : lines) {
            var id = lockId(line);

            if (id != null && !line.contains("->") && holderPids.contains(lockPid(line))) {
                held.add(id);
            }
        }
        return lines.stream().anyMatch(line -> line.contains("->") && lockId(line) != null && held.contains(lockId(line)));
    }

    private static String lockId(String line) {
        return Arrays.stream(line.trim().split("\\s+")).filter(t -> LOCK_ID.matcher(t).matches()).findFirst().orElse(null);
    }

    private static long lockPid(String line) {
        var tokens = line.trim().split("\\s+");

        for (int i = 1; i < tokens.length; i++) {
            if (LOCK_ID.matcher(tokens[i]).matches()) {
                return Long.parseLong(tokens[i - 1]);
            }
        }
        return -1;
    }

    private static void awaitTrue(String what, BooleanSupplier condition) throws InterruptedException {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);

        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as(what).isLessThan(deadline);
            Thread.sleep(50);
        }
    }

    // ---- I1: a closed host takes no v1 work through any enqueue ------------------------------------------------------------
    @Test
    void bbBuild_onAClosedHost_isRefused_andLeavesTheQueueUntouched() throws Exception {
        var co = checkout("direct");

        close();
        var before = snapshot();
        var out = build(Map.of(), co, "-B", "test");

        assertRefused("bb-build", out, before);
        assertThat(co.resolve(".bb/queued")).doesNotExist();
    }

    @Test
    void bbBuild_ofABbMutateMutant_isRefused_andLeavesTheQueueUntouched() throws Exception {
        var co = checkout("mutant");

        close();
        var before = snapshot();
        var out = build(Map.of("BB_VIA", "bb-mutate:spec:m1", "BB_DEDUP", "0"), co, "-B", "test");

        assertRefused("bb-build of a bb-mutate mutant", out, before);
    }

    @Test
    void bbBuild_viaBbSubmit_onAClosedHost_isRefused_andLeavesTheQueueUntouched() throws Exception {
        var co = checkout("submit");
        var bin = Files.createDirectories(dir.resolve("bin"));

        Files.createSymbolicLink(home.resolve("tools"), BbFixtures.OPS_BB);
        Files.createDirectories(home.resolve("work/co"));
        Files.move(co, home.resolve("work/co").resolve(co.getFileName()));
        // the ssh stub runs the remote command here, with this test's HOME as the remote home (as BbSubmitIT's ssh.exec does)
        MacScripts.executable(bin.resolve("ssh"), "for last; do :; done\nexec bash -c \"$last\"\n");
        MacScripts.executable(bin.resolve("ps-plain"), "case \"$*\" in\n  *-A*) ;;\n  *ppid=,comm=*) echo '1 bash' ;;\nesac\n");
        close();
        var before = snapshot();
        var run = MacScripts.run(List.of("bash",
                                         MacScripts.SUBMIT.toString(),
                                         "builder@192.0.2.10",
                                         "~/work/co/" + co.getFileName(),
                                         "-B",
                                         "test"),
                                 MacScripts.env(Map.of("HOME",
                                                       home.toString(),
                                                       "PATH",
                                                       bin + ":/usr/bin:/bin",
                                                       "USER",
                                                       System.getProperty("user.name"),
                                                       "BB_OWNER",
                                                       OWNER,
                                                       "BB_SSH_KEY",
                                                       dir.resolve("key").toString(),
                                                       "TEMPER_MAC_PS",
                                                       bin.resolve("ps-plain").toString())),
                                 dir);

        assertRefused("bb-submit", run.rc(), run.out(), run.err(), before);
    }

    @Test
    void bbBuild_closedHost_refusesBeforeDedupCanAttachToAnOpenTicket() throws Exception {
        var first = checkout("dedup1");
        var queued = build(Map.of(), first, "-B", "test");
        var second = dir.resolve("work").resolve(OWNER + "-dedup2");

        assertThat(queued.rc()).as(queued.stderr()).isZero();
        assertThat(BbFixtures.run(List.of("git", "clone", "-q", first.toString(), second.toString()), Map.of(), null, null).rc()).isZero();
        assertThat(build(Map.of(), second, "-B", "test").rc()).as("open host: an identical build dedups (control)").isEqualTo(7);
        close();
        var before = snapshot();
        var out = build(Map.of(), second, "-B", "test");

        assertThat(out.stderr()).doesNotContain("dedup:");
        assertThat(out.rc()).as(out.stdout() + out.stderr()).isEqualTo(CLOSED_RC);
        assertThat(out.stderr()).contains(TEXT);
        assertThat(snapshot()).isEqualTo(before);
        assertThat(files("waiting")).hasSize(1);   // the ticket queued while the host was open stays: only new work is refused
    }

    @Test
    void bbHold_onAClosedHost_isRefused_andLeavesTheQueueUntouched() throws Exception {
        var ran = dir.resolve("ran");

        close();
        var before = snapshot();
        var out = hold("closedhold", ran);

        assertRefused("bb-hold", out, before);
        assertThat(ran).as("the held argv never ran").doesNotExist();
    }

    @Test
    void bbBuild_closedWhileItWaitsForTheQueueLock_isRefused() throws Exception {
        var co = checkout("race");
        var holder = holdTheQueueLock();
        var out = dir.resolve("race.out");
        var err = dir.resolve("race.err");
        var command = new ArrayList<>(List.of(BB_BUILD.toString(), co.toString(), "-B", "test"));
        var builder = BbFixtures.process(command, env(Map.of()));

        builder.redirectOutput(out.toFile());
        builder.redirectError(err.toFile());
        var call = builder.start();

        processes.add(call);
        awaitBlockedOnTheQueueLock(holder);
        var before = snapshot();

        close();   // after the caller started and passed everything before its flock, before it got the lock
        destroyTree(holder);
        assertThat(call.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertRefused("bb-build closed while waiting for the lock",
                      call.exitValue(),
                      Files.readString(out),
                      Files.readString(err),
                      before);
    }

    @Test
    void bbHold_closedWhileItWaitsForTheQueueLock_isRefused() throws Exception {
        var ran = dir.resolve("ran");
        var holder = holdTheQueueLock();
        var out = dir.resolve("race.out");
        var err = dir.resolve("race.err");
        var builder = BbFixtures.process(holdCommand("racehold", ran), env(Map.of()));

        builder.redirectOutput(out.toFile());
        builder.redirectError(err.toFile());
        var call = builder.start();

        processes.add(call);
        awaitBlockedOnTheQueueLock(holder);
        var before = snapshot();

        close();
        destroyTree(holder);
        assertThat(call.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertRefused("bb-hold closed while waiting for the lock",
                      call.exitValue(),
                      Files.readString(out),
                      Files.readString(err),
                      before);
        assertThat(ran).doesNotExist();
    }

    /// A copy of bb-build and its lib next to a stub bb-build-direct that touches a marker: BB_QUEUE=0 must be refused before the stub runs.
    private Path queueOffTools(Path ranMarker) throws Exception {
        var tools = Files.createDirectories(dir.resolve("tools"));

        for (var script : List.of("bb-build", "bb-queue-lib.sh")) {
            Files.copy(BbFixtures.OPS_BB.resolve(script), tools.resolve(script));
        }
        Files.setPosixFilePermissions(tools.resolve("bb-build"), java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));
        BbFixtures.executable(tools.resolve("bb-build-direct"), "#!/bin/sh\ntouch '" + ranMarker + "'\n");

        return tools;
    }

    private BbFixtures.Outcome queueOff(Path tools, Path co, Map<String, String> extra) throws Exception {
        var all = new HashMap<>(extra);

        all.put("BB_QUEUE", "0");

        return BbFixtures.run(List.of(tools.resolve("bb-build").toString(), co.toString(), "-B", "install"), env(all), null, null);
    }

    /// BB_QUEUE=0 writes no ticket and takes no lock, but runs a build: on a closed host it is refused before bb-build-direct.
    @Test
    void queueOff_onAClosedHost_isRefused_beforeBbBuildDirectRuns() throws Exception {
        var co = checkout("direct0");
        var ranMarker = dir.resolve("direct-ran");
        var tools = queueOffTools(ranMarker);

        close();
        var before = snapshot();
        var out = queueOff(tools, co, Map.of());

        assertRefused("BB_QUEUE=0 bb-build", out, before);
        assertThat(ranMarker).as("bb-build-direct never ran").doesNotExist();
        open();
        var reopened = queueOff(tools, co, Map.of());

        assertThat(reopened.rc()).as(reopened.stderr()).isZero();
        assertThat(ranMarker).as("I2: the open host runs it").exists();
    }

    /// m15: the refusal comes before the call touches the checkout: the granted run's `.bb/ticket` (the run identity, #80) survives it.
    @Test
    void queueOff_refusedOnAClosedHost_leavesTheCheckoutsTicketFileUntouched() throws Exception {
        var co = checkout("direct0ticket");
        var ticket = co.resolve(".bb/ticket");
        var ranMarker = dir.resolve("direct-ran");
        var tools = queueOffTools(ranMarker);

        Files.createDirectories(ticket.getParent());
        Files.writeString(ticket, "1795000000000000000-1\n");
        close();
        var out = queueOff(tools, co, Map.of());

        assertThat(out.rc()).as(out.stderr()).isEqualTo(CLOSED_RC);
        assertThat(ticket).as("a refused BB_QUEUE=0 call drops nothing").hasContent("1795000000000000000-1\n");
        assertThat(ranMarker).doesNotExist();
    }

    // ---- F4: the production root's closure cannot be bypassed by a caller-set variable ---------------------------------------------
    /// The ITs run with HOME=<tmp>, so `<home>/work/queue` is the production root of the call and BB_TEST_QUEUE_ROOT=alt is the caller's choice
    /// of another one. `alt` is open here; the closed production root must refuse whatever the variable says.
    private Path openAltRoot() throws IOException {
        var alt = Files.createDirectories(dir.resolve("alt"));

        for (var sub : List.of("waiting", "running", "done")) {
            Files.createDirectories(alt.resolve(sub));   // the lib creates them at every call: the tree must be complete before the first one
        }
        Files.createFile(alt.resolve(".lock"));

        return alt;
    }

    /// The alt root's tickets and marker. `launches*` (the ledger and its temp file) is left out: an open alt root's waiter rewrites it by temp file + rename at
    /// any moment, which made a plain walk throw NoSuchFileException (red run lanes0e-red, 2026-11-30); the invariant is about tickets.
    private List<String> altTree(Path alt) throws IOException {
        try (Stream<Path> all = Files.walk(alt)) {
            return all.map(p -> alt.relativize(p).toString())
                      .filter(name -> !name.startsWith("launches"))
                      .sorted()
                      .toList();
        } catch (java.io.UncheckedIOException e) {
            return altTree(alt);   // a ledger temp file vanished between the listing and its stat: look again
        }
    }

    @Test
    void bbBuild_productionRootClosed_isRefusedWhateverTheTestRootVariableSays() throws Exception {
        var alt = openAltRoot();
        var viaAlt = Map.of("BB_TEST_QUEUE_ROOT", alt.toString());
        var control = build(viaAlt, checkout("altopen"), "-B", "test");

        assertThat(control.rc()).as("control: an open alt root queues there\n" + control.stderr()).isZero();
        assertThat(altTree(alt)).as("the ticket is in alt").anyMatch(name -> name.startsWith("waiting/"));
        close();
        var before = altTree(alt);
        var out = build(viaAlt, checkout("altclosed"), "-B", "test");

        assertThat(out.rc()).as(out.stdout() + out.stderr()).isEqualTo(CLOSED_RC);
        assertThat(out.stderr()).contains(TEXT);
        assertThat(out.stdout()).doesNotContain("queued ticket");
        assertThat(altTree(alt)).as("the alt root is as it was").isEqualTo(before);
    }

    @Test
    void bbHold_productionRootClosed_isRefusedWhateverTheTestRootVariableSays() throws Exception {
        var alt = openAltRoot();
        var viaAlt = Map.of("BB_TEST_QUEUE_ROOT", alt.toString());
        var ranOpen = dir.resolve("ran-open");
        var control = hold("altopenhold", ranOpen, viaAlt);

        assertThat(control.stderr()).as("control: an open alt root grants").contains("granted ");
        assertThat(ranOpen).exists();
        close();
        var before = altTree(alt);
        var ranClosed = dir.resolve("ran-closed");
        var out = hold("altclosedhold", ranClosed, viaAlt);

        assertThat(out.rc()).as(out.stdout() + out.stderr()).isEqualTo(CLOSED_RC);
        assertThat(out.stderr()).contains(TEXT);
        assertThat(ranClosed).as("the held argv never ran").doesNotExist();
        assertThat(altTree(alt)).isEqualTo(before);
    }

    @Test
    void queueOff_productionRootClosed_isRefusedWhateverTheTestRootVariableSays() throws Exception {
        var alt = openAltRoot();
        var ranMarker = dir.resolve("direct-ran");
        var tools = queueOffTools(ranMarker);
        var viaAlt = Map.of("BB_TEST_QUEUE_ROOT", alt.toString());
        var co = checkout("direct0alt");

        assertThat(queueOff(tools, co, viaAlt).rc()).as("control: an open alt root runs it").isZero();
        assertThat(ranMarker).exists();
        Files.delete(ranMarker);
        close();
        var out = queueOff(tools, co, viaAlt);

        assertThat(out.rc()).as(out.stdout() + out.stderr()).isEqualTo(CLOSED_RC);
        assertThat(out.stderr()).contains(TEXT);
        assertThat(ranMarker).as("bb-build-direct never ran").doesNotExist();
    }

    /// The seam still drives a closed root: a closed alt root refuses while the production root is open (the other half of the check).
    @Test
    void bbBuild_aClosedTestRoot_isRefused_whileTheProductionRootIsOpen() throws Exception {
        var alt = openAltRoot();

        Files.writeString(alt.resolve("CLOSED-V2"), "");
        var before = altTree(alt);
        var out = build(Map.of("BB_TEST_QUEUE_ROOT", alt.toString()), checkout("altclosedroot"), "-B", "test");

        assertThat(out.rc()).as(out.stdout() + out.stderr()).isEqualTo(CLOSED_RC);
        assertThat(out.stderr()).contains(TEXT);
        assertThat(altTree(alt)).isEqualTo(before);
        assertThat(files("waiting")).as("the open production root was not used either").isEmpty();
    }

    // ---- m07: CLOSED-V2 of any file type closes the host ---------------------------------------------------------------------------
    @Test
    void aDirectoryNamedClosedV2_closesTheHost() throws Exception {
        var co = checkout("dirmarker");

        Files.createDirectory(queue.resolve("CLOSED-V2"));
        var before = snapshot();
        var out = build(Map.of(), co, "-B", "test");

        assertRefused("bb-build with CLOSED-V2 a directory", out, before);
    }

    // ---- the lock-race harness: the matcher itself -------------------------------------------------------------------------------
    @Test
    void aQueuedLockOnAnotherDeviceWithTheSameInode_isNotTheHoldersLock() {
        var held = "1: FLOCK  ADVISORY  WRITE 4242 08:01:777 0 EOF";
        var otherDevice = "2: -> FLOCK  ADVISORY  WRITE 4300 09:00:777 0 EOF";
        var sameLock = "2: -> FLOCK  ADVISORY  WRITE 4300 08:01:777 0 EOF";

        assertThat(blockedOnTheHoldersLock(List.of(held, otherDevice), Set.of(4242L))).isFalse();
        assertThat(blockedOnTheHoldersLock(List.of(held, sameLock), Set.of(4242L))).isTrue();
        assertThat(blockedOnTheHoldersLock(List.of(held), Set.of(4242L))).as("nobody queued").isFalse();
        assertThat(blockedOnTheHoldersLock(List.of(held, sameLock), Set.of(1L))).as("the row is not the holder's").isFalse();
    }

    // ---- I2: inert while the file is absent -------------------------------------------------------------------------------
    @Test
    void bbBuild_onAnOpenHost_queuesAsBefore() throws Exception {
        var co = checkout("open");
        var out = build(Map.of(), co, "-B", "test");

        assertThat(out.rc()).as(out.stderr()).isZero();
        assertThat(out.stderr()).doesNotContain(TEXT);
        assertThat(out.stdout()).contains("queued ticket=");
        assertThat(files("waiting")).hasSize(1);
    }

    @Test
    void bbHold_onAnOpenHost_isGrantedAndRunsItsArgv() throws Exception {
        var ran = dir.resolve("ran");
        var out = hold("openhold", ran);

        assertThat(out.stderr()).doesNotContain(TEXT).contains("granted ");
        assertThat(ran).as("the held argv ran: the ticket was granted").exists();
        assertThat(files("waiting")).isEmpty();
        assertThat(files("running")).isEmpty();
        assertThat(files("done")).hasSize(1);
    }

    // ---- I3: rollback is the file's removal alone ---------------------------------------------------------------------------
    @Test
    void deletingTheFile_restoresBbBuild_withNoStateLeftBehindByTheRefusal() throws Exception {
        var co = checkout("rollback");

        close();
        var before = snapshot();

        assertRefused("closed", build(Map.of(), co, "-B", "test"), before);
        open();
        assertThat(snapshot()).as("deleting the file leaves the queue tree as it was before the refusal").isEqualTo(before);
        var out = build(Map.of(), co, "-B", "test");

        assertThat(out.rc()).as(out.stderr()).isZero();
        assertThat(files("waiting")).hasSize(1);
    }

    @Test
    void deletingTheFile_restoresBbHold_forTheSameHolderName() throws Exception {
        var ran = dir.resolve("ran");

        close();
        var before = snapshot();

        assertRefused("closed", hold("rollbackhold", ran), before);
        open();
        assertThat(snapshot()).isEqualTo(before);
        var out = hold("rollbackhold", ran);

        assertThat(out.stderr()).doesNotContain(TEXT).contains("granted ");
        assertThat(ran).exists();
    }

    // ---- F3: the queue root itself refuses the write, whatever program, copy or name makes it ----------------------------------------
    /// The pre-S0A bb-build, bb-queue-lib.sh and bb-hold (S0A's BB_*_PRES0A pins; their md5 is asserted against the pin in install-bb-fields.sh), copied under the
    /// names the host uses: bb-build must be NAMED bb-build (its waiter is found by `pgrep -f "bb-build __run"`), bb-hold likewise.
    private Path preS0aTools() throws Exception {
        var tools = Files.createDirectories(dir.resolve("pres0a-tools"));
        var pins = Files.readString(BbFixtures.OPS_BB.resolve("install-bb-fields.sh"));

        for (var file : List.of(List.of("bb-build", "BB_BUILD_PRES0A"), List.of("bb-queue-lib.sh", "BB_LIB_PRES0A"), List.of("bb-hold", "BB_HOLD_PRES0A"))) {
            var matcher = Pattern.compile("readonly " + file.get(1) + "=([0-9a-f]{32})").matcher(pins);

            assertThat(matcher.find()).as(file.get(1) + " is pinned").isTrue();
            try (var in = BbClosedV2IT.class.getResourceAsStream("/bb/" + file.get(0) + ".pres0a.prev")) {
                assertThat(in).as("resource " + file.get(0)).isNotNull();
                var copy = tools.resolve(file.get(0));

                Files.write(copy, in.readAllBytes());
                assertThat(BbFixtures.md5(copy)).as(file.get(0) + " is the pre-S0A file").isEqualTo(matcher.group(1));
                Files.setPosixFilePermissions(copy, java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));
            }
        }

        return tools;
    }

    private Map<String, String> runningEnv(Path ranMarker) throws IOException {
        var mvn = BbFixtures.executable(dir.resolve("stub/mvn-marks"), "#!/bin/sh\ntouch '" + ranMarker + "'\n");

        return Map.of("BB_TEST_MVN", mvn.toString(), "BB_MAX_REACTORS", "3");
    }

    private void assertNotRoot() throws Exception {
        assertThat(BbFixtures.run(List.of("id", "-u"), Map.of(), null, null).stdout().trim())
            .as("a root user ignores directory modes: this row would prove nothing").isNotEqualTo("0");
    }

    @Test
    void preS0aBbBuild_underTheNameBbBuild_onAClosedRoot_isRefused_andNothingLandsInTheQueue() throws Exception {
        assertNotRoot();
        var tools = preS0aTools();
        var co = checkout("oldbuild");
        var ran = dir.resolve("old-build-ran");

        var closing = closeHost();

        assertThat(closing.rc()).as(closing.stderr()).isZero();
        var before = snapshot();
        var out = BbFixtures.run(List.of(tools.resolve("bb-build").toString(), co.toString(), "-B", "test"), env(runningEnv(ran)), null, null);

        var landed = QUEUED.matcher(out.stdout());

        if (landed.find()) {
            tickets.add(landed.group(1));   // the red run: its waiter is cleaned up with the test
        }
        assertThat(out.rc()).as("the pre-S0A bb-build must not succeed\n" + out.stdout() + out.stderr()).isNotZero();
        assertThat(out.stdout()).doesNotContain("queued ticket");
        assertThat(files("waiting")).as("no ticket landed in waiting/").isEmpty();
        assertThat(files("running")).isEmpty();
        assertThat(snapshot()).as("the queue tree is as it was").isEqualTo(before);
        assertThat(ran).as("maven never ran").doesNotExist();
    }

    @Test
    void preS0aBbHold_onAClosedRoot_isRefused_andItsArgvDoesNotRun() throws Exception {
        assertNotRoot();
        var tools = preS0aTools();
        var ran = dir.resolve("old-hold-ran");

        var closing = closeHost();

        assertThat(closing.rc()).as(closing.stderr()).isZero();
        var before = snapshot();
        var out = BbFixtures.run(List.of(tools.resolve("bb-hold").toString(), OWNER, "1", "--container", "oldhold", "--", "touch", ran.toString()),
                                 env(Map.of()),
                                 null,
                                 null);

        assertThat(out.rc()).as("the pre-S0A bb-hold must not be granted\n" + out.stdout() + out.stderr()).isNotZero();
        assertThat(out.stderr()).doesNotContain("granted ");
        assertThat(ran).as("the held argv never ran").doesNotExist();
        assertThat(files("waiting")).isEmpty();
        assertThat(files("running")).isEmpty();
        assertThat(snapshot()).isEqualTo(before);
    }

    /// Any program: a plain shell write into either directory fails on a closed root (the enforcer is the root's own mode, not a check in a tool).
    @Test
    void aClosedRoot_refusesAnyWriteIntoWaitingAndRunning_whateverTheProgram() throws Exception {
        assertNotRoot();
        var closing = closeHost();

        assertThat(closing.rc()).as(closing.stderr()).isZero();
        for (var sub : List.of("waiting", "running")) {
            var write = BbFixtures.run(List.of("sh", "-c", "echo x > '" + queue.resolve(sub).resolve("planted") + "'"), Map.of(), null, null);

            assertThat(write.rc()).as("a write into " + sub + "/ on a closed root: " + write.stderr()).isNotZero();
            assertThat(files(sub)).isEmpty();
        }
    }

    /// Reopening undoes exactly this: a pre-S0A copy, which knows nothing of the marker, queues again.
    @Test
    void reopening_letsAPreS0aBbBuildQueueAgain() throws Exception {
        assertNotRoot();
        var tools = preS0aTools();
        var co = checkout("oldreopen");

        close();
        open();
        var out = BbFixtures.run(List.of(tools.resolve("bb-build").toString(), co.toString(), "-B", "test"), env(Map.of()), null, null);
        var matcher = QUEUED.matcher(out.stdout());

        assertThat(out.rc()).as(out.stdout() + out.stderr()).isZero();
        assertThat(matcher.find()).as(out.stdout()).isTrue();
        tickets.add(matcher.group(1));
        assertThat(files("waiting")).hasSize(1);
    }

    /// Tickets in flight need both directories to move on (waiting -> running -> done): closing such a root writes the marker only, says so (rc 75),
    /// and the ticket still moves; closing again once it is empty locks the root.
    @Test
    void closingARootWithATicketInFlight_writesTheMarkerOnly_andLocksOnceTheRootIsEmpty() throws Exception {
        assertNotRoot();
        var co = checkout("inflight");
        var queued = build(Map.of(), co, "-B", "test");

        assertThat(queued.rc()).as(queued.stderr()).isZero();
        var ticket = files("waiting").get(0);
        var first = closeHost();

        assertThat(first.rc()).as(first.stdout() + first.stderr()).isEqualTo(CLOSE_PENDING_RC);
        assertThat(queue.resolve("CLOSED-V2")).exists();
        assertThat(Files.isWritable(queue.resolve("waiting"))).as("the drain still needs waiting/ writable").isTrue();
        assertThat(Files.isWritable(queue.resolve("running"))).as("a queued ticket still has to be granted into running/").isTrue();
        assertThat(BbFixtures.run(List.of("mv", queue.resolve("waiting").resolve(ticket).toString(), queue.resolve("done").resolve(ticket).toString()), Map.of(), null, null).rc())
            .as("the in-flight ticket moves on").isZero();
        var second = closeHost();

        assertThat(second.rc()).as(second.stdout() + second.stderr()).isZero();
        assertThat(Files.isWritable(queue.resolve("waiting"))).isFalse();
        assertThat(Files.isWritable(queue.resolve("running"))).isFalse();
    }

    /// A ticket running at close time keeps running/ writable (it must reach done/), but waiting/ is empty, so the only door in is locked at once:
    /// a pre-S0A bb-build is refused while the host drains. Close again once running/ is empty and everything is locked.
    @Test
    void closingARootWithOnlyARunningTicket_locksWaitingAtOnce_andLocksRunningWhenItHasDrained() throws Exception {
        assertNotRoot();
        var tools = preS0aTools();
        var co = checkout("runninginflight");

        Files.writeString(queue.resolve("running/inflight"), "id=inflight\n");
        var first = closeHost();

        assertThat(first.rc()).as(first.stdout() + first.stderr()).isEqualTo(CLOSE_PENDING_RC);
        assertThat(Files.isWritable(queue.resolve("waiting"))).as("nothing queued: the door in is locked").isFalse();
        assertThat(Files.isWritable(queue.resolve("running"))).as("the running ticket still has to finish").isTrue();
        var out = BbFixtures.run(List.of(tools.resolve("bb-build").toString(), co.toString(), "-B", "test"), env(Map.of()), null, null);
        var landed = QUEUED.matcher(out.stdout());

        if (landed.find()) {
            tickets.add(landed.group(1));
        }
        assertThat(out.rc()).as("the pre-S0A bb-build is refused while the host drains\n" + out.stdout() + out.stderr()).isNotZero();
        assertThat(files("waiting")).isEmpty();
        if (Files.exists(queue.resolve("running/inflight"))) {   // the pre-S0A bb-build's reap may already have moved the orphan on: either way it must reach done/
            Files.move(queue.resolve("running/inflight"), queue.resolve("done/inflight"));
        }
        assertThat(queue.resolve("done/inflight")).as("the running ticket reached done/ through the still-writable running/").exists();
        var second = closeHost();

        assertThat(second.rc()).as(second.stdout() + second.stderr()).isZero();
        assertThat(Files.isWritable(queue.resolve("running"))).isFalse();
    }

    /// The lockdown takes the queue lock like every ticket write: with the lock held elsewhere, closing writes the marker, says so (rc 75) and locks nothing.
    @Test
    void closingWhileTheQueueLockIsHeld_writesTheMarkerOnly_andLocksNothing() throws Exception {
        assertNotRoot();
        var holder = holdTheQueueLock();
        var out = closeHost();

        assertThat(out.rc()).as(out.stdout() + out.stderr()).isEqualTo(CLOSE_PENDING_RC);
        assertThat(queue.resolve("CLOSED-V2")).exists();
        assertThat(Files.isWritable(queue.resolve("waiting"))).isTrue();
        assertThat(Files.isWritable(queue.resolve("running"))).isTrue();
        destroyTree(holder);
        assertThat(closeHost().rc()).as("once the lock is free it completes").isZero();
        assertThat(Files.isWritable(queue.resolve("waiting"))).isFalse();
    }

    /// A `chmod` earlier on the PATH than the real one: the breaking inputs of the read-back (it fails, it silently does nothing, or the directory is made writable
    /// again right after it), without needing a filesystem that misbehaves.
    private BbFixtures.Outcome closeWithChmod(String body) throws Exception {
        var shims = Files.createDirectories(dir.resolve("chmod-shim"));

        BbFixtures.executable(shims.resolve("chmod"), "#!/bin/sh\n" + body + "\n");

        return hostOp("closed_v2_close", Map.of("PATH", shims + ":" + System.getenv("PATH")));
    }

    private void assertNotLockedAndSaid(BbFixtures.Outcome out) {
        assertThat(out.rc()).as("rc 0 means locked; here nothing is: " + out.stdout() + out.stderr()).isEqualTo(CLOSE_UNVERIFIED_RC);
        assertThat(queue.resolve("CLOSED-V2")).as("the marker is written: the S0A tools refuse").exists();
        assertThat(out.stderr()).contains("closed_v2_close").contains("waiting").contains("running");
        assertThat(Files.isWritable(queue.resolve("waiting"))).isTrue();
        assertThat(Files.isWritable(queue.resolve("running"))).isTrue();
    }

    /// L1: a chmod that fails used to leave rc 0 (its status was never read). Read-back row: only the mode of the directories is looked at.
    @Test
    void closing_whenTheChmodFails_isNotZero_andDoesNotClaimALock() throws Exception {
        assertNotRoot();
        assertNotLockedAndSaid(closeWithChmod("exit 1"));
    }

    /// L1: a chmod that reports success and changes nothing (a filesystem that ignores modes): the read-back alone catches it, no write is attempted.
    @Test
    void closing_whenTheChmodSilentlyDoesNothing_isNotZero_andDoesNotClaimALock() throws Exception {
        assertNotRoot();
        assertNotLockedAndSaid(closeWithChmod("exit 0"));
    }

    /// L1: a directory made writable again between the chmod and the return (the chmod runs, then another process undoes it): not locked, not rc 0.
    @Test
    void closing_whenADirectoryIsMadeWritableAgainAfterTheChmod_isNotZero() throws Exception {
        assertNotRoot();
        assertNotLockedAndSaid(closeWithChmod("/bin/chmod \"$@\"; shift; /bin/chmod u+w \"$@\""));
    }

    /// L1: only one of the two directories failing to lock is still not locked (waiting/ locks, running/ stays writable).
    @Test
    void closing_whenOnlyRunningStaysWritable_isNotZero() throws Exception {
        assertNotRoot();
        var out = closeWithChmod("case \"$2\" in */running) exit 0;; esac; exec /bin/chmod \"$@\"");

        assertThat(out.rc()).as(out.stdout() + out.stderr()).isEqualTo(CLOSE_UNVERIFIED_RC);
        assertThat(Files.isWritable(queue.resolve("waiting"))).isFalse();
        assertThat(Files.isWritable(queue.resolve("running"))).isTrue();
        assertThat(out.stderr()).contains("running");
    }

    /// The control of the four rows above: with the real chmod the same call is rc 0 and both directories are read-only.
    @Test
    void closing_withTheRealChmod_isZero_andBothDirectoriesAreReadOnly() throws Exception {
        assertNotRoot();
        var out = closeHost();

        assertThat(out.rc()).as(out.stdout() + out.stderr()).isZero();
        assertThat(Files.isWritable(queue.resolve("waiting"))).isFalse();
        assertThat(Files.isWritable(queue.resolve("running"))).isFalse();
    }

    /// H: a directory that is gone is not locked: rc 0 never covers it (the lib's `mkdir -p` at source time would remake it 775 later). The directory is removed after
    /// the lib is sourced and before the close, as a race would do.
    @Test
    void closing_whenRunningIsMissing_isNotZero_andDoesNotRecreateIt() throws Exception {
        assertNotRoot();
        var out = hostOp("rmdir \"$Q/running\"; closed_v2_close", Map.of());

        assertThat(out.rc()).as(out.stdout() + out.stderr()).isEqualTo(CLOSE_UNVERIFIED_RC);
        assertThat(queue.resolve("CLOSED-V2")).exists();
        assertThat(queue.resolve("running")).doesNotExist();
        assertThat(out.stderr()).contains("running");
    }

    private String mode(String sub) throws IOException {
        return java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(queue.resolve(sub)));
    }

    private void setMode(String sub, String mode) throws IOException {
        Files.setPosixFilePermissions(queue.resolve(sub), java.nio.file.attribute.PosixFilePermissions.fromString(mode));
    }

    /// M: reopening gives each directory back the mode it had before the close, group write included (cloudbb-10's are 775; `chmod u+w` gave 755).
    @Test
    void closeThenReopen_restoresTheModesTheDirectoriesHadBefore_groupWriteIncluded() throws Exception {
        assertNotRoot();
        setMode("waiting", "rwxrwxr-x");
        setMode("running", "rwxrwxr-x");
        assertThat(closeHost().rc()).isZero();
        assertThat(mode("waiting")).isEqualTo("r-xr-xr-x");
        open();
        assertThat(mode("waiting")).isEqualTo("rwxrwxr-x");
        assertThat(mode("running")).isEqualTo("rwxrwxr-x");
    }

    /// M: a directory that was already read-only before the close is read-only after the reopen (the restore is not "make writable").
    @Test
    void closeThenReopen_givesAnAlreadyReadOnlyDirectoryBackReadOnly() throws Exception {
        assertNotRoot();
        setMode("waiting", "r-xr-xr-x");
        setMode("running", "rwxr-xr-x");   // not the host umask's choice
        assertThat(closeHost().rc()).isZero();
        open();
        assertThat(mode("waiting")).isEqualTo("r-xr-xr-x");
        assertThat(mode("running")).isEqualTo("rwxr-xr-x");
    }

    /// M: the modes are recorded at the FIRST close only: a close that finds the directories half locked (rc 75, then again) must not record the locked modes as the original.
    @Test
    void closeTwice_beforeTheRootIsEmpty_stillRestoresTheOriginalModes() throws Exception {
        assertNotRoot();
        setMode("waiting", "rwxrwxr-x");
        setMode("running", "rwxrwxr-x");
        Files.writeString(queue.resolve("running/inflight"), "id=inflight\n");
        assertThat(closeHost().rc()).isEqualTo(CLOSE_PENDING_RC);
        assertThat(mode("waiting")).as("waiting/ was empty, so it is locked at once").isEqualTo("r-xr-xr-x");
        Files.delete(queue.resolve("running/inflight"));
        assertThat(closeHost().rc()).isZero();
        open();
        assertThat(mode("waiting")).isEqualTo("rwxrwxr-x");
        assertThat(mode("running")).isEqualTo("rwxrwxr-x");
    }
}
