package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// #381 (CTO addition): a unit row counts as applied when the RUNNING process matches it, not when the file is written. Failure input: the unit file changes while dockerd keeps
/// running with the old data root. Chosen: apply restarts temper-docker when it wrote the unit (or the drop-in) of a running docker, or when the running process's
/// /proc/<pid>/cmdline does not carry the unit's `--data-root`; with a job or the agent running it refuses without `--move`.
class SeedHostDockerUnitTest {
    private static final String UNIT = "etc/systemd/user/temper-docker.service";
    private static final String PID = "4300";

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

    private String wantedRoot() throws Exception {
        return Files.readString(SeedHostFixture.DOCKER_ROOT_SOURCE).strip();
    }

    /// dockerd runs as MainPID 4300 with `root` as its --data-root
    private void running(String root) throws Exception {
        Files.writeString(work.resolve("docker.mainpid"), PID + "\n");
        fx.plant("proc/" + PID + "/cmdline", "/bin/sh\0/usr/bin/dockerd-rootless.sh\0--data-root\0" + root + "\0--exec-opt\0native.cgroupdriver=systemd\0");
    }

    private List<String> dockerRestarts() throws Exception {
        return fx.systemctlCalls().stream().filter(l -> l.contains(" restart temper-docker")).toList();
    }

    @Test
    void aUnitFileWrittenUnderARunningDockerRestartsIt() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        running(wantedRoot());
        Files.delete(fx.root.resolve(UNIT));

        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(dockerRestarts()).as("<<the unit was rewritten while dockerd ran: restarted>>").hasSize(1);
    }

    @Test
    void aRunningDockerOnAnotherDataRootIsRestartedEvenWhenTheFileIsAlreadyRight() throws Exception {
        // c14/c15, 2026-12-15: an earlier run wrote the unit and never restarted; this run finds every file equal and still leaves the daemon on the new config
        assertThat(fx.apply().rc()).isZero();
        running("/home/temper/.local/share/docker");

        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(dockerRestarts()).hasSize(1);
    }

    @Test
    void aRunningDockerThatMatchesTheUnitIsLeftAlone() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        running(wantedRoot());

        assertThat(fx.apply().rc()).isZero();
        assertThat(dockerRestarts()).isEmpty();
    }

    @Test
    void aMismatchedDockerUnderARunningJobIsRefusedWithoutMove() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        running("/home/temper/.local/share/docker");
        java.nio.file.Files.writeString(work.resolve("jobs.loaded"), "temper-job-7.service loaded active running a job\n");

        var before = fx.snapshot();
        // the setup run wrote; only what the refused run does after these marks counts
        var rioMark = fx.rioLines();
        var dropMark = fx.dropLines().size();

        var refused = fx.apply();

        assertThat(refused.rc()).as(refused.out()).isEqualTo(3);
        assertThat(fx.snapshot()).isEqualTo(before);
        assertThat(fx.writeCalls(rioMark)).as("a refused run makes no write call to root-io").isEmpty();
        assertThat(fx.writingDrops(dropMark)).as("a refused run runs only read-only commands as temper").isEmpty();
        assertThat(dockerRestarts()).isEmpty();
        assertThat(fx.apply("--move").rc()).isZero();
        assertThat(dockerRestarts()).hasSize(1);
    }
}
