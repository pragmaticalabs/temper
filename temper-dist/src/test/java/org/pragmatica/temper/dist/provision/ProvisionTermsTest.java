package org.pragmatica.temper.dist.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// C-B5-LEDGER-VALUES-R: the provisioner's per-host terms file (`--host`, read from the commit at `--tip`), the readback check, the ledger values,
/// and the invariant that a ledger line is appended iff the act changed a host byte. One behaviour per test.
class ProvisionTermsTest {
    @TempDir
    Path work;

    private static Path ledger(ProvisionFixture f) {
        return f.root.resolve("etc/temper/ledger");
    }

    private static List<String> provisionLines(ProvisionFixture f) throws Exception {
        return Files.readAllLines(ledger(f)).stream().filter(l -> l.split(" ")[1].equals("provision")).toList();
    }

    private static String newTipWith(ProvisionFixture f, String relative, String content) throws Exception {
        Files.writeString(f.src.resolve(relative), content);
        f.srcGit("add", ".");
        f.srcGit("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "next");

        return f.tip();
    }

    // ---- --host: required, an id token --------------------------------------------------------------------------------------

    @Test
    void anAbsentHostIsAUsageError() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var r = f.raw(ProvisionFixture.SCRIPT, "--src", f.src.toString(), "--q0", ProvisionFixture.Q0, "--digest", ProvisionFixture.DIGEST, "--login-key", ProvisionFixture.KEY_ARG,
                      "--tip", f.tip(), "--root", f.root.toString(), "--tools", f.tools.toString());

        assertThat(r.rc()).as("<<R host absent>> %s", r.out()).isEqualTo(2);
        assertThat(r.out()).as("<<R host absent names --host>>").contains("--host");
    }

    @ParameterizedTest(name = "--host {0}")
    @ValueSource(strings = {"-x", ".hidden", "a/b", "a b", "../x", "x\ny"})
    void aHostThatIsNotAnIdTokenIsAUsageErrorAndNothingIsWritten(String host) throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var before = f.snapshot();
        var r = f.provisionAs(ProvisionFixture.SCRIPT, host, f.tip(), "--live");

