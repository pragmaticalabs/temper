package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;


/// The scenarios of C-B5-LEDGER-VALUES-R, shared by [ProvisionTermsTest] (the real script) and [ProvisionMutantTest] (a mutant of it).
final class ProvisionTermsScenarios {
    private ProvisionTermsScenarios() {}

    private static Path ledger(ProvisionFixture f) {
        return f.root.resolve("etc/temper/ledger");
    }

    private static List<String> provisionLines(ProvisionFixture f) throws Exception {
        if (!Files.exists(ledger(f))) {
            return List.of();
        }

        return Files.readAllLines(ledger(f)).stream().filter(l -> l.split(" ")[1].equals("provision")).toList();
    }

    private static String newTipWith(ProvisionFixture f, String relative, String content) throws Exception {
        Files.writeString(f.src.resolve(relative), content);
        f.srcGit("add", ".");
        f.srcGit("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "next");

        return f.tip();
    }

    static void anAbsentHostIsAUsageError(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var r = f.raw(script, "--src", f.src.toString(), "--login-key", ProvisionFixture.KEY_ARG,
                      "--tip", f.tip(), "--root", f.root.toString(), "--tools", f.tools.toString());

        assertThat(r.rc()).as("<<R host absent>> %s", r.out()).isEqualTo(2);
        assertThat(r.out()).as("<<R host absent names --host>>").contains("--host");
    }

    static void aHostThatIsNotAnIdTokenIsAUsageErrorAndNothingIsWritten(Path script, Path work, String host) throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var before = f.snapshot();
        var r = f.provisionAs(script, host, f.tip(), "--live");

        assertThat(r.rc()).as("<<R host %s>> %s", host, r.out()).isEqualTo(2);
        assertThat(f.snapshot()).as("<<R host %s root unchanged>>", host).isEqualTo(before);
        assertThat(f.traceText()).as("<<R host %s no tool called>>", host).isEmpty();
    }

    static void aHostWithNoTermsFileAtTheTipIsRefusedNamedAndNothingIsWritten(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var before = f.snapshot();
        var r = f.provisionAs(script, "no-such-host", f.tip(), "--live");

        // the writes-nothing property first (C-V247-R1 3): a mutant that lets an absent terms file through writes the host, and that is what must fire
        assertThat(f.snapshot()).as("<<R terms absent root unchanged>>").isEqualTo(before);
        assertThat(f.traceText()).as("<<R terms absent no tool called>>").isEmpty();
        assertThat(r.rc()).as("<<R terms absent rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<R terms absent is named>>").contains("terms-absent").contains("no-such-host");
    }

    static void theTermsFileInstalledIsTheCommittedBlobAtTheTipNotTheWorkingTree(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        // #307 F2: a fresh run's LIB move gates --src as a clean checkout, so the working-tree edit comes after it, on a run at the same tip (no LIB move)
        assertThat(f.live(script).rc()).as("<<R terms blob rc>>").isZero();  // the claim's own rc: the first run installs the blob and succeeds
        Files.writeString(f.src.resolve("ops/v2/provision/terms/" + ProvisionFixture.HOST + ".toml"), "# working tree edit, never committed\n");
        Files.delete(f.root.resolve("etc/temper/terms"));

        var r = f.live(script);
        var terms = f.root.resolve("etc/temper/terms");

        assertThat(r.rc()).as("<<R terms blob rc>> %s", r.out()).isZero();
        assertThat(Files.readString(terms)).as("<<R terms are the blob at the tip>>").isEqualTo(ProvisionFixture.TERMS);
        assertThat(Files.getPosixFilePermissions(terms)).as("<<R terms mode 0644>>").isEqualTo(PosixFilePermissions.fromString("rw-r--r--"));
    }

    static void aTermsFileThatReadsBackDifferentFromTheBlobIsAFailureAndNoLedgerLineIsAppended(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.tamperTermsAfterWrite();

        var r = f.live(script);

        assertThat(r.rc()).as("<<R readback mismatch rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<R readback mismatch names the terms file>>").contains("terms-not-repo: /etc/temper/terms");
        assertThat(provisionLines(f)).as("<<R readback mismatch appends no ledger line>>").hasSize(1);  // the bootstrap's LIB line only (#307 pick (a))
    }

