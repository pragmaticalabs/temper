package org.pragmatica.temper.v2.ops.update;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// The install and verify half of `temper-update`: LIB move, controller, temperd (and its restart), agent, in that order and from the fresh `out` directory only; then the
/// verification that what RUNS is the commit asked for (enforcers CONF: read_conf, ORDER: install, VERIFY: verify).
class UpdateInstallTest {
    @TempDir
    Path tmp;

    static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    // ---- a retired key (#381) ------------------------------------------------------------------------------------------------------------

    @Test
    void aStaleQ0LineOfAnEarlierConfIsIgnoredWithANoticeAndNeverPassedOn() throws Exception {
        // [guess: ignored with a notice, not refused: bigboy's /etc/temper/update.conf still holds the line and the owner's one step is deleting it, whenever convenient]
        var fx = new UpdateFixture(tmp, false);
        var conf = fx.root.resolve("etc/temper/update.conf");

        Files.writeString(conf, Files.readString(conf) + "q0 8G\n");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<stale q0 conf rc>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<the stale key is named, not silent>>").contains("NOTICE").contains("`q0` is retired");
        assertThat(fx.log("install.log")).as("<<no q argument reaches temper-provision>>").contains("temper-provision ").doesNotContain("--q0");
    }

    // ---- the sequence --------------------------------------------------------------------------------------------------------------------

    @Test
    void theSequenceIsLibControllerTemperdRestartAgentThenVerifiedAndReadsOnlyTheFreshOutDirectory() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var r = fx.run(fx.main());
        var sha = fx.main();
        var log = fx.log("install.log");

        assertThat(r.rc()).as("<<happy rc>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<happy says done>>").contains("DONE " + sha);

        var provision = log.indexOf("temper-provision ");
        var controller = log.indexOf("temper-install controller ");
        var temperd = log.indexOf("temper-install temperd ");
        var restart = log.indexOf("systemctl restart temperd.service");
        var agent = log.indexOf("agent-install ");

