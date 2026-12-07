package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.pragmatica.temper.v2.agent.ReportFixture.failure;
import static org.pragmatica.temper.v2.agent.ReportFixture.ok;
import static org.pragmatica.temper.v2.agent.RunFindingsFixture.suite;

/// C-V213-R1 item 1, the invariant: a run's verdict is computed only from reports THIS run wrote. A report the repository committed under
/// `target/` (older than the unit's launch marker), a symlink, a FIFO and a device are never counted; a report that cannot be placed against
/// a marker (none, or not a number) fails the read, never reads as zero.
class ReportsOfThisRunOnlyTest {
    @TempDir
    Path root;

    @Test
    void aPassingReportCommittedUnderTargetIsNotThisRunsAndANewFailureStillCounts() {
        var run = new RunFindingsFixture(root).marked();

        run.committed("m", "p.Old", suite("p.Old", ok("p.Old", "a"), ok("p.Old", "b"), ok("p.Old", "c")));
        run.fresh("m", "p.New", suite("p.New", failure("p.New", "x", "boom")));

        var counts = run.findings().unwrap().counts();

        assertThat(counts.testcases()).as("only the report the run wrote").isEqualTo(1);
        assertThat(counts.failed()).isEqualTo(1);
    }

    @Test
    void aRunThatWroteNoReportIsNotMaskedByACommittedOne() {
        var run = new RunFindingsFixture(root).marked();

        run.committed("m", "p.Old", suite("p.Old", ok("p.Old", "a")));

        assertThat(run.findings().unwrap().counts().testcases()).isZero();
    }

    @Test
    void aSymlinkedReportIsNotCounted() throws IOException {
        var run = new RunFindingsFixture(root).marked();
        var outside = run.stamped(ReportFixture.text(root.resolve("outside").resolve("TEST-p.X.xml"),
                                                     suite("p.X", ok("p.X", "a"), ok("p.X", "b"))),
                                  Duration.ofMinutes(1));

        run.fresh("m", "p.Own", suite("p.Own", ok("p.Own", "a")));
        Files.createSymbolicLink(run.report("m", "p.Link"), outside);

        assertThat(run.findings().unwrap().counts().testcases()).as("the link is not a report the run wrote").isEqualTo(1);
    }

    @Test
    void aFifoReportIsNeitherOpenedNorCounted() throws Exception {
        var run = new RunFindingsFixture(root).marked();
        var fifo = run.report("m", "p.Pipe");

        run.fresh("m", "p.Own", suite("p.Own", ok("p.Own", "a")));
        Files.createDirectories(fifo.getParent());
        assertThat(new ProcessBuilder("mkfifo", fifo.toString()).start().waitFor()).isZero();

        try {
            var counted = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> run.findings().unwrap().counts().testcases(),
                                                    "a FIFO was opened for reading: the read never returned");

            assertThat(counted).isEqualTo(1);
        } finally {
            // O_RDWR on a FIFO does not block: it releases a reader blocked in open, so no thread outlives the test.
            try (var release = FileChannel.open(fifo, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
                assertThat(release.isOpen()).isTrue();
            }
        }
    }

    @Test
    void noMarkerFailsTheReadInsteadOfCountingEverything() {
        var run = new RunFindingsFixture(root);

        run.fresh("m", "p.Own", suite("p.Own", ok("p.Own", "a")));

        assertThat(run.findings().isFailure()).as("no marker, no run to attribute the reports to").isTrue();
    }

    @Test
    void aMarkerThatIsNotANumberFailsTheReadToo() {
        var run = new RunFindingsFixture(root);

        ReportFixture.text(run.out.resolve("marker"), "yesterday\n");
        run.fresh("m", "p.Own", suite("p.Own", ok("p.Own", "a")));

        assertThat(run.findings().isFailure()).isTrue();
    }
}
