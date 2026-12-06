package org.pragmatica.temper.dist.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// B5's conversion of `temper-provision` onto root-io (C-ROOT-IO, C-B5-KEYS-MODE, C-B5-GAPS2, C-B5-GAPS3): the install layout, the login key at a
/// root-owned path behind an sshd drop-in, the mirror cloned AS temper, the sudoers check copy, the required `--tip`. One behaviour per test.
class ProvisionConversionTest {
    static final String MIRROR = "home/temper/.temper/mirror/pragmaticalabs/pragmatica.git";

    @TempDir
    Path work;

    // ---- --tip: required, 40 lowercase hex, never resolved by root (GAPS3 Q-tip) ---------------------------------------------

    @Test
    void anAbsentTipIsAUsageError() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var r = f.raw(ProvisionFixture.SCRIPT, "--src", f.src.toString(), "--q0", ProvisionFixture.Q0, "--digest", ProvisionFixture.DIGEST, "--login-key", ProvisionFixture.KEY_ARG,
                      "--host", ProvisionFixture.HOST, "--root", f.root.toString(), "--tools", f.tools.toString());

        assertThat(r.rc()).as("<<GAPS3 tip absent>> %s", r.out()).isEqualTo(2);
    }

    @ParameterizedTest(name = "--tip {0}")
    @ValueSource(strings = {"main", "HEAD", "abc1234", "ABCDEF0123456789ABCDEF0123456789ABCDEF01", "0123456789abcdef0123456789abcdef0123456"})
    void aTipThatIsNotFortyLowercaseHexIsAUsageErrorAndNothingIsWritten(String tip) throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var before = f.snapshot();
        var r = f.provisionWithTip(ProvisionFixture.SCRIPT, tip, "--live");

        assertThat(r.rc()).as("<<GAPS3 tip %s>> %s", tip, r.out()).isEqualTo(2);
        assertThat(f.snapshot()).as("<<GAPS3 tip %s root unchanged>>", tip).isEqualTo(before);
        assertThat(f.traceText()).as("<<GAPS3 tip %s no tool called>>", tip).isEmpty();
    }

    @Test
    void theSeamOptionsAreRefusedWithTheRealRoot() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var r = f.raw(ProvisionFixture.SCRIPT, "--src", f.src.toString(), "--q0", ProvisionFixture.Q0, "--digest", ProvisionFixture.DIGEST, "--login-key", ProvisionFixture.KEY_ARG,
                      "--host", ProvisionFixture.HOST, "--tip", f.tip(), "--seam-anchor", work.toString(), "--seam-uid", ProvisionFixture.uid());

        assertThat(r.rc()).as("<<seam with the real root>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<seam with the real root names the seam>>").contains("--seam");
        assertThat(f.traceText()).isEmpty();
    }

    // ---- the install layout (C-V2-LAYOUT) --------------------------------------------------------------------------------------

    @Test
    void theWholeCommittedTreeIsInstalledUnderTemperV2AndNothingUnderTheOldPaths() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH layout>>").isZero();

        for (var rel : List.of("gate/temper-gate", "gate/lib/drift-read", "gate/lib/controller-hosts", "gate/rows/host-gates.rows", "provision/seed-host", "provision/mirrors.txt",
                               "lib/root-io", "provision/temper-provision")) {
            assertThat(f.root.resolve("usr/local/lib/temper-v2").resolve(rel)).as("<<layout %s>>", rel).isRegularFile();
        }

        assertThat(Files.isExecutable(f.root.resolve("usr/local/lib/temper-v2/provision/seed-host"))).as("<<layout seed-host mode from git>>").isTrue();
        assertThat(f.root.resolve("usr/local/sbin")).as("<<layout no sbin>>").doesNotExist();
        assertThat(f.root.resolve("usr/local/lib/temper-gate")).as("<<layout no temper-gate dir>>").doesNotExist();
        assertThat(f.traceText()).as("<<layout seed-host runs from the layout>>").contains("seed-host apply");
    }

    // ---- sshd: a root-owned key file behind a Match drop-in (KEYS-MODE 1) ---------------------------------------------------

    @Test
    void theKeyFileIsRootOwnedMode0644AndTheDropInIsMatchScoped() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH sshd>>").isZero();
        assertThat(Files.getPosixFilePermissions(f.root.resolve("etc/ssh/authorized_keys/temper"))).as("<<sshd key mode>>").isEqualTo(PosixFilePermissions.fromString("rw-r--r--"));
        assertThat(Files.getPosixFilePermissions(f.root.resolve("etc/ssh/authorized_keys"))).as("<<sshd key dir mode>>").isEqualTo(PosixFilePermissions.fromString("rwxr-xr-x"));
        assertThat(Files.getPosixFilePermissions(f.root.resolve("etc/ssh/sshd_config.d/90-temper-login.conf"))).as("<<sshd drop-in mode>>")
                                                                                                                   .isEqualTo(PosixFilePermissions.fromString("rw-r--r--"));

        var trace = f.traceText();

        assertThat(trace.indexOf("sshd -t")).as("<<sshd -t runs>> %s", trace).isNotNegative();
        assertThat(trace.indexOf("sshd -T")).as("<<sshd -T checks the effective path after -t>>").isGreaterThan(trace.indexOf("sshd -t"));
        assertThat(trace).contains("sshd -T -C user=temper,host=x,addr=127.0.0.1");
        assertThat(trace.indexOf("systemctl reload ssh")).as("<<sshd reload only after both checks>>").isGreaterThan(trace.indexOf("sshd -T"));
    }

    @Test
    void anSshdConfigWithoutTheIncludeIsRefusedAndNeverAppendedTo() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        Files.writeString(f.root.resolve("etc/ssh/sshd_config"), "PermitRootLogin no\n");

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<sshd no Include rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<sshd no Include names the file>>").contains("sshd_config");
        assertThat(f.snapshot()).as("<<sshd no Include root unchanged>>").isEqualTo(before);
        assertThat(f.traceText()).isEmpty();
    }

    @Test
    void aFailedSshdCheckIsAFailureNamingTheDropInAndNoReloadHappens() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("sshd.reject");

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<sshd -t fails rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<sshd -t fails names the drop-in>>").contains("90-temper-login.conf");
        assertThat(f.traceText()).as("<<sshd -t fails no reload>>").doesNotContain("systemctl reload ssh");
    }

    @Test
    void aDropInThatDoesNotSelectTheRootOwnedKeyFileIsAFailureAndNoReloadHappens() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("sshd.nomatch");

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<sshd -T mismatch rc>> %s", r.out()).isEqualTo(4);
        assertThat(f.traceText()).as("<<sshd -T mismatch no reload>>").doesNotContain("systemctl reload ssh");
    }

    @Test
    void aForeignKeyFileIsRefusedAndTheOldHomeKeyIsNeverTouched() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.plant("etc/ssh/authorized_keys/temper", "ssh-ed25519 AAAA other\n");

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<sshd foreign key rc>> %s", r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<sshd foreign key root unchanged>>").isEqualTo(before);
    }

    // ---- admins: root-only and empty on a cloud host (C-BB-AETHER-HUMAN) -------------------------------------------------------

    @Test
    void aForeignAdminsFileIsRefused() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.plant("etc/temper/admins", "somebody\n");

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<admins foreign rc>> %s", r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<admins foreign root unchanged>>").isEqualTo(before);
    }

    // ---- the mirror: git AS temper, never root (GAPS2 Q1b, Q4; GAPS3 Q-mirror-probe) ------------------------------------------

    @Test
    void everyStepThatTouchesTheMirrorStartsWithTheDropToTemper() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH mirror>>").isZero();

        var lines = f.traceText().lines().toList();
        var seen = f.dropsText().lines().toList();
        var drops = seen.stream().filter(l -> l.startsWith("setpriv --reuid=temper --regid=temper --init-groups ")).toList();

        assertThat(drops).as("<<mirror drops>>").anyMatch(l -> l.contains("git clone --mirror https://github.com/pragmaticalabs/pragmatica.git"))
                         .anyMatch(l -> l.contains("git clone --mirror https://github.com/pragmaticalabs/temper.git"));
        assertThat(lines.stream().filter(l -> l.startsWith("git clone"))).as("<<mirror never clones outside a drop>>").hasSize(2);
        assertThat(seen.stream().filter(l -> l.startsWith("setpriv-env ")).distinct().toList()).as("<<mirror fixed environment>>")
                .containsExactly("setpriv-env HOME=" + f.root.resolve("home/temper") + " GIT_CONFIG_NOSYSTEM=1 GIT_TERMINAL_PROMPT=0 LC_ALL=C");
        assertThat(f.root.resolve(MIRROR)).as("<<mirror renamed into place>>").isDirectory();
        assertThat(f.root.resolve(MIRROR + ".new")).as("<<mirror temp name gone>>").doesNotExist();
    }

    @Test
    void aBareMirrorIsSkippedOnARerun() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH mirror rerun>>").isZero();

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<mirror rerun rc>> %s", r.out()).isZero();
        assertThat(r.out()).containsPattern("plan mirror\\s+SKIP");
        assertThat(f.dropsText().lines().filter(l -> l.startsWith("setpriv --reuid=temper --regid=temper --init-groups ")))
                .as("<<mirror probe on a rerun is rev-parse --is-bare-repository, as temper>>").anyMatch(l -> l.contains("rev-parse --is-bare-repository"));
        assertThat(f.traceText().lines().filter(l -> l.startsWith("git clone")).count()).as("<<mirror cloned once per repo>>").isEqualTo(2);
    }

    @Test
    void aMirrorPathThatIsNotABareRepositoryIsRefusedNamedAndNeverDeleted() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH mirror foreign>>").isZero();
        Files.writeString(f.root.resolve(MIRROR + "/HEAD"), "not a repository\n");
        Files.delete(f.root.resolve(MIRROR + "/config"));

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<mirror foreign rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<mirror foreign names the path>>").contains("pragmatica.git");
        assertThat(f.snapshot()).as("<<mirror foreign nothing deleted or written>>").isEqualTo(before);
    }

    @Test
    void aMirrorPathThatIsALinkIsNotABareRepositoryAndTheLinkIsKept() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH mirror link>>").isZero();
        ProvisionFixture.deleteTree(f.root.resolve(MIRROR));
        Files.createSymbolicLink(f.root.resolve(MIRROR), f.root.resolve("etc"));

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<mirror link rc>> %s", r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<mirror link nothing changed, the link kept>>").isEqualTo(before);
    }

    @Test
    void aFailedCloneIsAFailureAndLeavesNoMirrorPath() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("clone.fail");

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<mirror clone fails rc>> %s", r.out()).isEqualTo(4);
        assertThat(f.root.resolve(MIRROR)).as("<<mirror clone fails leaves no final path>>").doesNotExist();
    }

    static Stream<String> badMirrorLines() {
        return Stream.of("not-a-repo", "a/b/c", "/abs/path", "owner/..", "owner/na me");
    }

    @ParameterizedTest(name = "mirrors.txt line {0}")
    @MethodSource("badMirrorLines")
    void aMirrorsLineThatIsNotOwnerSlashNameIsRefusedBeforeAnyWrite(String line) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        Files.writeString(f.src.resolve("ops/v2/provision/mirrors.txt"), "pragmaticalabs/pragmatica\n" + line + "\n");
        f.srcGit("add", ".");
        f.srcGit("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "bad mirrors line");

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<mirrors.txt %s rc>> %s", line, r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<mirrors.txt %s root unchanged>>", line).isEqualTo(before);
    }

    @Test
    void theMirrorListIsReadFromTheCommitNotTheWorkingTree() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        Files.writeString(f.src.resolve("ops/v2/provision/mirrors.txt"), "pragmaticalabs/pragmatica\nintruder/repo\n");

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH mirrors tree>>").isZero();
        assertThat(f.traceText()).as("<<mirrors from the commit>>").doesNotContain("intruder");
    }

    // ---- sudoers: check copy, final 0440, whole check after (GAPS2 Q5) ---------------------------------------------------------

    @Test
    void theSudoersCheckCopyLivesUnderRunTemperProvisionAndTheFinalFileIs0440() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH sudoers>>").isZero();
        assertThat(Files.getPosixFilePermissions(f.root.resolve("etc/sudoers.d/temper-gate"))).as("<<sudoers final mode>>").isEqualTo(PosixFilePermissions.fromString("r--r-----"));
        assertThat(Files.getPosixFilePermissions(f.root.resolve("run/temper-provision"))).as("<<sudoers check dir mode>>").isEqualTo(PosixFilePermissions.fromString("rwx------"));

        var trace = f.traceText();

        assertThat(trace).as("<<sudoers copy checked before the final exists>>").contains("visudo copy final-absent " + f.root.resolve("run/temper-provision/"));
        assertThat(trace.indexOf("visudo whole final-present")).as("<<sudoers whole check after the final write>> %s", trace).isNotNegative();
        assertThat(trace.indexOf("visudo whole")).isGreaterThan(trace.indexOf("visudo copy"));
    }

    @Test
    void aWholeConfigurationCheckThatFailsIsAFailureNamingTheSudoersFile() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("visudo.rejectwhole");

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<sudoers whole fails rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<sudoers whole fails names the file>>").contains("/etc/sudoers.d/temper-gate");
    }

    // ---- the ledger: ONE writer, root-io ledger-append (GAPS3 Q-ledger) --------------------------------------------------------

    @Test
    void aTornLastLedgerLineIsRefusedAndNothingIsAppended() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH ledger torn>>").isZero();
        Files.writeString(f.root.resolve("etc/temper/ledger"), Files.readString(f.root.resolve("etc/temper/ledger")) + "2026-12-06T00:00:00Z seed-ho");

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<ledger torn rc>> %s", r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<ledger torn root unchanged>>").isEqualTo(before);
    }
}
