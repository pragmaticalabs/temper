package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// #307 CTO pick (a): every LIB exchange writes its provision line in the same step, the bootstrap's included, and a LIB with no provision line is a refused half
/// state. A fresh run is stopped before each of its writes in turn (every root-io call of a writing verb, the n-th for n = 1, 2, ... until a run makes fewer), and
/// the next run is the resume. The property pinned: every stop resumes to the one fresh ledger shape [provision, seed-host, provision] with the last line describing
/// the installed bytes, except exactly the two stops inside the bootstrap that leave LIB present with no provision line (before the exchange: an empty LIB; before
/// the bootstrap's line: LIB at the tip's tree), and those are REFUSED with nothing written, never healed. One older class is not #307's and is classified, not
/// changed: a stop inside user-temper or user-tpc after useradd and before the provisioner's record (/etc/temper/provisioned) leaves a uid the record does not
/// name, which the rerun REFUSES as a lookalike (it cannot tell its own unrecorded uid from a foreign one); such a stop is always before the mirror step acts.
/// Tool calls outside root-io (useradd, loginctl, the package manager) are not stop points here: a stop after one of them is the stop before the next root-io write.
class ProvisionResumeTest {
    private static final String LIB = "usr/local/lib/temper-v2";

    @TempDir
    Path work;

    /// One stop: the write the run was stopped before (null when the run made fewer than n writes and completed), and what the rerun found.
    private record Stop(String where, boolean half, boolean lookalike) {}

    /// The stops are independent (each owns its directory and fixture), so they run side by side, one per core, in batches; the first n with no stop ends the search.
    @Test
    void aFreshRunStoppedBeforeAnyOneOfItsWritesResumesToTheFreshLedgerShapeOrIsAHalfStateRefused() throws Exception {
        var batch = Runtime.getRuntime().availableProcessors();
        var stops = new ArrayList<Stop>();

        try (var pool = Executors.newFixedThreadPool(batch)) {
            for (var first = 1; stops.isEmpty() || stops.getLast().where() != null; first += batch) {
                var runs = IntStream.range(first, first + batch).mapToObj(n -> pool.submit(() -> stopAndResume(n))).toList();

                for (var run : runs) {
                    stops.add(run.get());
                }
            }
        }

        var stopped = stops.stream().takeWhile(s -> s.where() != null).toList();
        var halves = stopped.stream().filter(Stop::half).map(s -> s.where().split(" ")[0]).toList();
        var lookalikes = stopped.stream().filter(Stop::lookalike).map(Stop::where).toList();

        assertThat(stops.subList(stopped.size(), stops.size())).as("<<resume: every n past the last write completes>>").allMatch(s -> s.where() == null);
        assertThat(stopped.size()).as("<<resume: the instrument stopped a fresh run before many writes>>").isGreaterThan(10);
        assertThat(halves).as("<<resume: the only half states are the two stops inside the bootstrap (lookalike windows: %s)>>", lookalikes).containsExactly("exchange", "ledger-append");
    }

    private Stop stopAndResume(int n) throws Exception {
        var dir = Files.createDirectories(work.resolve("n" + n));
        var f = ProvisionScenarios.fresh(dir);

        f.stopBeforeWrite(n);

        var first = f.live(ProvisionFixture.SCRIPT);
        var where = f.stoppedBefore();

        if (where == null) {
            assertThat(first.rc()).as("<<resume n=%d: a run with fewer writes completes>> %s", n, first.out()).isZero();
            return new Stop(null, false, false);
        }
        assertThat(first.rc()).as("<<resume n=%d stopped before %s: FAILED>> %s", n, where, first.out()).isEqualTo(4);
        f.noStop();

        var half = Files.exists(f.root.resolve(LIB)) && provisionLines(f).isEmpty();
        var before = f.snapshot();
        var second = f.live(ProvisionFixture.SCRIPT);

        if (half) {
            assertThat(second.rc()).as("<<resume n=%d stopped before %s: a half state is REFUSED>> %s", n, where, second.out()).isEqualTo(3);
            assertThat(second.out()).as("<<resume n=%d: named>>", n).contains("a half state (LIB present");
            assertThat(f.snapshot()).as("<<resume n=%d: nothing written>>", n).isEqualTo(before);
            return new Stop(where, true, false);
        }
        if (second.rc() == 3 && second.out().contains("the provisioner's record does not name it")) {
            assertThat(first.out()).as("<<resume n=%d stopped before %s: a lookalike window is inside the user steps>>", n, where).doesNotContain("act  mirror done");
            assertThat(f.snapshot()).as("<<resume n=%d: nothing written>>", n).isEqualTo(before);
            return new Stop(where, false, true);
        }
        assertThat(second.rc()).as("<<resume n=%d stopped before %s: the rerun completes>> %s", n, where, second.out()).isZero();

        var lines = ledger(f);
        var last = lines.getLast().split(" ");

        assertThat(lines.stream().map(l -> l.split(" ")[1]).toList()).as("<<resume n=%d stopped before %s: the fresh ledger shape>>", n, where)
                                                                   .containsExactly("provision", "seed-host", "provision");
        assertThat(lines.getFirst().split(" ")[5]).as("<<resume n=%d: the bootstrap's line names the tip>>", n).isEqualTo(f.tip());
        assertThat(last[5]).as("<<resume n=%d: the last line names the tip>>", n).isEqualTo(f.tip());
        assertThat(last[2]).as("<<resume n=%d: the last line's rows md5 is the installed rows'>>", n)
                           .isEqualTo(ProvisionScenarios.md5(Files.readString(f.root.resolve("etc/temper/host-gates.rows"))));
        assertThat(last[3]).as("<<resume n=%d: the last line's terms md5 is the installed terms'>>", n).isEqualTo(ProvisionScenarios.md5(ProvisionFixture.TERMS));

        return new Stop(where, false, false);
    }

    private static List<String> ledger(ProvisionFixture f) throws Exception {
        var path = f.root.resolve("etc/temper/ledger");

        return Files.exists(path) ? Files.readAllLines(path) : List.of();
    }

    private static List<String> provisionLines(ProvisionFixture f) throws Exception {
        return ledger(f).stream().filter(l -> l.split(" ")[1].equals("provision")).toList();
    }
}
