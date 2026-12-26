package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.assertj.core.api.Assertions.assertThat;


/// I7 (one ledger line, last, iff something changed), I8 (a rerun makes no write call), I9 (the plan is read before the first write), I10 (a foreign file is never
/// overwritten), I12 (the seam never reaches the real root) and I14 (the ledger precondition).
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class SeedHostPlanTest {
    private static final String SLICE = "etc/systemd/system/temper.slice";
    private static final String DOCKER_UNIT = "etc/systemd/user/temper-docker.service";

    @TempDir
    Path work;

    SeedHostFixture fx;

    @BeforeEach
    void setUp() throws Exception {
        fx = new SeedHostFixture(work);
    }

    @AfterEach
    void tearDown() throws Exception {
        fx.relax();
    }

    private List<String> ledger() throws Exception {
        return fx.ledgerLines();
    }

    @Test
    void theLedgerGainsOneSeedHostLineLastAndItIsTheLastWriteCall() throws Exception {
        fx.plant("etc/temper/ledger", SeedHostFixture.ledgerLine("provision") + "\n");

        assertThat(fx.apply().rc()).isZero();

        var lines = ledger();
        var fields = lines.get(lines.size() - 1).split(" ");

        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).isEqualTo(SeedHostFixture.ledgerLine("provision"));
        assertThat(fields).hasSize(6);
        assertThat(fields[1]).isEqualTo("seed-host");
        assertThat(fields[2]).as("md5 of the installed rows").isEqualTo(fx.installedMd5("etc/temper/host-gates.rows"));
        assertThat(fields[3]).as("md5 of the installed terms").isEqualTo(fx.installedMd5("etc/temper/terms"));
        assertThat(fields[4]).isEqualTo(SeedHostFixture.REV);
        assertThat(fields[5]).isEqualTo(SeedHostFixture.TIP);

        var calls = fx.writeCalls(0);

        assertThat(calls.stream().filter(c -> c.startsWith("ledger-append")).count()).isEqualTo(1);
        assertThat(calls.get(calls.size() - 1)).startsWith("ledger-append");
    }

    /// C-SWITCH-R10c1: field 3 is ledger_form.rows_digest: with /etc/temper/exceptions holding bytes, md5(rows + "\0temper-exceptions\0" + exceptions).
    @Test
    void withAnExceptionsFile_theSeedHostLinesField3FoldsItIntoTheRowsMd5() throws Exception {
        fx.plant("etc/temper/ledger", SeedHostFixture.ledgerLine("provision") + "\n");
        fx.plant("etc/temper/exceptions", "syslog group adm 4\n");
        fx.tighten();

        var r = fx.apply();

        assertThat(r.rc()).as(r.out()).isZero();
        var lines = ledger();
        var fields = lines.get(lines.size() - 1).split(" ");

        assertThat(fields[1]).isEqualTo("seed-host");
        assertThat(fields[2]).as("rows folded with the exceptions file")
                             .isEqualTo(SeedHostFixture.md5(Files.readString(fx.root.resolve("etc/temper/host-gates.rows")) + "\0temper-exceptions\0" + "syslog group adm 4\n"));
    }

    @Test
    void aRerunWithEqualInputsMakesNoWriteCallAndAppendsNothing() throws Exception {
        assertThat(fx.apply().rc()).isZero();

        var snapshot = fx.snapshot();
        var rioLines = fx.rioLines();
        var ledgerLines = ledger().size();
        var drops = fx.dropLines().size();
        var again = fx.apply();

        assertThat(again.rc()).as(again.out()).isZero();
        assertThat(fx.writeCalls(rioLines)).isEmpty();
        assertThat(fx.snapshot()).isEqualTo(snapshot);
        assertThat(ledger()).hasSize(ledgerLines);
        assertThat(fx.writingDrops(drops)).isEmpty();
    }

    @Test
    void aTermsChangeOfQRestoresTheQueueSliceAloneAndAppendsOneLine() throws Exception {
        assertThat(fx.apply().rc()).isZero();

        var rioLines = fx.rioLines();
        var ledgerLines = ledger().size();

        fx.terms(java.util.Map.of("reserve", "" + (SeedHostFixture.RESERVE + SeedHostFixture.CEILING - 9 * SeedHostFixture.GIB)));
        assertThat(fx.apply().rc()).isZero();

        var calls = fx.writeCalls(rioLines);

        assertThat(Files.readString(fx.root.resolve(SLICE))).contains("MemoryMax=" + 9 * SeedHostFixture.GIB);
        assertThat(calls.stream().filter(c -> c.startsWith("write")).toList()).hasSize(1).allMatch(c -> c.endsWith("/etc/systemd/system/temper.slice"));
        assertThat(ledger()).hasSize(ledgerLines + 1);
    }

    @Test
    void aRunThatStoppedBeforeItsAppendIsFinishedByTheNextRun() throws Exception {
        assertThat(fx.apply().rc()).isZero();

        var rioLines = fx.rioLines();

        // the rows are all in place, but the last seed-host line no longer describes the installed terms
        fx.plant("etc/temper/terms", fx.terms + "\n# an edit that changes no number\n");

        assertThat(fx.apply().rc()).isZero();
        assertThat(fx.writeCalls(rioLines)).hasSize(1).allMatch(c -> c.startsWith("ledger-append"));
        assertThat(ledger()).hasSize(2);
    }

    @Test
    void aRefusedRowLateInThePlanLeavesEarlierRowsUnwritten() throws Exception {
        // w9 (the last S2 row before the ledger) is a link that points elsewhere: w1-w8 would have been written first without a plan
        fx.plant("srv/temper/elsewhere", "x");
        Files.createSymbolicLink(fx.root.resolve("srv/temper/m2-seed"), Path.of("elsewhere"));
        fx.tighten();

        var before = fx.snapshot();

        fx.assertRefused(fx.apply(), before);
    }

    @Test
    void aCapRefusedAtTheLastCutoverRowLeavesEverythingUnwritten() throws Exception {
        fx.pinned("user.slice/user-" + SeedHostFixture.UID_T + ".slice", SeedHostFixture.T_L);

        var before = fx.snapshot();

        fx.assertRefused(fx.apply(), before);
    }

    @Test
    void aForeignFileAtARowPathIsRefusedAndLeftAsItIs() throws Exception {
        fx.plant(DOCKER_UNIT, "[Service]\nExecStart=/bin/true\n");
        fx.tighten();

        var before = fx.snapshot();

        fx.assertRefused(fx.apply(), before);
        assertThat(Files.readString(fx.root.resolve(DOCKER_UNIT))).isEqualTo("[Service]\nExecStart=/bin/true\n");
    }

    @Test
    void aDerivedRowWithOtherNumbersIsRestoredButOneWithAnotherModeIsNot() throws Exception {
        var slice = fx.root.resolve(SLICE);

        fx.plant(SLICE, "[Slice]\nMemoryMax=1\n");
        Files.setPosixFilePermissions(slice, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));

        var before = fx.snapshot();

        fx.assertRefused(fx.apply(), before);
        Files.setPosixFilePermissions(slice, java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"));
        assertThat(fx.apply().rc()).isZero();
        assertThat(Files.readString(slice)).contains("MemoryMax=" + SeedHostFixture.CEILING);
    }

    @Test
    void aFileOwnedByAnotherUidThanTheTrustedOneIsRefused() throws Exception {
        var before = fx.snapshot();

        fx.assertRefused(fx.apply("--seam-uid", "" + (Long.parseLong(SeedHostFixture.uid()) + 1)), before);
    }

    @Test
    void theSeamNeverReachesTheRealRoot() throws Exception {
        var real = fx.raw("apply", "--tip", SeedHostFixture.TIP, "--rev", SeedHostFixture.REV, "--root", "/", "--seam-anchor", work.toString(),
                          "--seam-uid", SeedHostFixture.uid());
        var dotted = fx.raw("apply", "--tip", SeedHostFixture.TIP, "--rev", SeedHostFixture.REV, "--root", "//./..", "--tools",
                            fx.tools.toString());
        var noSeam = fx.raw("apply", "--tip", SeedHostFixture.TIP, "--rev", SeedHostFixture.REV, "--root", fx.root.toString());

        assertThat(real.rc()).as(real.out()).isEqualTo(2);
        assertThat(dotted.rc()).as(dotted.out()).isEqualTo(2);
        assertThat(noSeam.rc()).as(noSeam.out()).isEqualTo(2);
        assertThat(fx.writeCalls(0)).isEmpty();
    }

    @Test
    void anAbsentLedgerIsAcceptedAndCreated() throws Exception {
        assertThat(ledger()).isEmpty();
        assertThat(fx.apply().rc()).isZero();
        assertThat(ledger()).hasSize(1);
    }

    @Test
    void aSeedHostLedgerIsAcceptedAsWellAsTheProvisioners() throws Exception {
        fx.plant("etc/temper/ledger", SeedHostFixture.ledgerLine("seed-host") + "\n");

        assertThat(fx.apply().rc()).isZero();
        assertThat(ledger()).hasSize(2);
    }

    @Test
    void anEmptyTornOrForeignLedgerIsRefusedBeforeAnyWrite() throws Exception {
        var cases = List.of("", SeedHostFixture.ledgerLine("provision"), SeedHostFixture.ledgerLine("unseed") + "\n", SeedHostFixture.ledgerLine("provision") + "\ngarbage\n");

        for (var ledger : cases) {
            fx.plant("etc/temper/ledger", ledger);
            fx.tighten();

            var before = fx.snapshot();

            fx.assertRefused(fx.apply(), before);
        }
    }
}
