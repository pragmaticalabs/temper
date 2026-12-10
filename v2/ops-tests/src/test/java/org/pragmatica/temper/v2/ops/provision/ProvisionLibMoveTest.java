package org.pragmatica.temper.v2.ops.provision;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// #307: LIB (/usr/local/lib/temper-v2) moves from the ledgered tip A to a LATER tip B, and only then: B descends from A, the --release-record is the gate's record of exactly B with
/// every required job green, and the ledger names A. The new tree is built beside LIB (LIB.prev) and exchanged in one step, so a stop leaves the old tree whole; the ledger line that
/// records the move is appended even when a run stopped after the exchange. Each refusal leaves the whole root byte-identical.
class ProvisionLibMoveTest {
    private static final String LIB = "usr/local/lib/temper-v2";
    private static final String BROKER = LIB + "/gate/temper-gate";
    private static final String BROKER_B = "#!/usr/bin/python3 -IS\n# the broker, stand-in, next release\n";
    private static final String BROKER_A = "#!/usr/bin/python3 -IS\n# the broker, stand-in\n";
    private static final String TERMS_PROGRAM_B = "#!/usr/bin/python3 -I\n# temper-terms, stand-in, next release\n";
    private static final String TERMS_INSTALLED = LIB + "/terms/temper-terms";
    private static final String RECORD_PATH = "release-record";
    private static final String RELEASE_SCRIPT = "ops/v2/release/temper-release";
    private static final Path REAL_RELEASE = Path.of("..", "..", RELEASE_SCRIPT).toAbsolutePath().normalize();
    private static final String[] MOVE = {"--live", "--release-record", "/" + RECORD_PATH};

    @TempDir
    Path work;

    /// A host provisioned at A (one commit); the fixture's `src` then gets commit B on top of it (a changed broker and terms program, and the real temper-release the record is judged by).
    private record Host(ProvisionFixture f, String a, String b) {}

    private Host provisionedAtA() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var a = f.tip();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<RUN-CRASH lib-move setup at A>> %s", r.out()).isZero();