        assertThat(provision).as("<<the LIB move runs first>> %s", log).isNotNegative();
        assertThat(controller).as("<<the controller follows the LIB move>>").isGreaterThan(provision);
        assertThat(temperd).as("<<temperd follows the controller>>").isGreaterThan(controller);
        assertThat(restart).as("<<the restart follows the temperd step: the link moved, the unit did not change>>").isGreaterThan(temperd);
        assertThat(agent).as("<<the agent follows the restart>>").isGreaterThan(restart);
        assertThat(log).as("<<the LIB move reads root's checkout and carries the conf's arguments, none from the caller>>")
            .containsPattern("temper-provision --src <R>/var/lib/temper-update/work/run-[0-9a-f]{12}/root-src --tip " + sha + " --host testhost --digest d{64} --login-key /etc/temper/login.pub --live --admin siy SUDO_USER=siy");
        assertThat(log).as("<<the controller is installed from out, with the digest of the built bytes>>")
            .contains("/out/temperd-terra.zip --sha256 " + sha256("zip " + sha + "\n") + " --tip " + sha + " --live");
        assertThat(log).as("<<temperd gets the toolchain's java home>>").contains("temper-install temperd --tip " + sha + " --java-home /usr/local/lib/temper-tools/zulu-t --live");
        assertThat(log).as("<<the agent is installed as uid temper from out>>").contains("runuser -u temper")
            .contains("/out/agent-" + sha + ".tar --sha256 " + sha256("agent " + sha + "\n") + " --live " + sha + " HOME=" + fx.root.resolve("home/temper"));
        assertThat(log).as("<<no build user exists when the first installer runs>>").contains("tupd accounts at provision: 0");
        assertThat(fx.log("tools.log").lines().filter(l -> l.startsWith("chown")).toList()).as("<<root's checkout is never handed to anyone>>").noneMatch(l -> l.contains("root-src"));
    }

    @Test
    void whenProvisionRunsNoBuildDirectoryRemainsUnderTheRunAndOutIsIntact() throws Exception {
        // the build user's directories stay owned by its (deleted) uid; temper-provision's S3 walks all of STATE and refuses them (rehearsal, 2026-12-13)
        var fx = new UpdateFixture(tmp, false);
        var r = fx.run(fx.main());
        var log = fx.log("install.log");
        var entries = log.lines().filter(l -> l.startsWith("run entries: ")).findFirst().orElseThrow().substring("run entries: ".length());

        assertThat(r.rc()).as("<<happy rc>> %s", r.out()).isZero();
        assertThat(entries.split(" ")).as("<<only root's paths remain under the run when provision starts>> %s", entries)
            .doesNotContain("build-src", "home", "m2", "tmp", "terra-stage").contains("out", "root-src", "settings.xml");
        assertThat(log).as("<<out still holds the four artifacts>>").contains("out: ");
        assertThat(log.lines().filter(l -> l.startsWith("out: ")).findFirst().orElseThrow().split(" ")).hasSize(5);
    }

    @Test
    void aLongRefusalOfTheLibMoveArrivesWholeInTheFailedLine() throws Exception {
        // temper-provision's multi-row S3 refusal was cut to its last 300 characters here (rehearsal 2026-12-13)
        var fx = new UpdateFixture(tmp, false);
        fx.on("provision-long");
        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<long refusal rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<the first and the last row are both shown>>").contains("row-00").contains("row-14");
    }

    @Test
    void everyPythonStepOfTheInstallRunsIsolatedAndWithoutSite() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var r = fx.run(fx.main());
        var steps = fx.log("python.log").lines().filter(l -> l.contains("/temper-provision") || l.contains("/temper-install")).toList();

        assertThat(r.rc()).as("<<happy rc>> %s", r.out()).isZero();
        assertThat(steps).as("<<the LIB move, the controller step and the temperd step>>").hasSize(3);
        assertThat(steps).as("<<each runs as python3 -IS: no PYTHON*, no cwd, no site>>").allMatch(l -> l.startsWith("python3 -IS "));
    }

    @ParameterizedTest
    @ValueSource(strings = {"provision-fail", "install-fail-controller", "install-fail-temperd", "curl-fail", "controller-link-wrong", "agent-link-wrong", "inactive"})
    void everyLaterFailureOfTheInstallOrTheVerifyStillLeavesNoUserAndNoRunDirectory(String failure) throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.on(failure);

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<%s rc>> %s", failure, r.out()).isEqualTo(4);
        assertThat(fx.buildUsers()).as("<<%s: no build user>>", failure).isEmpty();
        assertThat(fx.workEntries()).as("<<%s: no run directory>>", failure).isEmpty();
        assertThat(fx.log("timeline.log").lines().filter(l -> l.equals("userdel")).count()).as("<<%s: the user was removed exactly once>>", failure).isEqualTo(1);
    }

    @Test
    void aFailingInstallStepStopsTheSequenceThere() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.on("provision-fail");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<provision fails rc>> %s", r.out()).isEqualTo(4);
        assertThat(fx.log("install.log")).as("<<nothing after a failed LIB move>>").doesNotContain("temper-install").doesNotContain("agent-install");
        assertThat(fx.buildUsers()).as("<<no build user after a failed install>>").isEmpty();
        assertThat(fx.workEntries()).as("<<no run directory after a failed install>>").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"controller", "temperd"})
    void aFailingTemperInstallSubcommandStopsBeforeTheRestartAndTheAgent(String sub) throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.on("install-fail-" + sub);

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<%s fails rc>> %s", sub, r.out()).isEqualTo(4);
        assertThat(fx.log("install.log")).as("<<nothing after a failed %s>>", sub).doesNotContain("agent-install").doesNotContain("runuser");
        assertThat(fx.log("install.log")).as("<<no restart after a failed %s>>", sub).doesNotContain("systemctl restart");
    }

    @Test
    void aControllerThatNeverBecomesReadyFailsTheRunBeforeTheAgent() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.on("curl-fail");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<never ready rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<never ready names the health url>>").contains("/__terra/health/ready");
        assertThat(fx.log("install.log")).as("<<the agent is not touched>>").doesNotContain("agent-install");
    }

    // ---- the conf ------------------------------------------------------------------------------------------------------------------------

    @Test
    void theConfsOptionalKeysReachTheLibMoveAndNothingElseDoes() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        Files.writeString(fx.root.resolve("etc/temper/update.conf"), Files.readString(fx.root.resolve("etc/temper/update.conf"))
                                                                          + "tunnel-key /etc/temper/tunnel.pub\nmove 1\nthrough S3\nexception acct:group:grp:1234\n");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<optional keys rc>> %s", r.out()).isZero();
        assertThat(fx.log("install.log")).as("<<optional keys forwarded>>").contains("--live --tunnel-key /etc/temper/tunnel.pub --through S3 --move --admin siy --exception acct:group:grp:1234 SUDO_USER=siy");
    }

    @ParameterizedTest
    @ValueSource(strings = {"absent", "foreign", "group-writable-dir", "unknown-key", "no-host", "two-hosts", "bad-line", "value-refused-by-the-provisioners-parser"})
    void aConfThatIsAbsentForeignWritableOrMalformedRefusesBeforeAnyToolRuns(String how) throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var conf = fx.root.resolve("etc/temper/update.conf");
        var text = Files.readString(conf);

        switch (how) {
            case "absent" -> Files.delete(conf);
            case "foreign" -> fx.foreign("/etc/temper/update.conf");
            case "group-writable-dir" -> fx.addMode(fx.root.resolve("etc/temper"), java.nio.file.attribute.PosixFilePermission.GROUP_WRITE);
            case "unknown-key" -> Files.writeString(conf, text + "sudo-args --evil\n");
            case "no-host" -> Files.writeString(conf, text.replace("host testhost\n", ""));
            case "two-hosts" -> Files.writeString(conf, text + "host other\n");
            case "bad-line" -> Files.writeString(conf, text + "host testhost extra\n");
            default -> Files.writeString(conf, text.replace("login-key /etc/temper/login.pub", "login-key"));
        }

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<conf %s rc>> %s", how, r.out()).isEqualTo(3);
        assertThat(fx.log("tools.log")).as("<<conf %s: no tool ran>>", how).isEmpty();
        assertThat(fx.log("install.log")).as("<<conf %s: nothing installed>>", how).isEmpty();
    }

    // ---- verify: what RUNS is the commit asked for ------------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"ledger-skip", "controller-link-wrong", "agent-link-wrong", "inactive"})
    void aVerifyFailureIsAFailedRunNotASuccess(String how) throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.on(how);

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<verify %s rc>> %s", how, r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<verify %s does not say DONE>>", how).doesNotContain("DONE");
    }

    @Test
    void aTemperdWhoseRunningProcessStillHoldsTheOldControllerFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var maps = fx.root.resolve("proc/4242/maps");

        Files.writeString(maps, MAP + "/srv/temper/controller-" + fx.shas.get("base") + "/lib/x.jar\n");
        Files.delete(fx.root.resolve("proc/4242/cwd"));
        Files.createSymbolicLink(fx.root.resolve("proc/4242/cwd"), Path.of("/srv/temper/controller-" + fx.shas.get("base")));

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<old controller still running rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<old controller named>>").contains("temperd's running process").contains("controller-" + fx.main());
    }

    @Test
    void anAgentWhoseRunningProcessStillHoldsTheOldBundleFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        Files.writeString(fx.root.resolve("proc/4343/maps"), MAP + "/home/temper/.temper/agent-" + fx.shas.get("base") + "/agent.jar\n");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<old agent still running rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<old agent named>>").contains("the agent's running process");
    }

    /// F2 (verifier v347a, CTO ruling): a /proc source that cannot be read is skipped and holds nothing, as an fd that cannot be read already was: a FAIL at worst, never a traceback.
    /// maps mode 000 stands in for the open failing after the file was seen.
    static void mapsUnreadable(UpdateFixture fx, String pid) throws Exception {
        java.nio.file.Files.setPosixFilePermissions(fx.root.resolve("proc/" + pid + "/maps"), java.nio.file.attribute.PosixFilePermissions.fromString("---------"));
    }

    /// a cwd entry that is not a readable link (readlink answers EINVAL): the nearest proxy of one that vanishes
    static void cwdUnreadable(UpdateFixture fx, String pid) throws Exception {
        var cwd = fx.root.resolve("proc/" + pid + "/cwd");

        Files.deleteIfExists(cwd);
        Files.writeString(cwd, "");
    }

    static void assertFailsCleanly(UpdateFixture fx) throws Exception {
        var r = fx.run(fx.main());

        assertThat(r.out()).as("<<no traceback>> %s", r.out()).doesNotContain("Traceback");
        assertThat(r.rc()).as("<<FAILED rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<the normal message, no DONE>>").contains("running process").doesNotContain("DONE");
    }

    /// (e)
    @Test
    void anUnreadableMapsWithTheNewBundleHeldByFdPasses() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        agentHoldsOnlyByFd(fx, "/home/temper/.temper/agent-" + fx.main() + "/agent.jar");
        Files.writeString(fx.root.resolve("proc/4343/maps"), "");
        mapsUnreadable(fx, "4343");

        var r = fx.run(fx.main());

        assertThat(r.out()).doesNotContain("Traceback");
        assertThat(r.rc()).as("<<unreadable maps, fd holds new>> %s", r.out()).isZero();
        assertThat(r.out()).contains("DONE " + fx.main());
    }

    /// (f)
    @Test
    void anUnreadableMapsAndNothingElseHoldingFailsCleanly() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        mapsUnreadable(fx, "4343");
        assertFailsCleanly(fx);
    }

    /// (g) temperd: cwd unreadable, maps gone; the pair of (e) and (f)
    @Test
    void anUnreadableCwdWithTheNewControllerHeldByFdPasses() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var proc = fx.root.resolve("proc/4242");

        Files.delete(proc.resolve("maps"));
        cwdUnreadable(fx, "4242");
        Files.createSymbolicLink(Files.createDirectories(proc.resolve("fd")).resolve("5"), Path.of("/srv/temper/controller-" + fx.main() + "/lib/x.jar"));

        var r = fx.run(fx.main());

        assertThat(r.out()).doesNotContain("Traceback");
        assertThat(r.rc()).as("<<unreadable cwd, fd holds new>> %s", r.out()).isZero();
    }

    @Test
    void anUnreadableCwdAndNothingElseHoldingFailsCleanly() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        Files.delete(fx.root.resolve("proc/4242/maps"));
        cwdUnreadable(fx, "4242");
        assertFailsCleanly(fx);
    }

    /// a maps line in the kernel's shape up to the path, which is the 6th field
    static final String MAP = "7f0000000000-7f0000001000 r--s 00000000 fd:01 1234 ";

    /// only an open file is left as evidence: the agent unit has no WorkingDirectory and the JVM reads agent.jar through an fd, not an mmap
    /// (VM rehearsal arm (c), 2026-12-13, ~/temper-wt/reh5/arm-c.log). A null target leaves only fds that name no file.
    static void agentHoldsOnlyByFd(UpdateFixture fx, String target) throws Exception {
        var proc = fx.root.resolve("proc/4343");
        var fd = Files.createDirectories(proc.resolve("fd"));

        Files.delete(proc.resolve("maps"));
        Files.createSymbolicLink(fd.resolve("0"), Path.of("/dev/null"));
        Files.createSymbolicLink(fd.resolve("9"), Path.of("socket:[12345]"));
        if (target != null) {
            Files.createSymbolicLink(fd.resolve("7"), Path.of(target));
        }
    }

    /// temperd holds only by its cwd: its maps are gone
    static void temperdHoldsOnlyByCwd(UpdateFixture fx, String target) throws Exception {
        var proc = fx.root.resolve("proc/4242");

        Files.delete(proc.resolve("maps"));
        Files.delete(proc.resolve("cwd"));
        Files.createSymbolicLink(proc.resolve("cwd"), Path.of(target));
    }

    static void assertVerifyFails(UpdateFixture fx, String what, String names) throws Exception {
        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<%s rc>> %s", what, r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<%s named, no DONE>>", what).contains(names).doesNotContain("DONE");
    }

    @Test
    void anAgentThatHoldsTheNewBundleOnlyThroughAnOpenFilePasses() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        agentHoldsOnlyByFd(fx, "/home/temper/.temper/agent-" + fx.main() + "/agent.jar");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<agent holds the new bundle by fd rc>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<agent by fd says done>>").contains("DONE " + fx.main());
    }

    @Test
    void anAgentWhoseOnlyOpenFileIsTheOldBundleFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        agentHoldsOnlyByFd(fx, "/home/temper/.temper/agent-" + fx.shas.get("base") + "/agent.jar");

        assertVerifyFails(fx, "agent holds the old bundle by fd", "the agent's running process");
    }

    @Test
    void anAgentWhoseOnlyOpenFileIsInASiblingDirSharingTheNewPrefixFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        agentHoldsOnlyByFd(fx, "/home/temper/.temper/agent-" + fx.main() + "-x/agent.jar");

        assertVerifyFails(fx, "agent holds agent-<sha>-x by fd", "the agent's running process");
    }

    @Test
    void anAgentWithNoCwdMapsOrOpenFileEvidenceFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        agentHoldsOnlyByFd(fx, null);

        assertVerifyFails(fx, "agent with no evidence", "the agent's running process");
    }

    @Test
    void anAgentWhoseMappedNewBundleIsDeletedFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        Files.writeString(fx.root.resolve("proc/4343/maps"), MAP + "/home/temper/.temper/agent-" + fx.main() + "/agent.jar (deleted)\n");

        assertVerifyFails(fx, "agent maps the new bundle (deleted)", "the agent's running process");
    }

    @Test
    void aTemperdThatHoldsTheNewControllerOnlyThroughItsCwdPasses() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        temperdHoldsOnlyByCwd(fx, "/srv/temper/controller-" + fx.main());

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<temperd by cwd rc>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<temperd by cwd says done>>").contains("DONE " + fx.main());
    }

    @Test
    void aTemperdWhoseOnlyCwdIsTheOldControllerFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        temperdHoldsOnlyByCwd(fx, "/srv/temper/controller-" + fx.shas.get("base"));

        assertVerifyFails(fx, "temperd cwd in the old controller", "temperd's running process");
    }

    @Test
    void aTemperdWhoseOnlyCwdIsASiblingDirSharingTheNewPrefixFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        temperdHoldsOnlyByCwd(fx, "/srv/temper/controller-" + fx.main() + ".prev");

        assertVerifyFails(fx, "temperd cwd in controller-<sha>.prev", "temperd's running process");
    }

    @Test
    void anAgentThatLogsAFailedPollAfterItsRestartFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        Files.writeString(fx.state.resolve("journal-after"), "Dec 13 temper-agent[4343]: poll failed: 502\n");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<failed poll rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<failed poll named>>").contains("failed poll");
    }

    @Test
    void aPollFailureOfTheOldAgentProcessEvenAfterTheCursorDoesNotFailTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        Files.writeString(fx.state.resolve("journal"), "Dec 13 java[1311]: poll failed: before the cursor\n");
        Files.writeString(fx.state.resolve("journal-after"), "Dec 13 java[1311]: poll failed: No answer from the controller: ConnectException\n");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<old agent's poll failure rc>> %s", r.out()).isZero();
    }

    @Test
    void aRestartWithNoStartedLineAfterTheCursorFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        Files.writeString(fx.state.resolve("no-started"), "");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<no started line rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<no started line named>>").contains("Started temper-agent.service");
    }

    @Test
    void anIdempotentRerunThatRestartsNothingPassesOnAnEmptyJournal() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        Files.writeString(fx.state.resolve("no-restart"), "");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<no restart rc>> %s", r.out()).isZero();
    }

    @Test
    void anAgentThatWasNotRestartedAndLogsAFailedPollFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        Files.writeString(fx.state.resolve("no-restart"), "");
        Files.writeString(fx.state.resolve("journal-after"), "Dec 13 temper-agent[4343]: poll failed: 502\n");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<no restart, failed poll rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<no restart, failed poll named>>").contains("failed poll");
    }

    @Test
    void anAgentInstallThatSaysRestartWhileTheInvocationIdStaysFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        Files.writeString(fx.state.resolve("restart-same-id"), "");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<anAgentInstallThatSaysRestartWhileTheInvocationIdStaysFailsTheRun rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<anAgentInstallThatSaysRestartWhileTheInvocationIdStaysFailsTheRun named>>").contains("did not happen");
    }

    @Test
    void anAgentTheGateStoppedWhoseInvocationIdDoesNotChangeFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        // nothing said of a restart and the unit not restarted either: the gate stopped the agent, so a start must have happened, and a start is a new InvocationID
        Files.writeString(fx.state.resolve("no-restart"), "");
        Files.writeString(fx.state.resolve("no-start"), "");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<anAgentTheGateStoppedWhoseInvocationIdDoesNotChangeFailsTheRun rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<anAgentTheGateStoppedWhoseInvocationIdDoesNotChangeFailsTheRun named>>").contains("did not happen");
    }

    @Test
    void anUnreadableInvocationIdFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        Files.writeString(fx.state.resolve("inv-unreadable"), "");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<anUnreadableInvocationIdFailsTheRun rc>> %s", r.out()).isEqualTo(4);
        // the read itself must fail the run: a reader that swallowed the failed `show` (an empty ID) would still fail later on "unreadable after", which also names
        // InvocationID, so only the read step's own message pins this row (v347d mutant inv-unreadable)
        assertThat(r.out()).as("<<anUnreadableInvocationIdFailsTheRun named>>").contains("reading the agent's InvocationID: rc 1", "Failed to connect to bus")
                           .doesNotContain("unreadable after");
    }

    @Test
    void anInvocationIdEmptyAfterTheInstallFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        Files.writeString(fx.state.resolve("inv-empty-after"), "");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<anInvocationIdEmptyAfterTheInstallFailsTheRun rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<anInvocationIdEmptyAfterTheInstallFailsTheRun named>>").contains("unreadable after");
    }

    @Test
    void aFirstInstallWithAnEmptyIdAndAnUnloadedUnitPassesTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        Files.writeString(fx.state.resolve("first-install"), "");
        Files.writeString(fx.state.resolve("inv-agent"), "");
        Files.writeString(fx.state.resolve("load-agent"), "not-found\n");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<aFirstInstallWithAnEmptyIdAndAnUnloadedUnitPassesTheRun rc>> %s", r.out()).isZero();
    }

    @Test
    void anEmptyInvocationIdOnALoadedUnitFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        // enable --now said, no restart said, the ID empty before and set after: only the LoadState (loaded, not not-found) can refuse it
        Files.writeString(fx.state.resolve("silent-restart"), "");
        Files.writeString(fx.state.resolve("inv-agent"), "");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<anEmptyInvocationIdOnALoadedUnitFailsTheRun rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<anEmptyInvocationIdOnALoadedUnitFailsTheRun named>>").contains("unreadable before");
    }

    private static final String SECOND_START = "Dec 13 systemd[88]: MESSAGE_ID=39f53479d3a045ac8e11786248231fbf USER_UNIT=temper-agent.service Started temper-agent.service\n";

    @Test
    void aFirstInstallWhoseAgentStartsAgainAfterTheCursorFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        // #371 item 1: a first install has no InvocationID from before a stop, so it cannot see a restart it did not cause that way; the starts counted after the cursor are its check
        Files.writeString(fx.state.resolve("first-install"), "");
        Files.writeString(fx.state.resolve("inv-agent"), "");
        Files.writeString(fx.state.resolve("load-agent"), "not-found\n");
        Files.writeString(fx.state.resolve("journal-after"), SECOND_START);

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<aFirstInstallWhoseAgentStartsAgainAfterTheCursorFailsTheRun rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<aFirstInstallWhoseAgentStartsAgainAfterTheCursorFailsTheRun named>>").contains("started 2 times", "a restart it did not cause");
    }

    @Test
    void anInstallWhoseAgentStartsAgainAfterTheCursorFailsTheRun() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        Files.writeString(fx.state.resolve("journal-after"), SECOND_START);

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<anInstallWhoseAgentStartsAgainAfterTheCursorFailsTheRun rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<anInstallWhoseAgentStartsAgainAfterTheCursorFailsTheRun named>>").contains("started 2 times", "a restart it did not cause");
    }
}
