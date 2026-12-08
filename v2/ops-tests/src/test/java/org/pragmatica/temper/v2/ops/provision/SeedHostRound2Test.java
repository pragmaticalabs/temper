package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// C-V284-R1 items 2-6: the exit-code contract (rc 3 is "nothing written by this run"), live-state actions decided from live state, unseed never claiming a clean exit
/// while live state persists, a land that leaves an existing parent directory's mode alone, and a q0 that ends in a newline.
class SeedHostRound2Test {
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

    // ---- item 2: rc 3 means nothing written ----

    @Test
    void aPortCheckThatRefusesAfterAWriteDoesNotExitWithTheNothingWrittenCode() throws Exception {
        fx.flag("sysctl.stuck");

        var out = fx.apply();

        assertThat(out.out()).contains("act  wp1");
        assertThat(out.rc()).as("rows were written: " + out.out()).isNotEqualTo(3).isNotZero();
        assertThat(fx.ledgerLines()).as("no ledger line after a refusal past the writes").isEmpty();
    }

    // ---- item 3: sysctl and the user-manager reload follow live state ----

    @Test
    void aRerunAfterAStopBetweenTheWp1WriteAndSysctlRunsSysctl() throws Exception {
        fx.flag("sysctl.stuck");
        assertThat(fx.apply().rc()).isNotZero();
        fx.unflag("sysctl.stuck");
        fx.resetLogs();

        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(fx.trace()).as("sysctl -p ran on the rerun, though wp1's file was already there").contains("sysctl -p");
        assertThat(Files.readString(work.resolve("host.range")).trim()).isEqualTo("49152 60999");
    }

    @Test
    void anAppliedRunReloadsTheUserManagerWhenItIsRunningAndNotWhenItIsNot() throws Exception {
        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(fx.trace()).contains("systemctl --user -M temper@ daemon-reload");

        var other = new SeedHostFixture(work.resolve("idle"));

        other.flag("usermgr.inactive");
        assertThat(other.apply().rc()).isZero();
        assertThat(other.trace()).doesNotContain("--user -M temper@ daemon-reload");
        other.relax();
    }

    // ---- item 4: unseed ----

    @Test
    void unseedDoesNotPrintDoneWithRcZeroWhileTheKernelRangeAndTheSlicePersist() throws Exception {
        assertThat(fx.apply().rc()).isZero();

        var out = fx.unseed();

        assertThat(out.rc()).as(out.out()).isNotZero();
        assertThat(out.out()).doesNotContain("DONE unseeded").contains("ip_local_port_range").contains("user@1001");
    }

    @Test
    void unseedIsDoneOnceTheLiveStateIsBackToTheDefault() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        Files.writeString(work.resolve("host.range"), "32768 60999\n");
        Files.writeString(work.resolve("slice.effective"), "user.slice\n");

        var out = fx.unseed();

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(out.out()).contains("DONE unseeded");
    }

    // ---- item 5: land leaves an existing parent's mode alone ----

    @Test
    void anExistingParentDirectoryKeepsItsMode() throws Exception {
        for (var parent : new String[] {"etc/sysctl.d", "etc/systemd/user"}) {
            Files.createDirectories(fx.root.resolve(parent));
            Files.setPosixFilePermissions(fx.root.resolve(parent), PosixFilePermissions.fromString("rwxr-x---"));
        }

        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isZero();

        for (var parent : new String[] {"etc/sysctl.d", "etc/systemd/user"}) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(fx.root.resolve(parent)))).as(parent).isEqualTo("rwxr-x---");
        }
    }

    @Test
    void aMissingParentDirectoryIsCreatedAt0755() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(fx.root.resolve("etc/sysctl.d")))).isEqualTo("rwxr-xr-x");
    }

    // ---- item 6: a trailing newline is no size ----

    @Test
    void aQ0WithATrailingNewlineIsRefusedNotATraceback() throws Exception {
        var before = fx.snapshot();
        var out = fx.apply("--q0", "16G\n");

        assertThat(out.out()).doesNotContain("Traceback");
        fx.assertRefused(out, before);
    }

    @Test
    void aTipOrRevWithATrailingNewlineIsAUsageError() throws Exception {
        assertThat(fx.apply("--tip", SeedHostFixture.TIP + "\n").rc()).isEqualTo(2);
        assertThat(fx.apply("--rev", SeedHostFixture.REV + "\n").rc()).isEqualTo(2);
    }
}
