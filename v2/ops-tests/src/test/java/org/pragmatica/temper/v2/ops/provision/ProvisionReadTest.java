package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// S4 (fixlist-bb5-r1): every host read has three answers, present, absent and unreadable, and only "absent" may lead to an act. A read that
/// fails, or returns something malformed, is REFUSE (rc 3, nothing written), never "absent" and never an exit 4 after the plan began.
/// [guess: rc 3 for an unreadable read; the list says REFUSE, and 3 is the documented "nothing written".]
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class ProvisionReadTest {
    @TempDir
    Path work;

    @ParameterizedTest(name = "getent passwd {0} returns a line with no fields")
    @ValueSource(strings = {"temper", "tpc"})
    void aMalformedPasswdReadIsNotAnAbsence(String name) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flagWith("getent.garble", name);
        assertRefusedUntouched(f, "malformed " + name);
    }

    @ParameterizedTest(name = "getent passwd {0} fails with rc 3")
    @ValueSource(strings = {"temper", "tpc"})
    void anUnreadablePasswdBackendIsARefusalNotAFailureAfterThePlanBegan(String name) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flagWith("getent.fail", name);
        assertRefusedUntouched(f, "unreachable " + name);
    }

    @Test
    void aDpkgQueryThatCannotReadItsDatabaseIsNotAnAbsenceOfPackages() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("dpkg.broken");
        assertRefusedUntouched(f, "dpkg-query rc 2");
    }

    @Test
    void aSecondRunReadsTheInstalledPackagesWithTheFormatDpkgReallyPrints() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH S4 first run>>").isZero();

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.out()).as("<<S4 packages are SKIP on a rerun (the =ii read)>>").containsPattern("plan packages\\s+SKIP");
        assertThat(f.traceText().lines().filter(l -> l.startsWith("apt-get install -y --allow-downgrades")).count()).as("<<S4 the packages apt-get ran once>>").isEqualTo(1);
        assertThat(f.traceText().lines().filter(l -> l.equals("apt-get install -y git")).count()).as("<<#330 the git apt-get ran once: a rerun reads git as installed>>").isEqualTo(1);
    }

    @Test
    void aLedgerThatExistsAndIsEmptyIsNotAnAbsentLedger() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.plant("etc/temper/ledger", "");
        assertRefusedUntouched(f, "empty ledger");
    }

    static Stream<String> unreadable() {
        return Stream.of("etc/cron.allow", "etc/at.allow", "etc/sudoers.d/temper-gate", "usr/local/lib/temper-v2/gate/lib/drift-read", "etc/temper/ledger", "etc/temper/terms",
                         "etc/temper/admins", "etc/temper/host-gates.rows", "etc/ssh/authorized_keys/temper", "etc/ssh/sshd_config.d/90-temper-login.conf", "etc/ssh/sshd_config");
    }

    @ParameterizedTest(name = "{0} cannot be read")
    @MethodSource("unreadable")
    void aHostFileThatCannotBeReadIsARefusal(String relative) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        try {
            f.unreadable(relative);
            assertRefusedUntouched(f, "unreadable " + relative);
        } finally {
            f.relax();
        }
    }

    @Test
    void theCrontabSpoolThatCannotBeListedIsARefusal() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        try {
            Files.createDirectories(f.root.resolve("var/spool/cron/crontabs"));
            f.chmod("var/spool/cron/crontabs", "---------");
            Assumptions.assumeFalse(Files.isReadable(f.root.resolve("var/spool/cron/crontabs")), "root reads a mode-000 directory");
            assertRefusedUntouched(f, "unlistable crontabs");
        } finally {
            f.relax();
        }
    }

    private static void assertRefusedUntouched(ProvisionFixture f, String input) throws Exception {
        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<S4 %s rc>> %s", input, r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<S4 %s root unchanged>>", input).isEqualTo(before);
        assertThat(f.traceText()).as("<<S4 %s no tool called>>", input).isEmpty();
    }
}
