package org.pragmatica.temper.dist;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
/// before the ticket file is written (and, for bb-build, before reap and before dedup can attach). Both refuse with exit 3 and
/// `closed for v2: use temper` on stderr and leave the queue tree byte-for-byte as it was. `BB_QUEUE=0` writes no ticket but runs a
/// build all the same: it is refused too, before `bb-build-direct` is reached. bb-test, bb-mutate, bb-submit and bb-temper reach one of
/// those two sites; the rows below drive bb-submit (through an ssh stub that runs the remote command locally) and a bb-mutate-marked
/// bb-build call (BB_VIA bb-mutate:..., no dedup key), the rest are the same bb-build call.
///
/// I1 refuses at every enqueue, I2 the check is inert while the file is absent, I3 the file's removal alone restores enqueue.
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
        return BbFixtures.run(holdCommand(name, ran), env(Map.of()), null, null);
    }

    private void close() throws IOException {
        Files.writeString(queue.resolve("CLOSED-V2"), "");
    }

    private void open() throws IOException {
        Files.delete(queue.resolve("CLOSED-V2"));
    }

    /// Every path under the queue root but the marker itself: the refusal leaves exactly this set.
    private List<String> snapshot() throws IOException {
        try (Stream<Path> all = Files.walk(queue)) {
            return all.map(p -> queue.relativize(p).toString())
                      .filter(name -> !name.equals("CLOSED-V2"))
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
        assertThat(code).as(what + "\n" + stdout + stderr).isEqualTo(3);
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

    /// Some process is queued on the queue lock: a "->" row of /proc/locks for its inode. The caller has then passed everything before its flock.
    private void awaitBlockedOnTheQueueLock() throws Exception {
        var inode = Files.getAttribute(queue.resolve(".lock"), "unix:ino").toString();

        awaitTrue("a process waits for the queue lock",
                  () -> {
                      try {
                          return Files.readAllLines(Path.of("/proc/locks"))
                                      .stream()
                                      .anyMatch(line -> line.contains("->") && line.contains(":" + inode + " "));
                      } catch (IOException e) {
                          return false;
                      }
                  });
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
        assertThat(out.rc()).as(out.stdout() + out.stderr()).isEqualTo(3);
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
        awaitBlockedOnTheQueueLock();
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
        awaitBlockedOnTheQueueLock();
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

    /// BB_QUEUE=0 writes no ticket and takes no lock, but runs a build: on a closed host it is refused before bb-build-direct.
    @Test
    void queueOff_onAClosedHost_isRefused_beforeBbBuildDirectRuns() throws Exception {
        var co = checkout("direct0");
        var tools = Files.createDirectories(dir.resolve("tools"));
        var ranMarker = dir.resolve("direct-ran");

        for (var script : List.of("bb-build", "bb-queue-lib.sh")) {
            Files.copy(BbFixtures.OPS_BB.resolve(script), tools.resolve(script));
        }
        Files.setPosixFilePermissions(tools.resolve("bb-build"), java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));
        BbFixtures.executable(tools.resolve("bb-build-direct"), "#!/bin/sh\ntouch '" + ranMarker + "'\n");
        close();
        var before = snapshot();
        var out = BbFixtures.run(List.of(tools.resolve("bb-build").toString(), co.toString(), "-B", "install"),
                                 env(Map.of("BB_QUEUE", "0")),
                                 null,
                                 null);

        assertRefused("BB_QUEUE=0 bb-build", out, before);
        assertThat(ranMarker).as("bb-build-direct never ran").doesNotExist();
        open();
        var reopened = BbFixtures.run(List.of(tools.resolve("bb-build").toString(), co.toString(), "-B", "install"),
                                  env(Map.of("BB_QUEUE", "0")),
                                  null,
                                  null);

        assertThat(reopened.rc()).as(reopened.stderr()).isZero();
        assertThat(ranMarker).as("I2: the open host runs it").exists();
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
}