        assertThat(r.rc()).as("<<R host %s>> %s", host, r.out()).isEqualTo(2);
        assertThat(f.snapshot()).as("<<R host %s root unchanged>>", host).isEqualTo(before);
        assertThat(f.traceText()).as("<<R host %s no tool called>>", host).isEmpty();
    }

    // ---- the terms file: the commit's blob at --tip --------------------------------------------------------------------------

    @Test
    void aHostWithNoTermsFileAtTheTipIsRefusedNamedAndNothingIsWritten() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var before = f.snapshot();
        var r = f.provisionAs(ProvisionFixture.SCRIPT, "no-such-host", f.tip(), "--live");

        assertThat(r.rc()).as("<<R terms absent rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<R terms absent is named>>").contains("terms-absent").contains("no-such-host");
        assertThat(f.snapshot()).as("<<R terms absent root unchanged>>").isEqualTo(before);
        assertThat(f.traceText()).as("<<R terms absent no tool called>>").isEmpty();
    }

    @Test
    void theTermsFileInstalledIsTheCommittedBlobAtTheTipNotTheWorkingTree() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        Files.writeString(f.src.resolve("ops/v2/provision/terms/" + ProvisionFixture.HOST + ".toml"), "# working tree edit, never committed\n");

        var r = f.live(ProvisionFixture.SCRIPT);
        var terms = f.root.resolve("etc/temper/terms");

        assertThat(r.rc()).as("<<RUN-CRASH R terms blob>> %s", r.out()).isZero();
        assertThat(Files.readString(terms)).as("<<R terms are the blob at the tip>>").isEqualTo(ProvisionFixture.TERMS);
        assertThat(Files.getPosixFilePermissions(terms)).as("<<R terms mode 0644>>").isEqualTo(PosixFilePermissions.fromString("rw-r--r--"));
    }

    @Test
    void aTermsFileThatReadsBackDifferentFromTheBlobIsAFailureAndNoLedgerLineIsAppended() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.tamperTermsAfterWrite();

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<R readback mismatch rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<R readback mismatch names the terms file>>").contains("/etc/temper/terms");
        assertThat(Files.exists(ledger(f))).as("<<R readback mismatch appends no ledger line>>").isFalse();
    }

    // ---- the ledger line: values and the append-iff-changed invariant ---------------------------------------------------------

    @Test
    void aRerunWhoseEveryStepIsSkippedAppendsNoLedgerLine() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH R skip first>>").isZero();

        var before = Files.readString(ledger(f));
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<R skip rerun rc>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<R skip rerun ledger step>>").containsPattern("plan ledger\\s+SKIP");
        assertThat(Files.readString(ledger(f))).as("<<R skip rerun ledger unchanged>>").isEqualTo(before);
    }

    /// [guess: "rerun with one terms byte changed" is read as the INSTALLED terms file differing by one byte from the blob at the same tip. A new tip that
    /// changes the terms blob also changes the committed ops/v2 tree, which the gate-files step refuses as foreign on a rerun (not this lane's scope).]
    @Test
    void aRerunWithOneInstalledTermsByteChangedRestoresTheBlobAndAppendsOneLine() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH R terms byte first>>").isZero();

        var before = Files.readAllLines(ledger(f));
        var terms = f.root.resolve("etc/temper/terms");

        Files.writeString(terms, ProvisionFixture.TERMS.replace("schema = 1", "schema = 2"));

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<R terms byte rc>> %s", r.out()).isZero();
        assertThat(Files.readString(terms)).as("<<R terms byte restored to the blob>>").isEqualTo(ProvisionFixture.TERMS);

        var after = Files.readAllLines(ledger(f));

        assertThat(after).as("<<R terms byte one line appended>>").hasSize(before.size() + 1);
        assertThat(after.subList(0, before.size())).as("<<R terms byte earlier lines untouched>>").isEqualTo(before);

        var fields = after.get(after.size() - 1).split(" ");

        assertThat(fields[1]).as("<<R terms byte act>>").isEqualTo("provision");
        assertThat(fields[3]).as("<<R terms byte md5 terms>>").isEqualTo(ProvisionScenarios.md5(ProvisionFixture.TERMS));
    }

    @Test
    void aRerunAtANewTipThatChangesNoHostByteAppendsNoLedgerLine() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH R no byte first>>").isZero();

        var before = Files.readString(ledger(f));
        var rootBefore = f.snapshot();
        var tip = newTipWith(f, "README-outside-ops", "not installed\n");
        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, tip, "--live");

        assertThat(r.rc()).as("<<R no byte rc>> %s", r.out()).isZero();
        assertThat(Files.readString(ledger(f))).as("<<R no byte ledger unchanged>>").isEqualTo(before);
        assertThat(f.snapshot()).as("<<R no byte root unchanged>>").isEqualTo(rootBefore);
        assertThat(provisionLines(f)).as("<<R no byte one provision line>>").hasSize(1);
    }

    @Test
    void aRerunThatHealsAMissingInstalledFileAppendsOneLine() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH R heal first>>").isZero();
        Files.delete(f.root.resolve("usr/local/lib/temper-v2/gate/lib/drift-read"));

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<R heal rc>> %s", r.out()).isZero();
        assertThat(provisionLines(f)).as("<<R heal appends one provision line>>").hasSize(2);
    }

    // ---- the register row --------------------------------------------------------------------------------------------------

    @Test
    void theRequiredHostRegisterHoldsTheTermsRowOwnedByTemper() throws Exception {
        var register = Path.of("..", "ops", "v2", "gate", "rows", "required-host.tsv").toAbsolutePath().normalize();

        assertThat(Files.readAllLines(register)).as("<<R required-host terms row>>")
                                                 .contains("terms ops/v2/provision/terms/<host>.toml\ttemper\tprovisioner REFUSE terms-absent");
    }
}
