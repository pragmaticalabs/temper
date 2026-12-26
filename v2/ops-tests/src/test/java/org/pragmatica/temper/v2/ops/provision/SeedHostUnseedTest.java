package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.assertj.core.api.Assertions.assertThat;


/// `unseed`: takes back the files and links of the table (never a directory), appends one `unseed` line, refuses what is not seed-host's or what is in use, and writes
/// nothing when it refuses.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class SeedHostUnseedTest {
    private static final List<String> FILES = List.of("etc/systemd/system/temper.slice", "etc/systemd/system/user@1001.service.d/90-temper.conf",
                                                      "etc/systemd/user/temper-docker.service", "etc/systemd/system/user.slice.d/90-temper.conf",
                                                      "etc/systemd/system/system.slice.d/90-temper.conf", "etc/systemd/system/user-1001.slice.d/90-temper.conf",
                                                      "etc/sysctl.d/90-temper-ports.conf", "etc/systemd/user/temper-docker.service.d/dockerd.conf");
    private static final List<String> LINKS = List.of("etc/systemd/user/default.target.wants/temper-docker.service", "srv/temper/m2-seed");
    private static final List<String> DIRS = List.of("var/lib/temper-docker", "home/temper/.temper/out", "srv/temper", "srv/temper/m2-seed-empty");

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

    private boolean exists(String relative) {
        return Files.exists(fx.root.resolve(relative), LinkOption.NOFOLLOW_LINKS);
    }

    private void seeded() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        fx.reboot();
    }

    @Test
    void aRoundTripRemovesTheFilesAndLinksAndLeavesTheDirectories() throws Exception {
        seeded();

        var ledgerBefore = fx.ledgerLines();
        var out = fx.unseed();

        assertThat(out.rc()).as(out.out()).isZero();

        for (var p : FILES) {
            assertThat(exists(p)).as(p).isFalse();
        }

        for (var p : LINKS) {
            assertThat(exists(p)).as(p).isFalse();
        }

        for (var p : DIRS) {
            assertThat(Files.isDirectory(fx.root.resolve(p))).as(p).isTrue();
        }

        var ledger = fx.ledgerLines();
        var last = ledger.get(ledger.size() - 1).split(" ");
        var seeded = ledgerBefore.get(ledgerBefore.size() - 1).split(" ");

        assertThat(ledger).hasSize(ledgerBefore.size() + 1);
        assertThat(last[1]).isEqualTo("unseed");
        assertThat(last[2]).isEqualTo(fx.installedMd5("etc/temper/host-gates.rows"));
        assertThat(last[3]).isEqualTo(fx.installedMd5("etc/temper/terms"));
        assertThat(last[4]).isEqualTo(seeded[4]);
        assertThat(last[5]).isEqualTo(seeded[5]);
    }

    @Test
    void aSecondUnseedRemovesNothingAndAppendsNothing() throws Exception {
        seeded();
        assertThat(fx.unseed().rc()).isZero();

        var snapshot = fx.snapshot();
        var rioLines = fx.rioLines();
        var again = fx.unseed();

        assertThat(again.rc()).as(again.out()).isZero();
        assertThat(fx.snapshot()).isEqualTo(snapshot);
        assertThat(fx.writeCalls(rioLines)).isEmpty();
    }

    @Test
    void aHostThatWasNeverSeededIsLeftAloneWithoutALedgerLine() throws Exception {
        var before = fx.snapshot();
        var out = fx.unseed();

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(fx.snapshot()).isEqualTo(before);
        assertThat(fx.writeCalls(0)).isEmpty();
    }

    @Test
    void unseedThenApplyRestoresTheRows() throws Exception {
        seeded();
        assertThat(fx.unseed().rc()).isZero();
        seeded();

        for (var p : FILES) {
            assertThat(exists(p)).as(p).isTrue();
        }

        for (var p : LINKS) {
            assertThat(exists(p)).as(p).isTrue();
        }
    }

    @Test
    void anActiveAgentRefusesAndNothingIsRemoved() throws Exception {
        seeded();
        fx.flag("agent.active");

        var before = fx.snapshot();
        var rioLines = fx.rioLines();
        var out = fx.unseed();

        assertThat(out.rc()).as(out.out()).isEqualTo(3);
        assertThat(fx.snapshot()).isEqualTo(before);
        assertThat(fx.writeCalls(rioLines)).isEmpty();
    }

    @Test
    void aLoadedJobUnitRefusesAndNothingIsRemoved() throws Exception {
        seeded();
        Files.writeString(work.resolve("jobs.loaded"), "temper-job-7.service loaded active running a job\n");

        var before = fx.snapshot();
        var rioLines = fx.rioLines();
        var out = fx.unseed();

        assertThat(out.rc()).as(out.out()).isEqualTo(3);
        assertThat(fx.snapshot()).isEqualTo(before);
        assertThat(fx.writeCalls(rioLines)).isEmpty();
    }

    @Test
    void aFileSeedHostDidNotWriteRefusesTheWholeRun() throws Exception {
        seeded();
        Files.writeString(fx.root.resolve("etc/systemd/user/temper-docker.service"), "[Service]\nExecStart=/bin/true\n");

        var before = fx.snapshot();
        var rioLines = fx.rioLines();
        var out = fx.unseed();

        assertThat(out.rc()).as(out.out()).isEqualTo(3);
        assertThat(fx.snapshot()).as("the rows before it in the order were not removed either").isEqualTo(before);
        assertThat(fx.writeCalls(rioLines)).isEmpty();
    }

    @Test
    void aForeignLinkRefusesTheWholeRun() throws Exception {
        seeded();
        Files.delete(fx.root.resolve("srv/temper/m2-seed"));
        Files.createSymbolicLink(fx.root.resolve("srv/temper/m2-seed"), Path.of("elsewhere"));

        var before = fx.snapshot();
        var out = fx.unseed();

        assertThat(out.rc()).as(out.out()).isEqualTo(3);
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    @Test
    void aDerivedFileWithOtherNumbersIsRemovedAsSeedHostsOwn() throws Exception {
        seeded();
        Files.writeString(fx.root.resolve("etc/systemd/system/temper.slice"), "[Unit]\nDescription=temper party\n\n[Slice]\nMemoryMax=12345\nMemorySwapMax=0\n");

        var out = fx.unseed();

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(exists("etc/systemd/system/temper.slice")).isFalse();
    }

    @Test
    void aRowAlreadyAbsentIsSkippedAndTheRestRemoved() throws Exception {
        seeded();
        Files.delete(fx.root.resolve("etc/systemd/system/user.slice.d/90-temper.conf"));

        var out = fx.unseed();

        assertThat(out.rc()).as(out.out()).isZero();

        for (var p : FILES) {
            assertThat(exists(p)).as(p).isFalse();
        }
    }

    @Test
    void withoutALedgerNothingIsRemoved() throws Exception {
        seeded();
        Files.delete(fx.root.resolve("etc/temper/ledger"));

        var before = fx.snapshot();
        var rioLines = fx.rioLines();
        var out = fx.unseed();

        assertThat(out.rc()).as(out.out()).isEqualTo(3);
        assertThat(fx.snapshot()).isEqualTo(before);
        assertThat(fx.writeCalls(rioLines)).isEmpty();
    }

    @Test
    void unseedWritesNoPathOutsideTheTable() throws Exception {
        seeded();

        var rioLines = fx.rioLines();

        assertThat(fx.unseed().rc()).isZero();

        var allowed = SeedHostFixture.withAncestors(fx.tablePaths(fx.table()));

        for (var call : fx.writeCalls(rioLines)) {
            var words = call.split(" ");

            assertThat(words[0]).isIn("remove", "ledger-append");
            assertThat(allowed).contains(words[0].equals("ledger-append") ? words[1] : words[words.length - 1]);
        }
    }
}
