package org.pragmatica.temper.dist.provision;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// Items 1-5, 8 and 10 of fixlist-bb5-r1 (6, 7 and 9 live in `ProvisionMutantTest` and `ProvisionTest`). Each test names the failure input of its item.
class ProvisionItemsTest {
    @TempDir
    Path work;

    private static void refusedUntouched(ProvisionFixture f, String label) throws Exception {
        var before = f.snapshot();
        var traceBefore = f.traceText();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<%s rc>> %s", label, r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<%s root unchanged>>", label).isEqualTo(before);
        assertThat(f.traceText()).as("<<%s no tool called>>", label).isEqualTo(traceBefore);
    }

    // ---- item 1: the subuid/subgid range never overlaps an existing range ------------------------------------------------

    record Range(String owner, long start, long count) {
        boolean overlaps(Range o) {
            return start < o.start + o.count && o.start < start + count;
        }
    }

    static List<Range> ranges(Path file) throws IOException {
        var found = new ArrayList<Range>();

        if (Files.exists(file)) {
            for (var line : Files.readAllLines(file)) {
                var f = line.split(":");

                found.add(new Range(f[0], Long.parseLong(f[1]), Long.parseLong(f[2])));
            }
        }

        return found;
    }

    @ParameterizedTest(name = "another user holds 100000-165535 in {0}")
    @ValueSource(strings = {"etc/subuid", "etc/subgid", "both"})
    void aRangeAnotherUserHoldsIsNeverGivenToTemper(String holder) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        for (var file : holder.equals("both") ? List.of("etc/subuid", "etc/subgid") : List.of(holder)) {
            f.plant(file, "foo:100000:65536\n");
        }

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        if (r.rc() == 3) {
            assertThat(f.snapshot()).as("<<item1 %s refused: root unchanged>>", holder).isEqualTo(before);

            return;
        }

        assertThat(r.rc()).as("<<item1 %s is a REFUSE or a free range>> %s", holder, r.out()).isZero();

        for (var file : List.of("etc/subuid", "etc/subgid")) {
            var all = ranges(f.root.resolve(file));
            var mine = all.stream().filter(x -> x.owner().equals("temper")).toList();
            var others = all.stream().filter(x -> !x.owner().equals("temper")).toList();

            assertThat(mine).as("<<item1 temper has a range in %s>>", file).isNotEmpty();
            assertThat(mine).as("<<item1 temper's range in %s overlaps another user's>>", file).noneMatch(m -> others.stream().anyMatch(m::overlaps));
        }
    }

    @Test
    void aStaleTemperRangeWithNoUidIsNotAcceptedAsOurs() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.plant("etc/subuid", "temper:100000:65536\n");
        f.plant("etc/subgid", "temper:100000:65536\n");
        refusedUntouched(f, "item1 stale temper range");
    }

    // ---- item 2: a rerun after seed-host is idempotent ----------------------------------------------------------------------

    @Test
    void aRerunAfterACompleteRunWithARealSeedHostIsASkipNotARefusal() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("seed.faithful");
        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH item2 first run>>").isZero();

        var before = f.snapshot();
        var traceBefore = f.traceText();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<item2 rerun rc>> %s", r.out()).isZero();
        assertThat(ProvisionScenarios.actOrder(r.out())).as("<<item2 rerun acts nothing>> %s", r.out()).isEmpty();
        assertThat(f.snapshot()).as("<<item2 rerun root unchanged>>").isEqualTo(before);
        assertThat(f.traceText()).as("<<item2 rerun no tool called>>").isEqualTo(traceBefore);
    }

    @Test
    void aSeedHostThatFailedAfterAPartialWriteIsResumedNotRefused() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("seed.faithful");
        f.flag("seed.fail");

        var first = f.live(ProvisionFixture.SCRIPT);

        assertThat(first.rc()).as("<<item2 failed seed-host rc>> %s", first.out()).isEqualTo(4);
        f.unflag("seed.fail");

        var second = f.live(ProvisionFixture.SCRIPT);

        assertThat(second.rc()).as("<<item2 resume rc>> %s", second.out()).isZero();
        assertThat(f.traceText().lines().filter(l -> l.equals("seed-host apply")).count()).as("<<item2 seed-host called again>>").isEqualTo(2);
    }

    /// [guess: the done-marker for seed-host is a ledger line past line 1 (facts guess 1); a seed-host that exits 0 and leaves none is not done.]
    @Test
    void aSeedHostThatExitsZeroAndLeavesNoResultIsNotDone() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("seed.noop");

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<item2 seed-host noop rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<item2 DONE not printed>>").doesNotContain("DONE tip");
    }

    // ---- item 3: the open conflicts fail closed ----------------------------------------------------------------------------------

    static Stream<String> openConflicts() {
        return Stream.of("rows: pre row carries <A>", "rows: own row carries <A>", "rows: indented act carries <A>", "rows: act row names aether", "rows: red row names aether",
                         "rows: action row names aether", "rows: breaks row names AETHER", "hosts.map: names aether", "hosts.map: names AETHER");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("openConflicts")
    void anOpenConflictInTheSourceIsRefusedBeforeAnyAct(String input) throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var rows = "ops/v2/gate/rows/host-gates.rows";
        var map = "ops/v2/gate/rows/hosts.map";

        switch (input) {
            case "rows: pre row carries <A>" -> appendAndCommit(f, rows, "pre: test -d /home/<A> | target: uid <T>\n");
            case "rows: own row carries <A>" -> appendAndCommit(f, rows, "own: <A> | target: uid <T>\n");
            case "rows: indented act carries <A>" -> appendAndCommit(f, rows, "  act: gate /usr/bin/chown <A> /x | target: uid <T>\n");
            case "rows: act row names aether" -> appendAndCommit(f, rows, "act: gate /usr/bin/true | target: uid aether\n");
            case "rows: red row names aether" -> appendAndCommit(f, rows, "red: TemperGateTest arm: no uid-`aether` process runs on a closed host\n");
            case "rows: action row names aether" -> appendAndCommit(f, rows, "action: `seed-host apply` for uid aether\n");
            case "rows: breaks row names AETHER" -> appendAndCommit(f, rows, "breaks: group AETHER\n");
            case "hosts.map: names aether" -> appendAndCommit(f, map, "cloudbb-9 cloudbb-9 aether\n");
            case "hosts.map: names AETHER" -> appendAndCommit(f, map, "cloudbb-9 cloudbb-9 AETHER\n");
            default -> throw new IllegalArgumentException(input);
        }

        refusedUntouched(f, "item3 " + input);
    }

    private static void appendAndCommit(ProvisionFixture f, String relative, String line) throws Exception {
        var p = f.src.resolve(relative);

        Files.writeString(p, Files.readString(p) + line);
        f.srcGit("add", ".");
        f.srcGit("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "open conflict");
    }

    // ---- item 4: "ours" is a provisioner record that names the uid, not a GECOS string -------------------------------------

    @Test
    void aTemperWithOurGecosAndALockedShadowButNoRecordIsRefused() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.appendPasswd("temper:x:1005:1005:temper (provisioned):/home/temper:/bin/bash");
        f.appendShadow("temper:!:19000:0:99999:7:::");
        refusedUntouched(f, "item4 lookalike temper");
    }

    @ParameterizedTest(name = "uid {0} replaced by another uid with the same GECOS")
    @ValueSource(strings = {"temper", "tpc"})
    void aUidThatIsNotTheOneRecordedIsRefusedOnARerun(String name) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH item4 first run>>").isZero();

        var passwd = f.root.resolve("etc/passwd");
        var lines = new ArrayList<String>();

        for (var line : Files.readAllLines(passwd)) {
            var fields = line.split(":", -1);

            if (fields[0].equals(name)) {
                fields[2] = "4242";
                fields[3] = "4242";
            }

            lines.add(String.join(":", fields));
        }

        Files.write(passwd, lines);

        if (name.equals("temper")) {
            // everything the uid fed into (rows, ledger md5) is made consistent with the NEW uid, so the only thing left that can refuse is the identity
            var rows = f.root.resolve("etc/temper/host-gates.rows");
            var newRows = Files.readString(rows).replace("uid 1001", "uid 4242");
            var ledger = f.root.resolve("etc/temper/ledger");
            var ledgerLines = new ArrayList<>(Files.readAllLines(ledger));
            var fields = ledgerLines.get(0).split(" ");

            fields[2] = ProvisionScenarios.md5(newRows);
            ledgerLines.set(0, String.join(" ", fields));
            Files.writeString(rows, newRows);
            Files.write(ledger, ledgerLines);
        }

        refusedUntouched(f, "item4 replaced " + name);
    }

    // ---- item 5: the sudo target is the plan's path ------------------------------------------------------------------------------

    @Test
    void theSudoTargetIsThePlanPathAndHoldsTheBroker() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<RUN-CRASH item5 rc>> %s", r.out()).isZero();
        assertThat(Files.readString(f.root.resolve("etc/sudoers.d/temper-gate"))).as("<<item5 sudoers line>>")
                                                                                  .isEqualTo("temper ALL=(root) NOPASSWD: /usr/local/lib/temper-gate/temper-gate\n");
        assertThat(Files.readString(f.root.resolve("usr/local/lib/temper-gate/temper-gate"))).as("<<item5 the broker is at the sudo target>>")
                                                                                             .isEqualTo(f.srcGit("show", "HEAD:ops/v2/gate/temper-gate").out());
        assertThat(Files.isExecutable(f.root.resolve("usr/local/lib/temper-gate/temper-gate"))).as("<<item5 the broker is executable>>").isTrue();
    }

    // ---- item 8: a foreign state is refused, per input ---------------------------------------------------------------------------

    static Stream<String> foreignInputs() {
        return ProvisionScenarios.FOREIGN.stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("foreignInputs")
    void aForeignStateIsRefusedWithNothingWritten(String input) throws Exception {
        ProvisionScenarios.foreignRefused(input, ProvisionFixture.SCRIPT, work);
    }

    // ---- item 10: the seed-host skip rule, checked on the ledger text and not on the fake --------------------------------

    @Test
    void seedHostRunsWhenTheLedgerHasOnlyLineOne() throws Exception {
        ProvisionScenarios.seedHostRunsWhenTheLedgerHasOnlyLineOne(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void seedHostIsSkippedWhenTheLedgerHoldsASeedHostLine() throws Exception {
        ProvisionScenarios.seedHostIsSkippedOnASeedHostLine(ProvisionFixture.SCRIPT, work);
    }

    /// [guess: only a seed-host line counts; any ledger appender between steps 10 and 12 must not make the rerun SKIP seed-host (L1 F5).]
    @Test
    void aLedgerLineThatSeedHostDidNotWriteIsNotSeedHostDone() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH item10 setup>>").isZero();

        var ledger = f.root.resolve("etc/temper/ledger");

        Files.writeString(ledger, Files.readString(ledger).lines().findFirst().orElseThrow() + "\n2026-02-02T00:00:00Z backup-job ran\n");

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.out()).as("<<item10 another appender's line is not seed-host done>>").containsPattern("plan seed-host\\s+DO");
    }
}