    static void aRerunWhoseEveryStepIsSkippedAppendsNoLedgerLine(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH R skip first>>").isZero();

        var before = Files.readString(ledger(f));
        var r = f.live(script);

        assertThat(r.rc()).as("<<R skip rerun rc>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<R skip rerun ledger step>>").containsPattern("plan ledger\\s+SKIP");
        assertThat(Files.readString(ledger(f))).as("<<R skip rerun ledger unchanged>>").isEqualTo(before);
    }

    static void aRerunWithOneInstalledTermsByteChangedRestoresTheBlobAndAppendsOneLine(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH R terms byte first>>").isZero();

        var before = Files.readAllLines(ledger(f));
        var terms = f.root.resolve("etc/temper/terms");

        Files.writeString(terms, ProvisionFixture.TERMS.replace("schema = 1", "schema = 2"));

        var r = f.live(script);

        assertThat(r.rc()).as("<<R terms byte rc>> %s", r.out()).isZero();
        assertThat(Files.readString(terms)).as("<<R terms byte restored to the blob>>").isEqualTo(ProvisionFixture.TERMS);

        var after = Files.readAllLines(ledger(f));

        assertThat(after).as("<<R terms byte one line appended>>").hasSize(before.size() + 1);
        assertThat(after.subList(0, before.size())).as("<<R terms byte earlier lines untouched>>").isEqualTo(before);

        var fields = after.get(after.size() - 1).split(" ");

        assertThat(fields[1]).as("<<R terms byte act>>").isEqualTo("provision");
        assertThat(fields[3]).as("<<R terms byte md5 terms>>").isEqualTo(ProvisionScenarios.md5(ProvisionFixture.TERMS));
    }

    /// v310 (tip identity): a new tip is a LIB move even when nothing under LIB would change: it passes the gate, LIB is exchanged and the move's own line records the
    /// tip; the ledger step then appends nothing more. (Before v310 this run appended no line: the decision was keyed on bytes, not on the tip.)
    static void aNewTipThatChangesNoInstalledByteIsStillAMoveWithOneLedgerLine(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH R new tip first>>").isZero();

        var tip = newTipWith(f, "README-outside-ops", "not installed\n");
        var r = f.provisionWithTip(script, tip, "--live");

        assertThat(r.rc()).as("<<R new tip rc>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<R new tip: gate-files is the move, the ledger step SKIPs>>").containsPattern("plan gate-files\\s+DO\\s+move LIB")
                           .containsPattern("plan ledger\\s+SKIP");
        assertThat(provisionLines(f)).as("<<R new tip: one more provision line>>").hasSize(3);  // a fresh run leaves two (#307 pick (a))
        assertThat(provisionLines(f).getLast()).as("<<R new tip: the line names the new tip>>").endsWith(" " + tip);
    }

    /// v310: LIB at the ledgered tip must be that tip's tree exactly. A missing file is drift, a REFUSE: LIB is never healed in place.
    static void aMissingInstalledLibFileAtTheLedgeredTipIsDriftAndRefused(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH R drift first>>").isZero();
        Files.delete(f.root.resolve("usr/local/lib/temper-v2/lib/stage-key"));

        var before = f.snapshot();
        var r = f.live(script);

        assertThat(r.rc()).as("<<R drift rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<R drift: gate-files names it>>").containsPattern("plan gate-files\\s+REFUSE\\s+LIB has drifted");
        assertThat(f.snapshot()).as("<<R drift: root unchanged>>").isEqualTo(before);
        assertThat(provisionLines(f)).as("<<R drift: no provision line>>").hasSize(2);  // the fresh run's two (#307 pick (a))
    }

    static void theRequiredHostRegisterHoldsTheTermsRowOwnedByTemper(Path script, Path work) throws Exception {
        var register = Path.of("..", "..", "ops", "v2", "gate", "rows", "required-host.tsv").toAbsolutePath().normalize();

        assertThat(Files.readAllLines(register)).as("<<R required-host terms row>>")
                                                 .contains("terms ops/v2/provision/terms/<host>.toml\ttemper\tprovisioner REFUSE terms-absent");
    }