        return new Host(f, a, commitB(f));
    }

    private static String commitB(ProvisionFixture f) throws Exception {
        Files.writeString(f.src.resolve("ops/v2/gate/temper-gate"), BROKER_B);
        Files.writeString(f.src.resolve(ProvisionFixture.TERMS_PROGRAM), TERMS_PROGRAM_B);
        Files.createDirectories(f.src.resolve("ops/v2/release"));
        Files.copy(REAL_RELEASE, f.src.resolve(RELEASE_SCRIPT));
        f.srcGit("add", ".");
        f.srcGit("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "B");

        return f.tip();
    }

    private static List<String> requiredJobs() throws IOException {
        var m = Pattern.compile("^REQUIRED_JOBS='([^']*)'", Pattern.MULTILINE).matcher(Files.readString(REAL_RELEASE));

        assertThat(m.find()).as("<<the real temper-release names REQUIRED_JOBS>>").isTrue();

        return m.group(1).lines().filter(l -> !l.isBlank()).toList();
    }

    /// what temper-release writes for a gate that passed at `sha` (gate part of RELEASE-RECORD).
    private static String record(String sha, String tipAtGate) throws IOException {
        var out = new StringBuilder("sha " + sha + "\nrepo pragmaticalabs/temper\nrun 1 event push branch main attempt 1\n");

        requiredJobs().forEach(j -> out.append("job ").append(j).append(" success\n"));

        return out.append("gated-at 2026-12-10T00:00:00Z\ntip-at-gate ").append(tipAtGate).append("\nfallback none\n").toString();
    }

    private static Map<String, String> libOf(ProvisionFixture f) throws IOException {
        var m = new TreeMap<String, String>();

        f.snapshot().forEach((k, v) -> {
            if (k.equals(LIB) || k.startsWith(LIB + "/")) {
                m.put(k, v);
            }
        });

        return m;
    }

    private static List<String> ledger(ProvisionFixture f) throws IOException {
        return Files.readAllLines(f.root.resolve("etc/temper/ledger")).stream().filter(l -> !l.isBlank()).toList();
    }

    private static String tipOf(String ledgerLine) {
        var fields = ledgerLine.split(" ");

        return fields[fields.length - 1];
    }

    @Test
    void aGatedDescendantMovesLibBuildsItBesideAndTheLedgerRecordsTheMove() throws Exception {
        var h = provisionedAtA();
        var f = h.f();
        var linesBefore = ledger(f).size();

        f.plant(RECORD_PATH, record(h.b(), h.b()));

        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), MOVE);

        assertThat(r.rc()).as("<<RUN-CRASH lib-move A to B>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<lib-move gate-files is DO>>").containsPattern("plan gate-files\\s+DO\\s+move LIB from " + h.a() + " to " + h.b());
        assertThat(Files.readString(f.root.resolve(BROKER))).as("<<lib-move LIB holds B's broker>>").isEqualTo(BROKER_B);
        assertThat(Files.readString(f.root.resolve(TERMS_INSTALLED))).as("<<lib-move LIB/terms holds B's program>>").isEqualTo(TERMS_PROGRAM_B);
        assertThat(Files.exists(f.root.resolve(LIB + "/release/temper-release"))).as("<<lib-move LIB holds a file only B has>>").isTrue();
        assertThat(Files.readString(f.root.resolve(LIB + ".prev/gate/temper-gate"))).as("<<lib-move the old tree is kept at LIB.prev>>").isEqualTo(BROKER_A);
        assertThat(ledger(f)).as("<<lib-move the ledger gains one line>>").hasSize(linesBefore + 1);
        assertThat(tipOf(ledger(f).getLast())).as("<<lib-move the ledger records B>>").isEqualTo(h.b());
        assertThat(ledger(f).get(linesBefore - 1)).as("<<lib-move the previous line still names A>>").endsWith(h.a());
    }

    @Test
    void aRerunOfTheMoveSkipsAndAppendsNothing() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        f.plant(RECORD_PATH, record(h.b(), h.b()));
        assertThat(f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), MOVE).rc()).as("<<RUN-CRASH lib-move rerun setup>>").isZero();

        var lines = ledger(f);
        var before = f.snapshot();

        for (var extra : List.of(MOVE, new String[] {"--live"})) {
            var r = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), extra);

            assertThat(r.rc()).as("<<RUN-CRASH lib-move rerun>> %s", r.out()).isZero();
            assertThat(r.out()).as("<<lib-move rerun gate-files SKIP>>").containsPattern("plan gate-files\\s+SKIP");
            assertThat(ledger(f)).as("<<lib-move rerun appends no ledger line>>").isEqualTo(lines);
            assertThat(f.snapshot()).as("<<lib-move rerun changes no byte>>").isEqualTo(before);
        }
    }

    @Test
    void aDryRunOfTheMovePlansDoAndWritesNothing() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        f.plant(RECORD_PATH, record(h.b(), h.b()));

        var before = f.snapshot();
        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), "--release-record", "/" + RECORD_PATH);

        assertThat(r.rc()).as("<<RUN-CRASH lib-move dry>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<lib-move dry says DO and the undo>>").containsPattern("plan gate-files\\s+DO\\s+move LIB").contains("root-io exchange");
        assertThat(f.snapshot()).as("<<lib-move dry writes nothing>>").isEqualTo(before);
    }

    @Test
    void aTipThatDoesNotDescendFromTheLedgeredTipIsRefused() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        f.srcGit("checkout", "-q", "--orphan", "side");
        f.srcGit("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "unrelated");

        var side = f.tip();

        f.plant(RECORD_PATH, record(side, side));
        refused(f, side, "does not descend from the ledgered tip " + h.a());
    }

    @Test
    void aRecordWithAMissingRequiredJobIsRefused() throws Exception {
        var job = requiredJobs().getLast();

        recordRefused(r -> r.replace("job " + job + " success\n", ""), job + " is absent");
    }

    @Test
    void aRecordWithARedJobIsRefused() throws Exception {
        var first = requiredJobs().getFirst();

        recordRefused(r -> r.replace("job " + first + " success", "job " + first + " failure"), first + " is [failure]");
    }

    @Test
    void aRecordWithASkippedJobIsRefused() throws Exception {
        var first = requiredJobs().getFirst();

        recordRefused(r -> r.replace("job " + first + " success", "job " + first + " skipped"), first + " is [skipped]");
    }

    @Test
    void aRecordThatNamesAJobTwiceIsRefused() throws Exception {
        var first = requiredJobs().getFirst();

        recordRefused(r -> r + "job " + first + " success\n", first + " is [success, success]");
    }

    @Test
    void aRecordWhoseTipAtGateDiffersIsRefused() throws Exception {
        recordRefused(r -> r.replaceAll("(?m)^tip-at-gate .*$", "tip-at-gate " + "2".repeat(40)), "tip-at-gate is [" + "2".repeat(40) + "]");
    }

    @Test
    void aRecordOfAnotherShaIsRefused() throws Exception {
        recordRefused(r -> r.replaceAll("(?m)^sha .*$", "sha " + "3".repeat(40)), "sha is [" + "3".repeat(40) + "]");
    }

    @Test
    void aMoveWithoutAReleaseRecordIsRefused() throws Exception {
        var h = provisionedAtA();
        var f = h.f();
        var before = f.snapshot();
        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), "--live");

        assertThat(r.rc()).as("<<lib-move without a record rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<lib-move without a record names the flag>>").containsPattern("gate-files\\s+REFUSE.*needs --release-record");
        assertThat(f.snapshot()).as("<<lib-move without a record: root unchanged>>").isEqualTo(before);
    }

    @Test
    void aRecordFileThatIsAbsentIsRefused() throws Exception {
        var h = provisionedAtA();

        refused(h.f(), h.b(), "/" + RECORD_PATH + " is absent");
    }

    @Test
    void aMissingLedgerRecordOfThePreviousTipIsRefused() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        f.plant(RECORD_PATH, record(h.b(), h.b()));
        Files.delete(f.root.resolve("etc/temper/ledger"));
        refused(f, h.b(), "no record of the previous tip");
    }

    @Test
    void aLedgerThatNamesAnotherTipThanTheLibHoldsIsRefused() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        // D descends from B; the ledger is made to say B while LIB holds A's tree: the ledgered tip is not what LIB holds
        Files.writeString(f.src.resolve("ops/v2/gate/lib/controller-hosts"), "#!/usr/bin/python3 -IS\n# controller-hosts, third\n");
        f.srcGit("add", ".");
        f.srcGit("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "D");

        var d = f.tip();
        var ledgerPath = f.root.resolve("etc/temper/ledger");

        Files.writeString(ledgerPath, Files.readString(ledgerPath).replace(h.a(), h.b()));
        f.plant(RECORD_PATH, record(d, d));
        refused(f, d, "LIB is not the ledgered tip " + h.b());
    }

    @Test
    void aLibWithAForeignByteIsRefusedEvenWithAGoodRecord() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        f.plant(RECORD_PATH, record(h.b(), h.b()));
        f.plant(BROKER, "#!/bin/sh\n# not ours\n");
        f.chmod(BROKER, "rwxr-xr-x");
        refused(f, h.b(), "LIB is not the ledgered tip " + h.a());
    }

    @Test
    void aLibThatDiffersFromItsOwnLedgeredTipIsNotMoved() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        f.plant(RECORD_PATH, record(h.a(), h.a()));
        f.plant(BROKER, "#!/bin/sh\n# not ours\n");
        f.chmod(BROKER, "rwxr-xr-x");
        refused(f, h.a(), "the ledger's last provision line is this tip");
    }

    @Test
    void aBuildStoppedBesideLibLeavesTheOldLibWholeAndARerunCompletesTheMove() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        f.plant(RECORD_PATH, record(h.b(), h.b()));

        var lib = libOf(f);
        var lines = ledger(f);

        f.killBuildBesideLib(true);

        var stopped = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), MOVE);

        assertThat(stopped.rc()).as("<<lib-move stopped build: FAILED>> %s", stopped.out()).isEqualTo(4);
        assertThat(Files.exists(f.root.resolve(LIB + ".prev"))).as("<<lib-move the stop was inside the build beside LIB>>").isTrue();
        assertThat(libOf(f)).as("<<lib-move a stop while building leaves the old LIB whole>>").isEqualTo(lib);
        assertThat(ledger(f)).as("<<lib-move a stopped build appends no ledger line>>").isEqualTo(lines);
        f.killBuildBesideLib(false);

        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), MOVE);

        assertThat(r.rc()).as("<<RUN-CRASH lib-move completes after a stopped build>> %s", r.out()).isZero();
        assertThat(Files.readString(f.root.resolve(BROKER))).as("<<lib-move rerun: LIB is B>>").isEqualTo(BROKER_B);
        assertThat(tipOf(ledger(f).getLast())).as("<<lib-move rerun records B>>").isEqualTo(h.b());
    }

    @Test
    void aRunStoppedAfterTheExchangeAppendsTheMoveOnTheNextRun() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        f.plant(RECORD_PATH, record(h.b(), h.b()));

        var lines = ledger(f);

        f.failLedgerAppendWhileFlagged();
        Files.writeString(work.resolve("ledger.fail"), "");

        var stopped = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), MOVE);

        assertThat(stopped.rc()).as("<<lib-move stopped at the ledger: FAILED>> %s", stopped.out()).isEqualTo(4);
        assertThat(Files.readString(f.root.resolve(BROKER))).as("<<lib-move the exchange had happened: LIB is B>>").isEqualTo(BROKER_B);
        assertThat(ledger(f)).as("<<lib-move the ledger still names A>>").isEqualTo(lines);
        Files.delete(work.resolve("ledger.fail"));

        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), "--live");

        assertThat(r.rc()).as("<<RUN-CRASH lib-move ledger after the stop>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<lib-move the next run plans the ledger line for the moved LIB>>").containsPattern("plan gate-files\\s+SKIP").containsPattern("plan ledger\\s+DO");
        assertThat(ledger(f)).as("<<lib-move the ledger gains the move's line>>").hasSize(lines.size() + 1);
        assertThat(tipOf(ledger(f).getLast())).as("<<lib-move the line names B>>").isEqualTo(h.b());
    }

    private static String commitMore(ProvisionFixture f, String name) throws Exception {
        Files.writeString(f.src.resolve("ops/v2/gate/lib/controller-hosts"), "#!/usr/bin/python3 -IS\n# controller-hosts, " + name + "\n");
        f.srcGit("add", ".");
        f.srcGit("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", name);

        return f.tip();
    }

    @Test
    void aCheckoutAtAnotherCommitThanTheTipIsRefused() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        f.plant(RECORD_PATH, record(h.b(), h.b()));
        commitMore(f, "later");
        refused(f, h.b(), "not a clean checkout of the tip");
    }

    @Test
    void aCheckoutWithAnEditedTrackedFileIsRefused() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        f.plant(RECORD_PATH, record(h.b(), h.b()));
        Files.writeString(f.src.resolve("ops/v2/gate/temper-gate"), BROKER_B + "# edited after the commit\n");
        refused(f, h.b(), "not a clean checkout of the tip");
    }

    @Test
    void aCheckoutWithAnUntrackedFileUnderOpsV2IsRefused() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        f.plant(RECORD_PATH, record(h.b(), h.b()));
        Files.writeString(f.src.resolve("ops/v2/gate/planted"), "x\n");
        refused(f, h.b(), "which the commit does not");
    }

    @Test
    void aCheckoutWhoseChainIsWritableByOthersIsRefusedAndNothingChanges() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        f.plant(RECORD_PATH, record(h.b(), h.b()));
        Files.setPosixFilePermissions(f.src, java.nio.file.attribute.PosixFilePermissions.fromString("rwxrwxr-x"));

        var before = f.snapshot();
        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), MOVE);

        assertThat(r.rc()).as("<<lib-move writable --src chain rc>> %s", r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<lib-move writable --src chain: root unchanged>>").isEqualTo(before);
    }

    /// B's parent (A's line) is read from objects: when an object of the walk is absent the answer is undecided, and undecided is a REFUSE, never a move.
    @Test
    void aHistoryThatCannotBeReadWholeLeavesAncestryUndecidedAndIsRefused() throws Exception {
        var h = provisionedAtA();
        var f = h.f();
        var d = commitMore(f, "D");

        f.plant(RECORD_PATH, record(d, d));
        Files.delete(f.src.resolve(".git/objects/" + h.b().substring(0, 2) + "/" + h.b().substring(2)));
        refused(f, d, "is not in the source");
    }

    @Test
    void theSameTipAgainIsASkipWithNoLedgerLineEvenWithARecord() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH lib-move same tip setup>>").isZero();

        var a = f.tip();
        var lines = ledger(f);

        f.plant(RECORD_PATH, record(a, a));

        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, a, MOVE);

        assertThat(r.rc()).as("<<RUN-CRASH lib-move same tip>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<lib-move same tip: gate-files SKIP, ledger SKIP>>").containsPattern("plan gate-files\\s+SKIP").containsPattern("plan ledger\\s+SKIP");
        assertThat(ledger(f)).as("<<lib-move same tip appends nothing>>").isEqualTo(lines);
    }

    /// Going back to A after the move is not supported: A does not descend from the ledgered B. The refusal is the answer; nothing is changed.
    @Test
    void aRollbackToTheOldTipThroughTheProvisionerIsRefused() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        f.plant(RECORD_PATH, record(h.b(), h.b()));
        assertThat(f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), MOVE).rc()).as("<<RUN-CRASH lib-move rollback setup>>").isZero();
        f.srcGit("checkout", "-q", h.a());
        f.plant(RECORD_PATH, record(h.a(), h.a()));
        refused(f, h.a(), "does not descend from the ledgered tip " + h.b());
    }

    /// The hand-made undo (root-io exchange) is not a ledgered act: LIB is A's tree again and the ledger still names B, so the next provision refuses (LIB is not the ledgered tip): it fails shut.
    @Test
    void aHandMadeExchangeBackLeavesTheLedgerAheadOfLibAndTheNextRunRefuses() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        f.plant(RECORD_PATH, record(h.b(), h.b()));
        assertThat(f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), MOVE).rc()).as("<<RUN-CRASH lib-move hand exchange setup>>").isZero();

        var lib = f.root.resolve(LIB);
        var prev = f.root.resolve(LIB + ".prev");
        var parked = f.root.resolve(LIB + ".parked");

        Files.move(lib, parked);
        Files.move(prev, lib);
        Files.move(parked, prev);
        f.tighten();
        assertThat(Files.readString(f.root.resolve(BROKER))).as("<<lib-move LIB is A's tree again>>").isEqualTo(BROKER_A);

        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), MOVE);

        assertThat(r.rc()).as("<<lib-move hand exchange rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<lib-move hand exchange: LIB differs from its tip, REFUSE>>").containsPattern("plan gate-files\\s+REFUSE");
    }

    private void recordRefused(UnaryOperator<String> damage, String keyword) throws Exception {
        var h = provisionedAtA();

        h.f().plant(RECORD_PATH, damage.apply(record(h.b(), h.b())));
        refused(h.f(), h.b(), keyword);
    }

    private void refused(ProvisionFixture f, String tip, String keyword) throws Exception {
        var before = f.snapshot();
        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, tip, MOVE);

        assertThat(r.rc()).as("<<lib-move refusal rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<lib-move refusal names gate-files and why>>").containsPattern("plan gate-files\\s+REFUSE").contains(keyword);
        assertThat(f.snapshot()).as("<<lib-move refusal: root byte-identical>>").isEqualTo(before);
    }
}
