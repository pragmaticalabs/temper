package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// The provisioner's half of the password-free update (owner ruling 2026-12-13): the sudoers drop-in that lets the owner run exactly one root entrypoint with one
/// argument, and the install-time check of that entrypoint's chain (enforcer ENTRY, install side; the entrypoint repeats it at every start).
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class ProvisionUpdateSudoersTest {
    static final String ENTRY = "/usr/local/lib/temper-v2/install/temper-update";
    static final String DROP_IN = "etc/sudoers.d/temper-update";

    @TempDir
    Path work;

    @Test
    void theDropInGrantsTheOwnerExactlyTheEntrypointWithOneFortyHexArgumentAndResetsTheEnvironment() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<RUN-CRASH update drop-in>> %s", r.out()).isZero();
        assertThat(Files.readString(f.root.resolve(DROP_IN))).as("<<the drop-in text>>")
            .isEqualTo("Defaults!" + ENTRY + " env_reset, !setenv, secure_path=\"/usr/sbin:/usr/bin:/sbin:/bin\"\n" + "owner ALL=(root) NOPASSWD: " + ENTRY + " ^[0-9a-f]{40}$\n");
        assertThat(Files.getPosixFilePermissions(f.root.resolve(DROP_IN))).as("<<the drop-in mode>>").isEqualTo(PosixFilePermissions.fromString("r--r-----"));
        assertThat(f.traceText()).as("<<the drop-in's check copy is validated before the final file exists, the whole configuration after>>")
            .contains("visudo copy final-present " + f.root.resolve("run/temper-provision/temper-update"));
    }

    @Test
    void aCheckCopyThatVisudoRejectsLeavesNoDropIn() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("visudo.rejectupdate");

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<rejected update copy rc>> %s", r.out()).isEqualTo(4);
        assertThat(f.root.resolve(DROP_IN)).as("<<a rejected copy leaves no final drop-in>>").doesNotExist();
    }

    @Test
    void aWholeConfigurationCheckThatFailsAfterTheDropInIsAFailureNamingIt() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("visudo.rejectwholeupdate");

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<update whole fails rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<update whole fails names the file>>").contains("/etc/sudoers.d/temper-update");
    }

    @Test
    void aForeignDropInIsRefusedAndNothingIsWritten() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.plant(DROP_IN, "owner ALL=(ALL) NOPASSWD: ALL\n");

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<foreign update drop-in rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<foreign update drop-in plan>>").containsPattern("plan sudoers-update\\s+REFUSE");
        assertThat(f.snapshot()).as("<<foreign update drop-in: nothing written>>").isEqualTo(before);
    }

    @Test
    void anOwnerLoginThatIsNotAnIdTokenIsRefusedBeforeAnyWrite() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.ownerLoginUser("root");

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<root as owner rc>> %s", r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<root as owner: nothing written>>").isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"usr/local/lib/temper-v2/install/temper-update:rwxrwxr-x", "usr/local/lib/temper-v2/install/temper-update:rwxr-xrwx", "usr/local/lib/temper-v2/install:rwxrwxr-x",
                            "usr/local/lib/temper-v2/install:rwxr-xrwx", "usr/local/lib/temper-v2:rwxrwxr-x", "usr/local/lib:rwxr-xrwx", "usr/local/lib/temper-v2/install/temper-update:rw-r--r--"})
    void anEntrypointOrADirectoryAboveItThatIsGroupOtherWritableOrNotExecutableIsRefusedOnARerun(String broken) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("the first run").isZero();
        f.chmod(broken.split(":")[0], broken.split(":")[1]);

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<%s rc>> %s", broken, r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<%s: the entrypoint check itself refuses>>", broken).containsPattern("plan sudoers-update\\s+REFUSE");
        assertThat(f.snapshot()).as("<<%s: nothing written>>", broken).isEqualTo(before);
    }

    @Test
    void anEntrypointThatIsALinkIsRefusedOnARerun() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("the first run").isZero();
        f.moveAndLink("usr/local/lib/temper-v2/install");

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<linked install dir rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<a linked install directory: the entrypoint check itself refuses>>").containsPattern("plan sudoers-update\\s+REFUSE");
    }

    @Test
    void aSecondRunSkipsTheStep() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("the first run").isZero();

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.out()).as("<<update drop-in second run>>").containsPattern("plan sudoers-update\\s+SKIP");
    }
}
