package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.pragmatica.temper.v2.ops.TarFixture;
import org.pragmatica.temper.v2.ops.TarFixture.E;

import static org.assertj.core.api.Assertions.assertThat;

/// #330: every external command the job calls is installed by the provisioner, pinned, at the toolchain paths. The `toolchain` step fetches the two vendor tarballs of
/// `ops/v2/provision/toolchain` (sha-checked by root-io) into root-owned `/usr/local/lib/temper-tools/<name>`, installs git by package name (its version is in the plan line, not pinned),
/// and ends with a postcondition: each command resolves there, or the run FAILs naming it.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class ProvisionToolchainTest {
    @TempDir
    Path work;

    private static String line(String out) {
        return out.lines().filter(l -> l.matches("plan toolchain\\s.*")).findFirst().orElse("<no toolchain plan line>");
    }

    @Test
    void aFreshLiveRunInstallsBothToolsAndGitAndTheCommandsResolve() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var r = f.live(ProvisionFixture.SCRIPT);
        var tools = f.root.resolve("usr/local/lib/temper-tools");

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(Files.isExecutable(tools.resolve(ProvisionFixture.MAVEN + "/bin/mvn"))).isTrue();
        assertThat(Files.isExecutable(tools.resolve(ProvisionFixture.JDK + "/bin/java"))).isTrue();
        assertThat(Files.readSymbolicLink(tools.resolve(ProvisionFixture.MAVEN + "/lib/b.jar"))).hasToString("a.jar");
        assertThat(f.traceText()).contains("apt-get install -y git\n");
        assertThat(f.traceText()).contains("curl https://example.invalid/" + ProvisionFixture.MAVEN + "-bin.tar.gz\n");
    }

    @Test
    void theSecondRunPlansSkipAndRecordsTheGitVersion() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).isZero();
        f.plant("var/lib/fake-dpkg", Files.readString(f.root.resolve("var/lib/fake-dpkg")).replace("\ngit\n", "\ngit=1:2.43.0-1ubuntu7\n"));

        var again = f.dry(ProvisionFixture.SCRIPT).out();

        assertThat(line(again)).contains("SKIP").contains("mvn (" + ProvisionFixture.MAVEN + ")").contains("git 1:2.43.0-1ubuntu7");
    }

    @Test
    void aDirectoryThatHoldsNoCommandIsAForeignStateAndRefusedNamingIt() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        Files.createDirectories(f.root.resolve("usr/local/lib/temper-tools/" + ProvisionFixture.MAVEN + "/lib"));

        var out = f.dry(ProvisionFixture.SCRIPT).out();

        assertThat(line(out)).contains("REFUSE").contains(ProvisionFixture.MAVEN + "/bin/mvn");
    }

    @Test
    void aDeadNetworkFailsTheRunNamingTheDownloadAndLeavesNoToolDirectory() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        Files.writeString(f.work.resolve("curl.fail"), "");

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as(r.out()).isEqualTo(4);
        assertThat(r.out()).contains("FAILED: curl https://example.invalid/");
        try (var list = Files.list(f.root.resolve("usr/local/lib/temper-tools"))) {
            assertThat(list.toList()).isEmpty();
        }
    }

    @Test
    void aValidTarballWhoseDigestIsNotTheDefinitionsIsRefusedByRootIoAndNothingIsInstalled() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        // a perfectly readable tarball, laid out like the real one: only its digest differs from the definition's
        var other = TarFixture.tarGz(E.exec(ProvisionFixture.JDK + "/bin/java", ProvisionFixture.Kit.JAVA), E.file(ProvisionFixture.JDK + "/legal/other", "O"));

        Files.write(f.work.resolve("tarballs/" + ProvisionFixture.JDK + ".tar.gz"), other);

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as(r.out()).isEqualTo(4);
        assertThat(r.out()).contains("install-tarball " + ProvisionFixture.JDK).contains("the sha256 of the archive is");
        assertThat(Files.exists(f.root.resolve("usr/local/lib/temper-tools/" + ProvisionFixture.JDK))).isFalse();
    }

    @Test
    void aMavenTarballWithoutBinMvnReachesThePostconditionAndFailsNamingTheDirectory() throws Exception {
        var f = ProvisionScenarios.fresh(work, ProvisionFixture.Kit.OK.withoutMvnBin());

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as(r.out()).isEqualTo(4);
        assertThat(r.out()).contains("toolchain postcondition").contains(ProvisionFixture.MAVEN + " exists and holds no ");
    }

    @Test
    void aMavenThatReportsAnotherVersionThanTheDefinitionsFailsThePostcondition() throws Exception {
        var f = ProvisionScenarios.fresh(work, ProvisionFixture.Kit.OK.withMvn("#!/bin/sh\necho 'Apache Maven 3.8.7 (fixture)'\n"));

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as(r.out()).isEqualTo(4);
        assertThat(r.out()).contains("toolchain postcondition").contains("mvn -v").contains("3.8.7").contains("9.9.9");
    }

    @Test
    void aJavaThatReportsAnotherVersionThanTheDefinitionsFailsThePostcondition() throws Exception {
        var f = ProvisionScenarios.fresh(work, ProvisionFixture.Kit.OK.withJava("#!/bin/sh\necho 'openjdk version \"21.0.1\"' >&2\n"));

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as(r.out()).isEqualTo(4);
        assertThat(r.out()).contains("toolchain postcondition").contains("java -version").contains("21.0.1").contains("25.9.9");
    }

    @Test
    void aMavenThatDoesNotRunFailsThePostcondition() throws Exception {
        var f = ProvisionScenarios.fresh(work, ProvisionFixture.Kit.OK.withMvn("#!/bin/sh\nexit 3\n"));

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as(r.out()).isEqualTo(4);
        assertThat(r.out()).contains("toolchain postcondition").contains("mvn -v");
    }

    @Test
    void anEssentialCommandThatDoesNotResolveFailsThePostconditionNamingItAndInstallsNothing() throws Exception {
        var f = ProvisionScenarios.fresh(work, ProvisionFixture.Kit.OK.withEssential("sed no-such-essential-command"));

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as(r.out()).isEqualTo(4);
        assertThat(r.out()).contains("toolchain postcondition").contains("no-such-essential-command");
        assertThat(f.traceText()).doesNotContain("apt-get install -y sed").doesNotContain("no-such-essential-command");
    }

    @Test
    void theRunRecordsGitsVersionWithoutComparingIt() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out()).contains("toolchain git: git version");
    }
}
