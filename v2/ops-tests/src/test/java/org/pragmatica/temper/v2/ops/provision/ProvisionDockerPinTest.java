package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// C-SWITCH-R4 (a): the provisioner's packages step pins docker-ce, docker-ce-cli and docker-ce-rootless-extras at ONE version (5:29.10.1-1~ubuntu.24.04~noble).
/// Plan says SKIP only when all three are at it; every other state is DO.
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
