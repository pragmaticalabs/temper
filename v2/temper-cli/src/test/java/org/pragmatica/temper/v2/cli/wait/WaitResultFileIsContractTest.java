package org.pragmatica.temper.v2.cli.wait;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.adapter.ResultFile;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.wait.WaitFixtures.*;

/// FI18, case 1 only (S5:49-60, the minimal S5): the result is read FROM THE FILE after the waiter's reader is killed. The
/// wait runs on its own thread and is held in its first sleep; the thread that reads its answer is killed there. While the wait
/// runs there is no result file (a missing file means the wait did not finish); once it ends, a fresh reader that holds nothing
/// of the dead one reads code, outcome and subjects from the file alone. MARKED GUESS: the reader is a thread, because the CLI has
/// no `wait` verb to run as a process yet (the verbs are lane-s5m-f's); the pin is that the file, not any handle on the wait,
/// carries the answer.
class WaitResultFileIsContractTest {
    @TempDir
    Path dir;

    @Test
    void resultIsReadFromTheFile_afterTheReaderIsKilled() throws Exception {
        var target = dir.resolve("out").resolve("result.json");
        var time = new FakeTime();
        var midWait = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var reads = new ScriptedReads(time).ticket("t", at -> at.toSeconds() < 60 ? noVerdictYet() : served(Verdict.Failed.failed(FailureKind.TESTS)));
        Sleeper holding = duration -> hold(time, duration, midWait, release);
        var waiter = new Thread(() -> writeResultOf(time, holding, reads, target), "waiter");
        var reader = new Thread(() -> awaitForever(release), "reader");

        waiter.start();
        reader.start();
        assertThat(midWait.await(10, TimeUnit.SECONDS)).as("the wait reached its first sleep").isTrue();
        assertThat(target).as("no result file while the wait runs").doesNotExist();

        reader.interrupt();
        reader.join(10_000);
        assertThat(reader.isAlive()).as("the reader is killed").isFalse();

        release.countDown();
        waiter.join(10_000);
        assertThat(waiter.isAlive()).as("the wait ended").isFalse();

        var read = ProtocolJson.mapper().readString(Files.readString(target), WaitResult.class).unwrap();

        assertThat(read.code()).isEqualTo(10);
        assertThat(read.outcome().text()).isEqualTo("failed");
        assertThat(read.subjects()).hasSize(1);
        assertThat(read.subjects().get(0).subject()).isEqualTo("ticket:t");
        assertThat(read.subjects().get(0).outcome().text()).isEqualTo("failed");
    }

    private static Unit hold(FakeTime time, Duration duration, CountDownLatch midWait, CountDownLatch release) {
        midWait.countDown();
        awaitForever(release);

        return time.sleep(duration);
    }

    private static void awaitForever(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException killed) {
            Thread.currentThread().interrupt();
        }
    }

    private static void writeResultOf(FakeTime time, Sleeper sleeper, ScriptedReads reads, Path target) {
        var parents = new FakeParents();

        parents.time = time;
        ResultFile.write(target,
                         Waiter.run(spec(MINUTE.multipliedBy(10), "t"), time, sleeper, parents, reads).unwrap())
                  .unwrap();
    }
}