    /// C-V247-R1 5: the provisioner refuses a commit without seed-host and runs it last, so the rehearsal waits for S2's script.
    static void theRequiredHostRegisterHoldsTheSeedHostRowOwnedByS2(Path script, Path work) throws Exception {
        var register = Path.of("..", "..", "ops", "v2", "gate", "rows", "required-host.tsv").toAbsolutePath().normalize();

        assertThat(Files.readAllLines(register)).as("<<R required-host seed-host row>>")
                                                 .anyMatch(l -> l.startsWith("seed-host ops/v2/provision/seed-host\tS2\tprovisioner REFUSE"));
    }

    static void aTipThatIsNotFortyLowercaseHexIsAUsageErrorAndNothingIsWritten(Path script, Path work, String tip) throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var before = f.snapshot();
        var r = f.provisionWithTip(script, tip, "--live");

        assertThat(r.rc()).as("<<GAPS3 tip %s>> %s", tip, r.out()).isEqualTo(2);
        assertThat(f.snapshot()).as("<<GAPS3 tip %s root unchanged>>", tip).isEqualTo(before);
        assertThat(f.traceText()).as("<<GAPS3 tip %s no tool called>>", tip).isEmpty();
    }

    /// Every regular file under etc/ssh with its bytes and mode: a failed login-key step must leave this identical (C-V247-R1 item 2).
    private static java.util.Map<String, String> sshFiles(ProvisionFixture f) throws Exception {
        var m = new java.util.TreeMap<String, String>();

        for (var e : f.snapshot().entrySet()) {
            if (e.getKey().startsWith("etc/ssh") && e.getValue().startsWith("file ")) {
                m.put(e.getKey(), e.getValue());
            }
        }

        return m;
    }

    private static void aFailedSshdCheckLeavesEverySshdFileAsItWas(ProvisionFixture f, Path script, String label) throws Exception {
        var before = sshFiles(f);
        var r = f.live(script);

        assertThat(r.rc()).as("<<%s rc>> %s", label, r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<%s names the drop-in>>", label).contains("90-temper-login.conf");
        assertThat(sshFiles(f)).as("<<%s every sshd file is byte-identical>>", label).isEqualTo(before);
        assertThat(Files.exists(f.root.resolve("etc/ssh/sshd_config.d/90-temper-login.conf"))).as("<<%s drop-in absent>>", label).isFalse();
        assertThat(Files.exists(f.root.resolve("etc/ssh/authorized_keys/temper"))).as("<<%s no key file>>", label).isFalse();
        assertThat(f.traceText()).as("<<%s no reload>>", label).doesNotContain("systemctl reload ssh");
    }

    static void aFailedSshdCheckIsAFailureNamingTheDropInAndNoReloadHappens(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("sshd.reject");
        aFailedSshdCheckLeavesEverySshdFileAsItWas(f, script, "sshd -t fails");
    }

    static void aDropInThatDoesNotSelectTheRootOwnedKeyFileIsAFailureAndNoReloadHappens(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("sshd.nomatch");
        aFailedSshdCheckLeavesEverySshdFileAsItWas(f, script, "sshd -T selects no key");
    }

    /// C-V275-R1 B1: an earlier `Match all` block that overrides ANY of the effective values the tunnel's refusals rest on is refused, the drop-in taken out again.
    static void anEarlierMatchThatOverridesAnEffectiveValueIsAFailureAndIsRestored(Path script, Path work, String key, String value) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        Files.writeString(work.resolve("sshd.override"), key + " " + value + "\n");
        aFailedSshdCheckLeavesEverySshdFileAsItWas(f, script, "an earlier Match sets " + key + " " + value);
    }

    static void aDropInThatChangesRootsSettingsIsAFailureAndIsRestored(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        Files.writeString(work.resolve("sshd.leak"), "root");
        aFailedSshdCheckLeavesEverySshdFileAsItWas(f, script, "root's settings change");
    }

    /// A failed check whose drop-in cannot be taken back out is a Failure that SAYS so (the drop-in stays, the report names it): never the check's message alone.
    static void aDropInThatCannotBeRemovedAgainIsAFailureThatSaysSo(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("sshd.stick");
        Files.writeString(work.resolve("sshd.leak"), "root");

        var r = f.live(script);

        assertThat(r.rc()).as("<<remove failure rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<remove failure is named>>").contains("could NOT be removed again");
        assertThat(Files.exists(f.root.resolve("etc/ssh/sshd_config.d/90-temper-login.conf"))).as("<<remove failure drop-in still there>>").isTrue();
        assertThat(Files.exists(f.root.resolve("etc/ssh/authorized_keys/temper"))).as("<<remove failure no key file>>").isFalse();
    }

    static void aDropInThatChangesTheOwnersLoginUsersSettingsIsAFailureAndIsRestored(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.ownerLoginUser("owner");
        Files.writeString(work.resolve("sshd.leak"), "owner");
        aFailedSshdCheckLeavesEverySshdFileAsItWas(f, script, "the owner's settings change");
    }

    private static void aMissingOwnerIsRefusedBeforeAnyWrite(ProvisionFixture f, Path script, String label) throws Exception {
        var before = f.snapshot();
        var r = f.live(script);

        assertThat(f.snapshot()).as("<<%s root unchanged>>", label).isEqualTo(before);
        assertThat(f.traceText()).as("<<%s no tool called>>", label).isEmpty();
        assertThat(r.rc()).as("<<%s rc>> %s", label, r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<%s names SUDO_USER>>", label).contains("SUDO_USER");
    }

    static void anAbsentSudoUserIsRefusedBeforeAnyWrite(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.ownerLoginUser(null);
        aMissingOwnerIsRefusedBeforeAnyWrite(f, script, "SUDO_USER absent");
    }

    static void aSudoUserThatIsTemperIsRefusedBeforeAnyWrite(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.ownerLoginUser("temper");
        aMissingOwnerIsRefusedBeforeAnyWrite(f, script, "SUDO_USER temper");
    }

    static void aSudoUserThatIsRootIsRefusedBeforeAnyWrite(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.ownerLoginUser("root");
        aMissingOwnerIsRefusedBeforeAnyWrite(f, script, "SUDO_USER root");
    }

    private static String lastProvisionField(ProvisionFixture f, int index) throws Exception {
        var lines = provisionLines(f);

        return lines.get(lines.size() - 1).split(" ")[index];
    }

    /// One step's host byte changes and no other: the rerun restores it and appends exactly one line (was the user-<T>.slice drop-in, deleted by C-SH-PLAN 6).
    static void aOneStepChangeAppendsOneLine(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH R one step first>>").isZero();

        var key = f.root.resolve("etc/ssh/authorized_keys/temper");

        Files.delete(key);

        var r = f.live(script);

        assertThat(r.rc()).as("<<R one step rc>> %s", r.out()).isZero();
        assertThat(Files.exists(key)).as("<<R one step byte restored>>").isTrue();
        assertThat(provisionLines(f)).as("<<R one step change appends one line>>").hasSize(3);  // a fresh run leaves two (#307 pick (a))
    }

    /// A stop after seed-host and before the ledger append leaves no provision line (a fresh host): the rerun must append it, not refuse for ever.
    /// [guess] a stop AFTER a terms restore on a host that already has its line appends nothing on the rerun: the installed bytes equal the last line's, so
    /// the line already describes them (the invariant); the ruling's wording "the rerun appends" is read as this fresh-host case. Settle: CTO.
    static void aStopBetweenTheEtcWriteAndTheLedgerAppendIsHealedByTheRerun(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.failLedgerAppendWhileFlagged();
        f.flagWith("ledger.fail", "1");  // the bootstrap's LIB line (gate-files, CTO pick (a)) passes; the ledger step's append is the one stopped

        var stopped = f.live(script);

        assertThat(stopped.rc()).as("<<RUN-CRASH R stop the interrupted run fails>> %s", stopped.out()).isEqualTo(4);
        assertThat(Files.readAllLines(ledger(f)).stream().map(l -> l.split(" ")[1]).toList()).as("<<RUN-CRASH R stop the bootstrap's line, then seed-host's, so far>>")
                                                                                      .containsExactly("provision", "seed-host");
        f.unflag("ledger.fail");

        var r = f.live(script);

        assertThat(r.rc()).as("<<R stop rerun rc>> %s", r.out()).isZero();
        assertThat(provisionLines(f)).as("<<R stop rerun appends the line>>").hasSize(2);  // after the bootstrap's (#307 pick (a))
        assertThat(lastProvisionField(f, 3)).as("<<R stop rerun line carries the installed terms md5>>").isEqualTo(ProvisionScenarios.md5(ProvisionFixture.TERMS));
    }

    /// CTO-confirmed limit (C-V247-R1): a terms restore that is stopped before its ledger append leaves NO record of itself; the rerun sees the installed bytes equal the
    /// last line's and SKIPs.
    static void aRestoreStoppedBeforeItsAppendRerunsToSkipAndTheLastLineStillDescribesTheInstalledBytes(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.failLedgerAppendWhileFlagged();
        assertThat(f.live(script).rc()).as("<<RUN-CRASH R restore stop first>>").isZero();
        Files.writeString(f.root.resolve("etc/temper/terms"), "x\n");
        f.flag("ledger.fail");
        assertThat(f.live(script).rc()).as("<<RUN-CRASH R restore stop interrupted>>").isEqualTo(4);
        f.unflag("ledger.fail");

        var before = Files.readString(ledger(f));
        var r = f.live(script);
        var last = provisionLines(f).get(provisionLines(f).size() - 1).split(" ");

        assertThat(r.rc()).as("<<R restore stop rerun rc>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<R restore stop rerun skips the ledger step>>").containsPattern("plan ledger\\s+SKIP");
        assertThat(Files.readString(ledger(f))).as("<<R restore stop rerun appends nothing>>").isEqualTo(before);
        assertThat(last[3]).as("<<R restore stop the last line's terms md5 is the installed terms'>>").isEqualTo(ProvisionScenarios.md5(Files.readString(f.root.resolve("etc/temper/terms"))));
    }

    /// A seed-host line after the last provision line (seed-host applied again): the rerun puts a provision line after it.
    static void aSeedHostLineAfterTheLastProvisionLineGetsAProvisionLineAfterIt(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH R after seed first>>").isZero();

        var seed = Files.readAllLines(ledger(f)).stream().map(l -> l.split(" ")).filter(l -> l[1].equals("seed-host")).findFirst().orElseThrow();

        Files.writeString(ledger(f), Files.readString(ledger(f)) + "2026-12-06T23:00:00Z seed-host " + seed[2] + " " + seed[3] + " r2 " + seed[5] + "\n");

        var r = f.live(script);

        assertThat(r.rc()).as("<<R after seed rc>> %s", r.out()).isZero();

        var lines = Files.readAllLines(ledger(f));

        assertThat(lines.get(lines.size() - 1).split(" ")[1]).as("<<R after seed the last line is the provisioner's>>").isEqualTo("provision");
    }

    /// The last provision line does not carry this run's inputs (a run stopped before its append): the ledger step appends one that does.
    static void aLastProvisionLineOfOtherInputsIsFollowedByANewLine(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH R other inputs first>>").isZero();

        var p = provisionLines(f).getLast().split(" ");

        Files.writeString(ledger(f), Files.readString(ledger(f)) + p[0] + " provision " + "f".repeat(32) + " " + p[3] + " " + p[4] + " " + p[5] + "\n");

        var r = f.live(script);

        assertThat(r.rc()).as("<<R other inputs rc>> %s", r.out()).isZero();
        assertThat(provisionLines(f).getLast().split(" ")[2]).as("<<R other inputs appends one line>>").isEqualTo(p[2]);
    }

    /// G1: a ledger-append that fails fails the run, nonzero, and the run does not print DONE.
    static void aLedgerAppendThatFailsFailsTheRun(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.failLedgerAppendWhileFlagged();
        f.flag("ledger.fail");

        var r = f.live(script);

        assertThat(r.rc()).as("<<R ledger-append failure rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<R ledger-append failure is named>>").contains("ledger-append").doesNotContain("DONE tip");
        assertThat(provisionLines(f)).as("<<R ledger-append failure leaves no provision line>>").isEmpty();
    }
}
