package org.pragmatica.temper.v2.ops.provision;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// #307: LIB (/usr/local/lib/temper-v2) moves from the ledgered tip A to a LATER tip B, and only then: B descends from A, GitHub's required check ci-ok of exactly B (read by root from the public API; the tests point --ci-api at a local server) is a success and
/// every required job green, and the ledger names A. The new tree is built beside LIB (LIB.prev) and exchanged in one step, so a stop leaves the old tree whole; the ledger line that
/// records the move is appended even when a run stopped after the exchange. Each refusal leaves the whole root byte-identical.
class ProvisionLibMoveTest {
    private static final String LIB = "usr/local/lib/temper-v2";
    private static final String BROKER = LIB + "/gate/temper-gate";
    private static final String BROKER_B = "#!/usr/bin/python3 -IS\n# the broker, stand-in, next release\n";
    private static final String BROKER_A = "#!/usr/bin/python3 -IS\n# the broker, stand-in\n";
    private static final String TERMS_PROGRAM_B = "#!/usr/bin/python3 -I\n# temper-terms, stand-in, next release\n";
    private static final String TERMS_INSTALLED = LIB + "/terms/temper-terms";

    @TempDir
    Path work;

    /// REAL captures of the public API (2026-12-10, https://api.github.com/repos/pragmaticalabs/temper/commits/<sha>/check-runs?check_name=ci-ok): `success.json` is the ci-ok of
    /// 5032c7932 (completed/success), `absent.json` is 5286dfb33 while its main CI was still running (total_count 0). The fake replays them; the tip's sha replaces the captured one,
    /// and the failure, in-progress and other-sha cases are DERIVED from the success capture by changing only that field.
    private static final String CAPTURE_SHA = "5032c79324538168ea2e67a8581c1f253656390c";
    private static final String CAPTURE_SUCCESS = capture("success.json");
    private static final String CAPTURE_ABSENT = capture("absent.json");

    private static String capture(String name) {
        try {
            return Files.readString(Path.of("src", "test", "resources", "ci-ok", name));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private HttpServer ci;
    private final List<String> asked = new CopyOnWriteArrayList<>();
    private volatile String conclusion = "success";
    private volatile String status = "completed";
    private volatile String runSha;
    private volatile boolean omit;
    private volatile int http = 200;
    private volatile String raw;

    @BeforeEach
    void ciUp() throws IOException {
        ci = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        ci.createContext("/", ex -> {
            var path = ex.getRequestURI().toString();
            var m = Pattern.compile("/commits/([0-9a-f]{40})/check-runs").matcher(path);
            var tip = m.find() ? m.group(1) : "";

            asked.add(path);

            var text = raw != null ? raw : omit ? CAPTURE_ABSENT : CAPTURE_SUCCESS.replace(CAPTURE_SHA, runSha != null ? runSha : tip)
                                                                                    .replace("\"status\": \"completed\"", "\"status\": \"" + status + "\"")
                                                                                    .replace("\"conclusion\": \"success\"", "\"conclusion\": " + (conclusion == null ? "null" : "\"" + conclusion + "\""));
            var bytes = text.getBytes(StandardCharsets.UTF_8);

            ex.sendResponseHeaders(http, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        ci.start();
    }

    @AfterEach
    void ciDown() {
        ci.stop(0);
    }

    private String ciBase() {
        return "http://127.0.0.1:" + ci.getAddress().getPort();
    }

    private String[] move() {
        return new String[] {"--live", "--ci-api", ciBase()};
    }

    /// A host provisioned at A (one commit); the fixture's `src` then gets commit B on top of it (a changed broker and terms program, and a file A lacks).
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
        Files.writeString(f.src.resolve("ops/v2/release/temper-release"), "#!/bin/sh\n# a file only B has, stand-in\n");  // a name A lacks: the move must bring new files, not only changed ones
        f.srcGit("add", ".");
        f.srcGit("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "B");

        return f.tip();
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


        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), move());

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

        assertThat(f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), move()).rc()).as("<<RUN-CRASH lib-move rerun setup>>").isZero();

        var lines = ledger(f);
        var before = f.snapshot();

        for (var extra : List.of(move(), new String[] {"--live"})) {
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


        var before = f.snapshot();
        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), "--ci-api", ciBase());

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

        refused(f, side, "does not descend from the ledgered tip " + h.a());
    }

