package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.assertj.core.api.Assertions.assertThat;


/// C-R1-PROBE-B: temper.slice carries no Delegate (systemd 255 ignores it on a slice), the user@T drop-in carries Delegate=yes, and user@T restarts after the drop-in ONLY
/// when its effective Slice is not temper.slice; a restart that would kill the agent or a job is refused unless `--move`.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class SeedHostRestartTest {
    private static final String RESTART = "systemctl restart user@1001.service";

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

    @Test
    void theQueueSliceCarriesNoDelegate() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        assertThat(Files.readString(fx.root.resolve("etc/systemd/system/temper.slice"))).contains("MemoryMax=").doesNotContain("Delegate");
    }

    @Test
    void theUserManagerDropInCarriesDelegate() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        assertThat(Files.readString(fx.root.resolve("etc/systemd/system/user@1001.service.d/90-temper.conf"))).contains("Slice=temper.slice").contains("Delegate=yes");
    }

    @Test
    void theManagerRestartsOnceAfterTheReloadWhenItsSliceDiffers() throws Exception {
        assertThat(fx.apply().rc()).isZero();

        var calls = fx.systemctlCalls();

        assertThat(fx.restarts()).containsExactly(RESTART);
        assertThat(calls.indexOf("systemctl daemon-reload")).isGreaterThanOrEqualTo(0).isLessThan(calls.indexOf(RESTART));
    }

    @Test
    void noRestartWhenTheManagerAlreadyRunsInTheQueueSlice() throws Exception {
        Files.writeString(work.resolve("slice.effective"), "temper.slice\n");

        assertThat(fx.apply().rc()).isZero();
        assertThat(fx.restarts()).isEmpty();
    }

    @Test
    void aRerunWithTheAgentRunningLeavesItsPidAlone() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        Files.writeString(work.resolve("agent.pid"), "4242\n");
        fx.flag("agent.active");

        var before = fx.restarts().size();
        var again = fx.apply();

        assertThat(again.rc()).as(again.out()).isZero();
        assertThat(fx.restarts()).hasSize(before);
        assertThat(Files.readString(work.resolve("agent.pid"))).isEqualTo("4242\n");
    }

    @Test
    void aRestartUnderARunningAgentIsRefusedBeforeAnyWrite() throws Exception {
        fx.flag("agent.active");

        var before = fx.snapshot();

        fx.assertRefused(fx.apply(), before);
        assertThat(fx.restarts()).isEmpty();
    }

    @Test
    void aRestartUnderALoadedJobIsRefusedBeforeAnyWrite() throws Exception {
        Files.writeString(work.resolve("jobs.loaded"), "temper-job-7.service loaded active running a job\n");

        var before = fx.snapshot();

        fx.assertRefused(fx.apply(), before);
        assertThat(fx.restarts()).isEmpty();
    }

    @Test
    void moveAllowsTheRestartUnderARunningAgent() throws Exception {
        fx.flag("agent.active");

        var out = fx.apply("--move");

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(fx.restarts()).containsExactly(RESTART);
    }

    @Test
    void aRestartAloneIsMadeWithoutALedgerLine() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        Files.delete(work.resolve("slice.effective"));

        var lines = fx.ledgerLines().size();
        var before = fx.restarts().size();
        var again = fx.apply();

        assertThat(again.rc()).as(again.out()).isZero();
        assertThat(fx.restarts()).hasSize(before + 1);
        assertThat(fx.ledgerLines()).hasSize(lines);
    }
}
