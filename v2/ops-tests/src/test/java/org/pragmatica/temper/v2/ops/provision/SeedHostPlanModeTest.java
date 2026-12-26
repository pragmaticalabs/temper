package org.pragmatica.temper.v2.ops.provision;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;

/// `seed-host plan --tip SHA --host NAME --src DIR` (C-SWITCH-R3 3): every host read and the whole plan, zero writes, on a host that is not provisioned yet
/// (no /etc/temper, no uid temper, no LIB). The rows and the terms come from the commit. Every refusal is collected and printed; exit 0 with none, 3 with some.
/// root-io's `--plan` is what refuses a write (RootIoPlanTest): seed-host passes it on every call.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class SeedHostPlanModeTest {
    static final String GIT = "/usr/bin/git";
    static final String HOST = "cloudbb-15";

    @TempDir
    Path work;

    SeedHostFixture fx;
    Path repo;
    String commit;

    @BeforeEach
    void setUp() throws Exception {
        fx = new SeedHostFixture(work);
        repo = Files.createDirectories(work.resolve("src"));
        git("init", "-q");
        git("config", "gc.auto", "0");
        git("config", "maintenance.auto", "false");
        git("config", "gc.autoDetach", "false");
        Files.createDirectories(repo.resolve("ops/v2/provision/terms"));
        Files.writeString(repo.resolve("ops/v2/provision/terms/" + HOST + ".toml"), SeedHostFixture.termsText(java.util.Map.of()));
        for (var file : List.of("ops/v2/provision/docker-root", "ops/v2/provision/seed-host", "ops/v2/lib/root-io", "ops/v2/lib/stage-key",
                                "ops/v2/lib/dockerd-narrow", "ops/v2/lib/busctl-shim/busctl", "v2/temper-terms/src/main/python/temper-terms")) {
            Files.createDirectories(repo.resolve(file).getParent());
            Files.writeString(repo.resolve(file), Files.readString(Path.of("..", "..").resolve(file).toAbsolutePath().normalize()));
        }
        Files.createDirectories(repo.resolve("v2/ci"));
        Files.writeString(repo.resolve("v2/ci/terra-pin"), TerraFixture.PIN + "\n");
        git("add", "-A");
        git("commit", "-q", "-m", "c1");
        commit = git("rev-parse", "HEAD");
        TerraFixture.stage(fx, TerraFixture.tar(TerraFixture.PIN), TerraFixture.PIN, commit, null);
    }

    @AfterEach
    void tearDown() throws Exception {
        fx.relax();
    }

    private String git(String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of(GIT, "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false", "-C", repo.toString()));

        command.addAll(List.of(args));

        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));
        var outFile = Files.createTempFile(work, "git", ".out");

        builder.redirectErrorStream(true);
        builder.redirectOutput(outFile.toFile());

        var process = HermeticProcess.start(builder);

        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();

        var text = Files.readString(outFile);

        assertThat(process.exitValue()).as(String.join(" ", args) + ": " + text).isZero();

        try (Stream<Path> all = Files.walk(repo)) {
            for (var p : (Iterable<Path>) all::iterator) {
                if (Files.isDirectory(p) && !Files.isSymbolicLink(p)) {
                    var perms = Files.getPosixFilePermissions(p);

                    perms.removeAll(List.of(PosixFilePermission.GROUP_WRITE, PosixFilePermission.OTHERS_WRITE));
                    Files.setPosixFilePermissions(p, perms);
                }
            }
        }

        return text.strip();
    }

    private SeedHostFixture.Out plan(String... extra) throws Exception {
        var command = new ArrayList<String>(List.of(fx.install(SeedHostFixture.SCRIPT).toString(), "plan", "--tip", commit, "--host", HOST, "--src", repo.toString(),
                                                    "--terra-tar", "/srv/temper/incoming/" + TerraFixture.name(TerraFixture.PIN),
                                                    "--release-record", "/srv/temper/incoming/RELEASE-RECORD"));

        command.addAll(fx.seam());
        command.addAll(List.of(extra));
        fx.tighten();

        return SeedHostFixture.run(command);
    }

    private void unprovision() throws Exception {
        try (Stream<Path> all = Files.walk(fx.root.resolve("etc/temper"))) {
            for (var p : all.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(p);
            }
        }

        fx.plant("etc/passwd", "root:x:0:0:root:/root:/bin/bash\n");
        fx.plant("etc/subuid", "");
        fx.plant("etc/subgid", "");
        Files.delete(fx.root.resolve(SeedHostFixture.WRAPPER));
    }

    private void assertNothingWritten(java.util.Map<String, String> before) throws Exception {
        assertThat(fx.snapshot()).as("<<the host is byte-identical>>").isEqualTo(before);
        assertThat(fx.writeCalls(0)).as("<<no write verb was even called>>").isEmpty();
        assertThat(fx.writingDrops(0)).isEmpty();
        assertThat(fx.trace()).as("<<no tool that acts was run>>").doesNotContain("daemon-reload").doesNotContain("restart").doesNotContain("sysctl -p");
        assertThat(fx.ledgerLines()).isEmpty();
    }

    @Test
    void planOnAHostWithNoEtcTemperAndNoUidTemperWritesNothingAndListsEveryRow() throws Exception {
        unprovision();

        var before = fx.snapshot();
        var out = plan();

        assertThat(out.rc()).as("<<waits only: 7, never 0 (all ready) and never 3 (refused)>>" + out.out()).isEqualTo(7);
        assertThat(out.out()).doesNotContain("REFUSED").contains("[provisioner step user-temper]");
        assertThat(out.out()).as("<<the checks whose input the provisioner installs later are named, not passed>>").containsPattern("(?m)^unchecked +\\[provisioner step (etc-temper|gate-files)\\]");

        for (var row : fx.table()) {
            assertThat(out.out()).as("<<row " + row[0] + ">>").containsPattern("(?m)^plan +" + row[0] + " ");
        }

        assertThat(out.out()).as("<<absent because the provisioner has not run: a plan line, not a refusal>>").contains("uid temper").contains("not provisioned");
        assertThat(out.out()).as("<<the terms are the commit's, there is no /etc/temper to read>>").contains("terms " + SeedHostFixture.md5(SeedHostFixture.termsText(java.util.Map.of())));
        assertNothingWritten(before);
    }

    @Test
    void planOnAProvisionedHostThatNeedsARestartPlansItAndRunsNothing() throws Exception {
        var before = fx.snapshot();
        var out = plan();

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(out.out()).contains("restart user@" + SeedHostFixture.UID_T + ".service");
        assertNothingWritten(before);
    }

    @Test
    void planCollectsEveryRefusalAndStillListsTheOtherRows() throws Exception {
        // two independent refusals: the user unit directory is a link (root-io's walk refuses it), and /etc/subuid holds two temper lines
        Files.createDirectories(fx.root.resolve("elsewhere"));
        Files.createDirectories(fx.root.resolve("etc/systemd"));
        Files.createSymbolicLink(fx.root.resolve("etc/systemd/user"), Path.of("../../elsewhere"));
        fx.plant("etc/subuid", "temper:100000:65536\ntemper:200000:65536\n");

        var before = fx.snapshot();
        var out = plan();

        assertThat(out.rc()).as(out.out()).isEqualTo(3);
        assertThat(out.out()).as("<<the first refusal>>").contains("/etc/subuid");
        assertThat(out.out()).as("<<the second refusal, after the first>>").contains("/etc/systemd/user");
        assertThat(out.out().lines().filter(l -> l.startsWith("refuse ")).count()).as("<<one line per refusal>>").isGreaterThanOrEqualTo(2);
        assertThat(out.out()).containsPattern("(?m)^REFUSED: [0-9]+ refusals");

        for (var id : List.of("w1", "w7", "wp1")) {
            assertThat(out.out()).as("<<row " + id + " is still planned>>").containsPattern("(?m)^plan +" + id + " ");
        }

        assertNothingWritten(before);
    }

    /// C-SWITCH-R4 (b): the three docker packages at different versions (cloudbb-14: docker-ce 29.3.1, rootless-extras 29.10.1) are REFUSED, by plan and by apply,
    /// before the first write
    @Test
    void skewedDockerVersionsAreRefusedByPlanAndByApplyAndTheLedgerStaysEmpty() throws Exception {
        fx.plant("var/lib/fake-dpkg", "uidmap\nslirp4netns\npasst\ndocker-ce=5:29.3.1-1\ndocker-ce-cli=5:29.3.1-1\ndocker-ce-rootless-extras=5:29.10.1-1\n");

        var before = fx.snapshot();
        var planned = plan();
        var applied = fx.apply();

        assertThat(planned.rc()).as(planned.out()).isEqualTo(3);
        assertThat(planned.out()).contains("docker-ce").contains("29.3.1").contains("29.10.1");
        assertThat(applied.rc()).as(applied.out()).isEqualTo(3);
        assertThat(applied.out()).contains("29.3.1").contains("29.10.1");
        assertNothingWritten(before);
    }

    @Test
    void alignedDockerVersionsAreNotRefused() throws Exception {
        var out = plan();

        assertThat(out.rc()).as(out.out()).isZero();
    }

    /// C-SWITCH-R6 1-2: ABSENT terms and LIB are `unchecked`, naming their step and every check they skip; exit 7 (never 0)
    @Test
    void anUnprovisionedHostListsEveryCheckItSkips() throws Exception {
        unprovision();

        var out = plan();

        assertThat(out.rc()).isEqualTo(7);
        assertThat(out.out()).containsPattern("(?m)^unchecked +\\[provisioner step etc-temper\\].*temper-terms check.*Q_min.*S_min.*capped check");
        assertThat(out.out()).containsPattern("(?m)^unchecked +\\[provisioner step gate-files\\].*owner.*mode");
    }

    /// a PRESENT terms file that does not parse is a refusal, not an unchecked line, even on a host with no uid temper
    @Test
    void presentButMalformedTermsAreRefusedNotUnchecked() throws Exception {
        unprovision();
        Files.createDirectories(fx.root.resolve("etc/temper"));
        fx.plant("etc/temper/terms", "this is not a terms file\n");

        var out = plan();

        assertThat(out.rc()).as(out.out()).isEqualTo(3);
        assertThat(out.out()).contains("REFUSED").contains("temper-terms");
        assertThat(out.out()).doesNotContainPattern("(?m)^unchecked +\\[provisioner step etc-temper\\]");
    }

    @Test
    void aPresentLibWrapperWithTheWrongModeIsRefusedNotUnchecked() throws Exception {
        unprovision();
        fx.plant(SeedHostFixture.WRAPPER, "#!/bin/sh\n");
        java.nio.file.Files.setPosixFilePermissions(fx.root.resolve(SeedHostFixture.WRAPPER), java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"));

        var out = plan();

        assertThat(out.rc()).as(out.out()).isEqualTo(3);
        assertThat(out.out()).doesNotContainPattern("(?m)^unchecked +\\[provisioner step gate-files\\]");
    }

    /// C-SWITCH-R5 2 / R6 (N1): every wait or unchecked line names its provisioner step, the live-state line included
    @Test
    void everyWaitOrUncheckedLineNamesItsProvisionerStep() throws Exception {
        unprovision();

        var out = plan();
        var lines = out.out().lines().filter(l -> l.startsWith("wait") || l.startsWith("unchecked")).toList();

        assertThat(lines).isNotEmpty();
        assertThat(lines).allSatisfy(l -> assertThat(l).containsPattern("^(wait|unchecked) +\\[provisioner step [a-z-]+\\] "));
        assertThat(out.out()).containsPattern("(?m)^wait +\\[provisioner step user-temper\\] the live-state reads");
    }

    /// C-SWITCH-R7 (d), by RECORDING (not static extraction): plan runs on the fixture in its host states and every host-read argv it sends root-io is admitted by root-io's
    /// plan table (no "plan mode refuses" anywhere), and the shapes seen cover every tool of the table. A shape that seed-host adds and the table lacks is refused here.
    @Test
    void everyHostReadArgvPlanEmitsIsInTheTable() throws Exception {
        fx.plant("run/user/" + SeedHostFixture.UID_T + "/dockerd-rootless/child_pid", "4242\n");
        Files.writeString(work.resolve("jobs.loaded"), "temper-job-1.service loaded active running\n");
        Files.writeString(work.resolve("agent.active"), "");

        // a link row that exists, so plan reads its target (readlink)
        Files.createDirectories(fx.root.resolve("etc/systemd/user/default.target.wants"));
        Files.createSymbolicLink(fx.root.resolve("etc/systemd/user/default.target.wants/temper-docker.service"), Path.of("../temper-docker.service"));

        var states = new ArrayList<String>();

        states.add(plan().out());
        Files.delete(work.resolve("agent.active"));  // the agent is not active: in_use() goes on to list the job units
        states.add(plan().out());
        Files.writeString(work.resolve("agent.active"), "");
        fx.plant("var/lib/fake-dpkg", "uidmap\nslirp4netns\npasst\ndocker-ce=5:29.3.1-1\ndocker-ce-cli=5:29.3.1-1\ndocker-ce-rootless-extras=5:29.10.1-1\n");
        states.add(plan().out());
        unprovision();
        states.add(plan().out());

        for (var s : states) {
            assertThat(s).as("<<a read the table refuses would be a refusal here>>").doesNotContain("plan mode refuses");
        }

        var shapes = new java.util.TreeSet<String>();

        for (var line : fx.rioLog().split("\n")) {
            if (line.startsWith("host-read -- ")) {
                var f = line.split(" ");
                var base = f[2].substring(f[2].lastIndexOf('/') + 1);

                shapes.add(base + (f.length > 3 ? " " + f[3] : "") + (base.equals("systemctl") && f.length > 4 && f[3].equals("is-active") ? " " + f[4] : ""));
            }
        }

        assertThat(shapes).as("<<the argv shapes plan sent, by tool and verb>>").contains("getent passwd", "getent group", "dpkg-query --show",
                                                                                          "sysctl -n", "nsenter -t", "temper-terms check", "temper-terms get", "systemctl show",
                                                                                          "systemctl is-active --user", "systemctl list-units");
        assertThat(shapes).anyMatch(x -> x.startsWith("readlink /"));
    }

    @Test
    void planWithTheTerraTarChecksItReadOnlyAndShowsTheTerraRowsAsDo() throws Exception {
        var before = fx.snapshot();
        var out = plan();

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(out.out()).containsPattern("plan w21 +DO ").containsPattern("plan w22 +DO ");
        assertNothingWritten(before);
        assertThat(fx.rioLog()).contains("terra-sha256 --pin " + TerraFixture.PIN).doesNotContain("install-terra");
    }

    @Test
    void planWithATarWhoseJarIsAlteredRefusesWithTheNamedCauseAndWritesNothing() throws Exception {
        TerraFixture.stage(fx, TerraFixture.tar(TerraFixture.PIN, "ALTERED", "JAR-BYTES"), TerraFixture.PIN, commit, null);

        var before = fx.snapshot();
        var out = plan();

        assertThat(out.rc()).as(out.out()).isEqualTo(3);
        assertThat(out.out()).contains("core-1.0.jar does not match SHA256SUMS");
        assertNothingWritten(before);
    }

    @Test
    void planWithoutTheTerraArgumentsSaysTheyAreUncheckedAndWaitsForTheProvisioner() throws Exception {
        var command = new ArrayList<String>(List.of(fx.install(SeedHostFixture.SCRIPT).toString(), "plan", "--tip", commit, "--host", HOST, "--src", repo.toString()));

        command.addAll(fx.seam());
        fx.tighten();

        var out = SeedHostFixture.run(command);

        assertThat(out.rc()).as(out.out()).isEqualTo(7);
        assertThat(out.out()).containsPattern("(?m)^unchecked +\\[provisioner step release-stage\\].*--terra-tar, --release-record missing").containsPattern("plan w21 +\\?\\?");
        assertThat(out.out()).doesNotContain("REFUSED");
    }
}