    @Test
    void aMissingLedgerRecordOfThePreviousTipIsRefused() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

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
        refused(f, d, "LIB is not the ledgered tip " + h.b());
    }

    @Test
    void aLibWithAForeignByteIsRefusedEvenWithAGoodRecord() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        f.plant(BROKER, "#!/bin/sh\n# not ours\n");
        f.chmod(BROKER, "rwxr-xr-x");
        refused(f, h.b(), "LIB is not the ledgered tip " + h.a());
    }

    @Test
    void aLibThatDiffersFromItsOwnLedgeredTipIsNotMoved() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        f.plant(BROKER, "#!/bin/sh\n# not ours\n");
        f.chmod(BROKER, "rwxr-xr-x");
        refused(f, h.a(), "the ledger's last provision line is this tip");
    }

    @Test
    void aBuildStoppedBesideLibLeavesTheOldLibWholeAndARerunCompletesTheMove() throws Exception {
        var h = provisionedAtA();
        var f = h.f();


        var lib = libOf(f);
        var lines = ledger(f);

        f.killBuildBesideLib(true);

        var stopped = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), move());

        assertThat(stopped.rc()).as("<<lib-move stopped build: FAILED>> %s", stopped.out()).isEqualTo(4);
        assertThat(Files.exists(f.root.resolve(LIB + ".prev"))).as("<<lib-move the stop was inside the build beside LIB>>").isTrue();
        assertThat(libOf(f)).as("<<lib-move a stop while building leaves the old LIB whole>>").isEqualTo(lib);
        assertThat(ledger(f)).as("<<lib-move a stopped build appends no ledger line>>").isEqualTo(lines);
        f.killBuildBesideLib(false);

        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), move());

        assertThat(r.rc()).as("<<RUN-CRASH lib-move completes after a stopped build>> %s", r.out()).isZero();
        assertThat(Files.readString(f.root.resolve(BROKER))).as("<<lib-move rerun: LIB is B>>").isEqualTo(BROKER_B);
        assertThat(tipOf(ledger(f).getLast())).as("<<lib-move rerun records B>>").isEqualTo(h.b());
    }

    @Test
    void aRunStoppedAfterTheExchangeAppendsTheMoveOnTheNextRun() throws Exception {
        var h = provisionedAtA();
        var f = h.f();


        var lines = ledger(f);

        f.failLedgerAppendWhileFlagged();
        Files.writeString(work.resolve("ledger.fail"), "");

        var stopped = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), move());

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

        commitMore(f, "later");
        refused(f, h.b(), "not a clean checkout of the tip");
    }

    @Test
    void aCheckoutWithAnEditedTrackedFileIsRefused() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        Files.writeString(f.src.resolve("ops/v2/gate/temper-gate"), BROKER_B + "# edited after the commit\n");
        refused(f, h.b(), "not a clean checkout of the tip");
    }

    @Test
    void aCheckoutWithAnUntrackedFileUnderOpsV2IsRefused() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        Files.writeString(f.src.resolve("ops/v2/gate/planted"), "x\n");
        refused(f, h.b(), "which the commit does not");
    }

    /// F1 (v310): a symlink to a directory is listed by a walk among the directories, never among the files, so a file-set check alone does not see it. The tree holds no link
    /// (root-io refuses a tree with one), so any link under the checkout's ops/v2 is not the commit's.
    @Test
    void aCheckoutWithAnExtraSymlinkToADirectoryUnderOpsV2IsRefused() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        Files.createSymbolicLink(f.src.resolve("ops/v2/gate/linked"), f.src.resolve("ops/v2/lib"));
        refused(f, h.b(), "symlink at gate/linked");
    }

    /// The other half of F1: a commit whose ops/v2 holds a link (any target) is never a tree root-io accepts, so no checkout's link can match one. A pin: root-io refused such a
    /// tree before #310 too.
    @Test
    void aTipWhoseTreeHoldsASymlinkUnderOpsV2IsRefused() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        Files.createSymbolicLink(f.src.resolve("ops/v2/gate/linked"), Path.of("lib"));
        f.srcGit("add", ".");
        f.srcGit("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "C with a link");

        var c = f.tip();
        var before = f.snapshot();
        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, c, move());

        assertThat(r.rc()).as("<<lib-move tree with a link rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<lib-move tree with a link: named>>").contains("the tree has a symlink");
        assertThat(f.snapshot()).as("<<lib-move tree with a link: root unchanged>>").isEqualTo(before);
    }

    /// M1 (v310): --ci-api is accepted only beside the test seam. A run against the real root (no --root, --tools or seam) given --ci-api is usage, before any read: the gate
    /// can never be pointed at another server on a real host.
    @Test
    void ciApiWithoutTheTestSeamIsUsageAndTheServerIsNeverAsked() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var command = List.of(f.install(ProvisionFixture.SCRIPT).toString(), "--src", f.src.toString(), "--q0", ProvisionFixture.Q0, "--digest", ProvisionFixture.DIGEST,
                              "--login-key", ProvisionFixture.KEY_ARG, "--host", ProvisionFixture.HOST, "--tip", f.tip(), "--ci-api", ciBase());
        var r = ProvisionFixture.run(command, Map.of());

        assertThat(r.rc()).as("<<ci-api without the seam is usage>> %s", r.out()).isEqualTo(2);
        assertThat(r.out()).as("<<ci-api without the seam: the usage names --ci-api>>").contains("--ci-api is the test seam's");
        assertThat(asked).as("<<ci-api without the seam: the server is never asked>>").isEmpty();
    }

    @Test
    void aCheckoutWhoseChainIsWritableByOthersIsRefusedAndNothingChanges() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        Files.setPosixFilePermissions(f.src, java.nio.file.attribute.PosixFilePermissions.fromString("rwxrwxr-x"));

        var before = f.snapshot();
        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), move());

        assertThat(r.rc()).as("<<lib-move writable --src chain rc>> %s", r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<lib-move writable --src chain: root unchanged>>").isEqualTo(before);
    }

    /// B's parent (A's line) is read from objects: when an object of the walk is absent the answer is undecided, and undecided is a REFUSE, never a move.
    @Test
    void aHistoryThatCannotBeReadWholeLeavesAncestryUndecidedAndIsRefused() throws Exception {
        var h = provisionedAtA();
        var f = h.f();
        var d = commitMore(f, "D");

        Files.delete(f.src.resolve(".git/objects/" + h.b().substring(0, 2) + "/" + h.b().substring(2)));
        refused(f, d, "is not in the source");
    }

    @Test
    void theSameTipAgainIsASkipWithNoLedgerLineEvenWithARecord() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH lib-move same tip setup>>").isZero();

        var a = f.tip();
        var lines = ledger(f);


        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, a, move());

        assertThat(r.rc()).as("<<RUN-CRASH lib-move same tip>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<lib-move same tip: gate-files SKIP, ledger SKIP>>").containsPattern("plan gate-files\\s+SKIP").containsPattern("plan ledger\\s+SKIP");
        assertThat(ledger(f)).as("<<lib-move same tip appends nothing>>").isEqualTo(lines);
    }

    /// Going back to A after the move is not supported: A does not descend from the ledgered B. The refusal is the answer; nothing is changed.
    @Test
    void aRollbackToTheOldTipThroughTheProvisionerIsRefused() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        assertThat(f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), move()).rc()).as("<<RUN-CRASH lib-move rollback setup>>").isZero();
        f.srcGit("checkout", "-q", h.a());
        refused(f, h.a(), "does not descend from the ledgered tip " + h.b());
    }

    /// The hand-made undo (root-io exchange) is not a ledgered act: LIB is A's tree again and the ledger still names B, so the next provision refuses (LIB is not the ledgered tip): it fails shut.
    @Test
    void aHandMadeExchangeBackLeavesTheLedgerAheadOfLibAndTheNextRunRefuses() throws Exception {
        var h = provisionedAtA();
        var f = h.f();

        assertThat(f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), move()).rc()).as("<<RUN-CRASH lib-move hand exchange setup>>").isZero();

        var lib = f.root.resolve(LIB);
        var prev = f.root.resolve(LIB + ".prev");
        var parked = f.root.resolve(LIB + ".parked");

        Files.move(lib, parked);
        Files.move(prev, lib);
        Files.move(parked, prev);
        f.tighten();
        assertThat(Files.readString(f.root.resolve(BROKER))).as("<<lib-move LIB is A's tree again>>").isEqualTo(BROKER_A);

        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), move());

        assertThat(r.rc()).as("<<lib-move hand exchange rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<lib-move hand exchange: LIB differs from its tip, REFUSE>>").containsPattern("plan gate-files\\s+REFUSE");
    }

    @Test
    void aFailedCiOkIsRefused() throws Exception {
        conclusion = "failure";
        ciRefused("is completed/failure, not completed/success");
    }

    @Test
    void aCiOkThatHasNotCompletedIsRefused() throws Exception {
        status = "in_progress";
        conclusion = null;
        ciRefused("in_progress/None, not completed/success");
    }

    @Test
    void aTipWithNoCiOkRunIsRefused() throws Exception {
        omit = true;
        ciRefused("no check run ci-ok exists");
    }

    @Test
    void aCiOkRunOfAnotherShaIsRefused() throws Exception {
        runSha = "4".repeat(40);
        ciRefused("the ci-ok run is for " + "4".repeat(40));
    }

    @Test
    void anUnreachableApiLeavesCiOkUndecidedAndIsRefused() throws Exception {
        var h = provisionedAtA();

        ci.stop(0);
        refused(h.f(), h.b(), "is undecided");
    }

    @Test
    void anApiErrorAndAnUnreadableAnswerLeaveCiOkUndecided() throws Exception {
        http = 500;
        ciRefused("is undecided");
    }

    @Test
    void anUnreadableAnswerLeavesCiOkUndecided() throws Exception {
        raw = "not json at all";
        ciRefused("is undecided");
    }

    @Test
    void theMoveAsksForTheCiOkRunOfExactlyTheTipAndNothingElse() throws Exception {
        var h = provisionedAtA();
        var r = h.f().provisionWithTip(ProvisionFixture.SCRIPT, h.b(), move());

        assertThat(r.rc()).as("<<RUN-CRASH ci-ok ask>> %s", r.out()).isZero();
        assertThat(asked).as("<<ci-ok one request for the tip's check-runs, named ci-ok>>").contains("/repos/pragmaticalabs/temper/commits/" + h.b() + "/check-runs?check_name=ci-ok");
    }

    @Test
    void aCheckoutMissingAFileOfTheTipIsRefused() throws Exception {
        var h = provisionedAtA();

        Files.delete(h.f().src.resolve("ops/v2/gate/lib/drift-read"));
        refused(h.f(), h.b(), "not a clean checkout of the tip");
    }

    @Test
    void aLedgerThatOthersCanWriteIsRefused() throws Exception {
        var h = provisionedAtA();

        h.f().chmod("etc/temper/ledger", "rw-rw-r--");
        refused(h.f(), h.b(), "group/other-writable");
    }

    /// the tip LIB moves from is the last PROVISION line: a seed-host line after it (another tip) changes nothing.
    @Test
    void aLaterSeedHostLineDoesNotChangeTheTipTheMoveStartsFrom() throws Exception {
        var h = provisionedAtA();
        var f = h.f();
        var path = f.root.resolve("etc/temper/ledger");
        var last = ledger(f).getLast();
        var seed = last.replace(" provision ", " seed-host ").replace(h.a(), "9".repeat(40));

        Files.writeString(path, Files.readString(path) + seed + "\n");

        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, h.b(), move());

        assertThat(r.rc()).as("<<RUN-CRASH seed-host line after the provision line>> %s", r.out()).isZero();
        assertThat(Files.readString(f.root.resolve(BROKER))).as("<<the move started from the provision line's tip>>").isEqualTo(BROKER_B);
        assertThat(tipOf(ledger(f).getLast())).as("<<the move's line names B>>").isEqualTo(h.b());
    }

    private void ciRefused(String keyword) throws Exception {
        var h = provisionedAtA();

        refused(h.f(), h.b(), keyword);
    }

    private void refused(ProvisionFixture f, String tip, String keyword) throws Exception {
        var before = f.snapshot();
        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, tip, move());

        assertThat(r.rc()).as("<<lib-move refusal rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<lib-move refusal names gate-files and why>>").containsPattern("plan gate-files\\s+REFUSE").contains(keyword);
        assertThat(f.snapshot()).as("<<lib-move refusal: root byte-identical>>").isEqualTo(before);
    }
}
