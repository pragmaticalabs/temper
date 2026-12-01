package org.pragmatica.temper.dist;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.testsupport.ChildReaper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;


/// Test child processes never outlive their test (the bigboy incident of #114: 12 orphan `sh` loops, up to 7 days, from
/// BbCoGcIT's holder, whose test destroyed the `flock` and not the `sh` below it). Three layers, each pinned here:
/// `BbFixtures.destroyTree` (the teardown a test calls), `ChildReaper` / `ReapChildrenExtension` (what is left after the
/// test, on every exit path), and a bound inside every shell wait loop of the tests (the last resort when both are bypassed).
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ChildLeakIT {
    private static final String HOLDER_LOOP = "touch %s; n=0; while [ ! -e %s ] && [ $n -lt 3000 ]; do sleep 0.1; n=$((n + 1)); done";

    private static long leakedForTheNextTest;

    /// The holder of BbCoGcIT: `flock` runs a `sh` that loops until a release file exists. Returns once the loop runs.
    private static Process holder(Path dir) throws Exception {
        var held = dir.resolve("held");
        var holder = BbFixtures.process("flock", dir.resolve("lock").toString(), "sh", "-c", HOLDER_LOOP.formatted(held, dir.resolve("release"))).start();

        for (var i = 0; i < 200 && !Files.exists(held); i++) {
            Thread.sleep(50);
        }

        assertThat(held).as("control: the holder runs its loop").exists();
        assertThat(holder.descendants().count()).as("control: the loop is a child of flock, not flock itself").isPositive();

        return holder;
    }

    private static List<Long> pidsOf(Process holder) {
        return Stream.concat(Stream.of(holder.pid()), holder.descendants().map(ProcessHandle::pid)).toList();
    }

    private static boolean anyAlive(List<Long> pids) {
        return pids.stream().anyMatch(pid -> ProcessHandle.of(pid).filter(ProcessHandle::isAlive).isPresent());
    }

    /// The old teardown: destroying the `flock` re-parents the loop to init and leaves it running. This control makes the
    /// next tests' "gone" mean something: the instrument sees an orphan. The orphan is reaped here so the control leaks nothing.
    @Test
    @Order(1)
    void control_destroyingOnlyTheFlock_leavesTheLoopRunning(@TempDir Path dir) throws Exception {
        assumeTrue(BbFixtures.linux(), "flock and /proc");
        var holder = holder(dir);
        var pids = pidsOf(holder);

        try {
            holder.destroyForcibly();
            holder.waitFor();
            assertThat(anyAlive(pids.subList(1, pids.size()))).as("the old pattern leaks the loop (quoted incident)").isTrue();
        } finally {
            ChildReaper.reap();
        }

        assertThat(anyAlive(pids)).as("the reaper removed the control's orphan").isFalse();
    }

    /// The body fails on purpose while the holder waits (caught by the test itself): the teardown in `finally` still removes
    /// the holder and everything below it. Mutation: `destroyTree` kills the root only -> the loop survives -> red.
    @Test
    @Order(2)
    void aFailingBody_stillLeavesNoDescendant(@TempDir Path dir) throws Exception {
        assumeTrue(BbFixtures.linux(), "flock and /proc");
        var holder = holder(dir);
        var pids = pidsOf(holder);
        var failed = false;

        try {
            assertThat("the body").as("a failure while the holder waits").isEqualTo("anything else");
        } catch (AssertionError expected) {
            failed = true;
        } finally {
            BbFixtures.destroyTree(holder);
        }

        assertThat(failed).as("control: the body did fail inside the try").isTrue();
        assertThat(anyAlive(pids)).as("no pid of the holder's tree survives").isFalse();
    }

    /// A holder whose shell forks a child of its own, which runs a `sleep` (three levels; no `exec`, which would fold the middle one away): all go.
    @Test
    @Order(3)
    void aHolderThatForks_losesItsGrandchildToo(@TempDir Path dir) throws Exception {
        assumeTrue(BbFixtures.linux(), "sh and /proc");
        var pidFile = dir.resolve("grandchild");
        var holder = BbFixtures.process("sh", "-c", "sh -c 'echo $$ > " + pidFile + "; sleep 600; :' & wait").start();

        for (var i = 0; i < 200 && !Files.exists(pidFile); i++) {
            Thread.sleep(50);
        }
        assertThat(pidFile).as("control: the grandchild runs").exists();
        var pids = pidsOf(holder);

        BbFixtures.destroyTree(holder);

        assertThat(pids.size()).as("control: the tree had a grandchild").isGreaterThan(2);
        assertThat(anyAlive(pids)).isFalse();
    }

    /// The reaper finds what no teardown names: a holder is started and its root destroyed (an orphan, no descendant of this
    /// JVM any more), and `reap` still kills it through the mark in its environment. Mutation: reap descendants only -> red.
    @Test
    @Order(4)
    void theReaper_findsAnOrphanReparentedToInit(@TempDir Path dir) throws Exception {
        assumeTrue(BbFixtures.linux(), "flock and /proc");
        var holder = holder(dir);
        var loop = holder.descendants().map(ProcessHandle::pid).toList();

        holder.destroyForcibly();
        holder.waitFor();
        assertThat(anyAlive(loop)).as("control: an orphan is alive before reap").isTrue();

        var reaped = ChildReaper.reap();

        assertThat(anyAlive(loop)).as("reaped: " + reaped).isFalse();
        assertThat(reaped).as("the loop is named in the report").anyMatch(line -> line.startsWith(loop.get(0) + " "));
    }

    /// Leaves a marked orphan behind on purpose, for the next test to find gone: the extension runs after every test.
    @Test
    @Order(5)
    void leavesAnOrphanBehind_forTheExtensionToReap(@TempDir Path dir) throws Exception {
        assumeTrue(BbFixtures.linux(), "flock and /proc");
        var holder = holder(dir);

        leakedForTheNextTest = holder.descendants().map(ProcessHandle::pid).findFirst().orElseThrow();
        holder.destroyForcibly();
        holder.waitFor();
        assertThat(ProcessHandle.of(leakedForTheNextTest).filter(ProcessHandle::isAlive)).as("control: the orphan is alive at the end of the test").isPresent();
    }

    /// Mutation: drop `ReapChildrenExtension` from the service file (or the autodetection property) -> the orphan lives -> red.
    @Test
    @Order(6)
    void theExtension_reapedWhatTheLastTestLeft() {
        assumeTrue(BbFixtures.linux(), "flock and /proc");
        assertThat(leakedForTheNextTest).as("test 5 ran first").isPositive();
        assertThat(ProcessHandle.of(leakedForTheNextTest).filter(ProcessHandle::isAlive)).as("reaped after the test that leaked it").isEmpty();
    }

    /// The last resort: a wait loop of a shell stand-in ends by itself. Every `do sleep` loop in the tests' shell text names a
    /// counter bound (`-lt N` / `-ge N`) in its condition. Mutation: delete the bound from one loop -> red, naming the file.
    @Test
    @Order(7)
    void everyShellWaitLoopInTheTests_isBounded() throws IOException {
        var loop = java.util.regex.Pattern.compile("(?:\\b|(?<=\\\\n))(while|until)\\s+(?=[\\[:{!]|true)((?:(?!\\bdo\\b).){0,400}?)\\bdo\\s+sleep\\s+[0-9.]+", java.util.regex.Pattern.DOTALL);
        var unbounded = new java.util.ArrayList<String>();

        try (var files = Files.walk(Path.of("src/test/java"))) {
            for (var file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                var text = Files.readString(file);
                var matcher = loop.matcher(text);

                while (matcher.find()) {
                    var condition = matcher.group(2);

                    if (!condition.contains("-lt") && !condition.contains("-ge")) {
                        unbounded.add(file.getFileName() + ":" + (1 + text.substring(0, matcher.start()).chars().filter(c -> c == '\n').count()) + " " + matcher.group().replace('\n', ' '));
                    }
                }
            }
        }

        assertThat(unbounded).as("shell wait loops without a counter bound").isEmpty();
    }
}
