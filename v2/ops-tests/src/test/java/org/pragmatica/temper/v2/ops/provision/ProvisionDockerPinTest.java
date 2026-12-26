package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.assertj.core.api.Assertions.assertThat;

/// C-SWITCH-R4 (a): the provisioner's packages step pins docker-ce, docker-ce-cli and docker-ce-rootless-extras at ONE version (5:29.10.1-1~ubuntu.24.04~noble).
/// Plan says SKIP only when all three are at it; every other state is DO.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class ProvisionDockerPinTest {
    static final String PIN = "5:29.10.1-1~ubuntu.24.04~noble";
    static final String BASE = "uidmap\nslirp4netns\npasst\n";

    @TempDir
    Path work;

    private ProvisionFixture host(String dpkg) throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var file = f.root.resolve("var/lib/fake-dpkg");

        Files.createDirectories(file.getParent());
        Files.writeString(file, dpkg);

        return f;
    }

    private static String packagesLine(String out) {
        return out.lines().filter(l -> l.matches("plan packages\\s.*")).findFirst().orElse("<no packages plan line>");
    }

    @Test
    void theActInstallsTheThreeDockerPackagesAtThePinnedVersion() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(f.traceText()).contains("apt-get install -y --allow-downgrades uidmap slirp4netns passt docker-ce=" + PIN + " docker-ce-cli=" + PIN + " docker-ce-rootless-extras=" + PIN + "\n");
        assertThat(r.rc()).as(r.out()).isZero();
    }

    @Test
    void allThreeAtThePinPlansSkip() throws Exception {
        var f = host(BASE + "docker-ce=" + PIN + "\ndocker-ce-cli=" + PIN + "\ndocker-ce-rootless-extras=" + PIN + "\n");

        assertThat(packagesLine(f.dry(ProvisionFixture.SCRIPT).out())).contains("SKIP");
    }

    @Test
    void theSkewedHostPlansDo() throws Exception {
        var f = host(BASE + "docker-ce=5:29.3.1-1~ubuntu.24.04~noble\ndocker-ce-cli=5:29.3.1-1~ubuntu.24.04~noble\ndocker-ce-rootless-extras=" + PIN + "\n");

        assertThat(packagesLine(f.dry(ProvisionFixture.SCRIPT).out())).contains("DO");
    }

    @Test
    void aDockerPackageAbsentPlansDo() throws Exception {
        var f = host(BASE + "docker-ce=" + PIN + "\ndocker-ce-cli=" + PIN + "\n");

        assertThat(packagesLine(f.dry(ProvisionFixture.SCRIPT).out())).contains("DO");
    }

    private ProvisionFixture newerHost() throws Exception {
        var newer = "5:30.0.0-1~ubuntu.24.04~noble";
        var f = host(BASE + "docker-ce=" + newer + "\ndocker-ce-cli=" + newer + "\ndocker-ce-rootless-extras=" + newer + "\n");

        temperUser(f);

        return f;
    }

    /// C-SWITCH-R5 3: a docker NEWER than the pin is a downgrade: DO when nothing runs
    @Test
    void aNewerInstalledVersionPlansDoWhenTheHostIsIdle() throws Exception {
        assertThat(packagesLine(newerHost().dry(ProvisionFixture.SCRIPT).out())).contains("DO");
    }

    @Test
    void aNewerInstalledVersionIsRefusedWhenTheAgentIsActiveNamingBothVersions() throws Exception {
        var f = newerHost();

        Files.writeString(f.work.resolve("agent.active"), "x");

        var line = packagesLine(f.dry(ProvisionFixture.SCRIPT).out());

        assertThat(line).contains("REFUSE").contains("5:30.0.0-1~ubuntu.24.04~noble").contains(PIN);
    }

    @Test
    void aNewerInstalledVersionIsRefusedWhenAJobUnitIsLoaded() throws Exception {
        var f = newerHost();

        Files.writeString(f.work.resolve("jobs.loaded"), "temper-job-1.service loaded active running job\n");

        assertThat(packagesLine(f.dry(ProvisionFixture.SCRIPT).out())).contains("REFUSE");
    }

    @Test
    void anOlderVersionOnABusyHostStillPlansDo() throws Exception {
        var f = host(BASE + "docker-ce=5:29.3.1-1~ubuntu.24.04~noble\ndocker-ce-cli=5:29.3.1-1~ubuntu.24.04~noble\ndocker-ce-rootless-extras=" + PIN + "\n");

        Files.writeString(f.work.resolve("agent.active"), "x");

        assertThat(packagesLine(f.dry(ProvisionFixture.SCRIPT).out())).as("<<only a downgrade is held back by a busy host>>").contains("DO");
    }

    /// C-SWITCH-R6 4: the epoch and the revision are stripped, the numeric upstream tuple compared: the same upstream at another revision is not newer
    @Test
    void theSameUpstreamAtAnotherRevisionOnABusyHostIsNotARefusal() throws Exception {
        var other = "5:29.10.1-9~ubuntu.24.04~noble";
        var f = host(BASE + "docker-ce=" + other + "\ndocker-ce-cli=" + other + "\ndocker-ce-rootless-extras=" + other + "\n");

        temperUser(f);
        Files.writeString(f.work.resolve("agent.active"), "x");

        assertThat(packagesLine(f.dry(ProvisionFixture.SCRIPT).out())).contains("DO");
    }

    @Test
    void anUnparseableInstalledVersionIsRefused() throws Exception {
        var odd = "5:abc-1";
        var f = host(BASE + "docker-ce=" + odd + "\ndocker-ce-cli=" + PIN + "\ndocker-ce-rootless-extras=" + PIN + "\n");

        assertThat(packagesLine(f.dry(ProvisionFixture.SCRIPT).out())).contains("REFUSE").contains(odd).contains(PIN);
    }

    static final String C14 = "5:29.3.1-1~ubuntu.24.04~noble";

    /// c14 verbatim (C-SWITCH-R9): every package installed, docker-ce and -cli at 5:29.3.1, rootless-extras at 5:29.10.1; the fake answers in package-name
    /// order like the real dpkg-query, so passt, slirp4netns and uidmap come AFTER the docker rows
    private ProvisionFixture c14() throws Exception {
        return host("docker-ce=" + C14 + "\ndocker-ce-cli=" + C14 + "\ndocker-ce-rootless-extras=5:29.10.1-1~ubuntu.24.04~noble\npasst=0.0~git20240220.1e6f92b-1\nslirp4netns=1.2.1-1build2\nuidmap=1:4.13+dfsg1-4ubuntu3.2\n");
    }

    @Test
    void c14sExactStateWithARealOrderingToolPlansDoAndNeverTouchesPasstsVersion() throws Exception {
        var out = c14().dry(ProvisionFixture.SCRIPT).out();
        var line = packagesLine(out);

        assertThat(line).contains("DO").doesNotContain("REFUSE").doesNotContain("does not parse").doesNotContain("0.0~git");
        assertThat(out).doesNotContain("0.0~git20240220");
    }

    @Test
    void aQueriedPackageMissingFromTheAnswerWithRcZeroRefuses() throws Exception {
        var f = c14();

        Files.writeString(f.work.resolve("dpkg.drop"), "passt");

        var r = f.dry(ProvisionFixture.SCRIPT);

        assertThat(packagesLine(r.out())).contains("REFUSE").contains("passt");
        assertThat(r.rc()).as(r.out()).isEqualTo(3);
    }

    @Test
    void aRowPrintedTwiceRefuses() throws Exception {
        var f = c14();

        Files.writeString(f.work.resolve("dpkg.dup"), "uidmap");

        var r = f.dry(ProvisionFixture.SCRIPT);

        assertThat(packagesLine(r.out())).contains("REFUSE").contains("uidmap");
        assertThat(r.rc()).as(r.out()).isEqualTo(3);
    }

    @Test
    void aPackageNobodyAskedForRefuses() throws Exception {
        var f = c14();

        Files.writeString(f.root.resolve("var/lib/fake-dpkg"), Files.readString(f.root.resolve("var/lib/fake-dpkg")) + "stranger=1.0\n");
        Files.writeString(f.work.resolve("dpkg.extra"), "stranger");

        var r = f.dry(ProvisionFixture.SCRIPT);

        assertThat(packagesLine(r.out())).contains("REFUSE").contains("stranger");
        assertThat(r.rc()).as(r.out()).isEqualTo(3);
    }

    private ProvisionFixture passtAbsentDocker(String version) throws Exception {
        var f = host("uidmap\nslirp4netns\ndocker-ce=" + version + "\ndocker-ce-cli=" + version + "\ndocker-ce-rootless-extras=" + version + "\n");

        temperUser(f);

        return f;
    }

    /// C-SWITCH-R9 (lead review): dpkg-query exits 1 when ANY queried package is unknown; the downgrade guard must not hang on the rootless packages being there
    @Test
    void aNewerDockerOnABusyHostIsRefusedEvenWhenPasstIsAbsent() throws Exception {
        var f = passtAbsentDocker("5:30.0.0-1~ubuntu.24.04~noble");

        Files.writeString(f.work.resolve("agent.active"), "x");

        assertThat(packagesLine(f.dry(ProvisionFixture.SCRIPT).out())).contains("REFUSE").contains("5:30.0.0-1~ubuntu.24.04~noble").contains(PIN);
    }

    @Test
    void aNewerDockerOnAnIdleHostWithPasstAbsentPlansDo() throws Exception {
        assertThat(packagesLine(passtAbsentDocker("5:30.0.0-1~ubuntu.24.04~noble").dry(ProvisionFixture.SCRIPT).out())).contains("DO");
    }

    @Test
    void anUnparseableDockerWithPasstAbsentIsRefused() throws Exception {
        assertThat(packagesLine(passtAbsentDocker("5:abc-1").dry(ProvisionFixture.SCRIPT).out())).contains("REFUSE").contains("5:abc-1");
    }

    /// an rc 1 answer is ABSENT and root-io drops its stdout (nothing on it is read); the rc 0 answers of the other packages are keyed and refuse a stranger
    @Test
    void anUnqueriedRowRefusesEvenWhenAnotherPackageIsAbsent() throws Exception {
        var f = host(BASE.replace("passt\n", "") + "docker-ce=" + PIN + "\ndocker-ce-cli=" + PIN + "\ndocker-ce-rootless-extras=" + PIN + "\nstranger=1.0\n");

        Files.writeString(f.work.resolve("dpkg.extra"), "stranger");

        assertThat(packagesLine(f.dry(ProvisionFixture.SCRIPT).out())).contains("REFUSE").contains("stranger");
    }

    /// uid temper as the provisioner leaves it (passwd, a locked shadow entry, its record), so the preflight (`absent or ours`) passes and the plan prints
    private static void temperUser(ProvisionFixture f) throws Exception {
        Files.writeString(f.root.resolve("etc/passwd"), Files.readString(f.root.resolve("etc/passwd")) + "temper:x:1001:1001:temper (provisioned):/home/temper:/bin/bash\n");
        Files.writeString(f.root.resolve("etc/shadow"), Files.readString(f.root.resolve("etc/shadow")) + "temper:!:19000:0:99999:7:::\n");

        var dir = Files.createDirectories(f.root.resolve("etc/temper"));

        Files.writeString(dir.resolve("provisioned"), "temper 1001\n");
        java.nio.file.Files.setPosixFilePermissions(dir, java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));
        java.nio.file.Files.setPosixFilePermissions(dir.resolve("provisioned"), java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"));
    }
}
