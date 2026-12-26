package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;


/// C-R1-STOCK (CTO 2026-12-07): "do not merge a provisioner that fails on the target OS". Each test feeds a fake what the real stock Ubuntu 24.04 host
/// r1 (apt 2.8.4, systemd 255, OpenSSH 9.6) printed or held, quoted from ~/temper-wt/rehearsal/2026-12-07-staged/ (EV), and asks for the run a stock host needs.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class ProvisionStockHostTest {
    @TempDir
    Path work;

    /// `apt-get --help` of apt 2.8.4 on r1, verbatim (EV 03-apt-get-help-r1.txt, rc=0): it lists the commands and no option, `-y` appears nowhere.
    static final String APT_HELP_2_8_4 = """
apt 2.8.4 (amd64)
Usage: apt-get [options] command
       apt-get [options] install|remove pkg1 [pkg2 ...]
       apt-get [options] source pkg1 [pkg2 ...]

apt-get is a command line interface for retrieval of packages
and information about them from authenticated sources and
for installation, upgrade and removal of packages together
with their dependencies.

Most used commands:
  update - Retrieve new lists of packages
  upgrade - Perform an upgrade
  install - Install new packages (pkg is libc6 not libc6.deb)
  reinstall - Reinstall packages (pkg is libc6 not libc6.deb)
  remove - Remove packages
  purge - Remove packages and config files
  autoremove - Remove automatically all unused packages
  dist-upgrade - Distribution upgrade, see apt-get(8)
  dselect-upgrade - Follow dselect selections
  build-dep - Configure build-dependencies for source packages
  satisfy - Satisfy dependency strings
  clean - Erase downloaded archive files
  autoclean - Erase old downloaded archive files
  check - Verify that there are no broken dependencies
  source - Download source archives
  download - Download the binary package into the current directory
  changelog - Download and display the changelog for the given package

See apt-get(8) for more information about the available commands.
Configuration options and syntax is detailed in apt.conf(5).
Information about how to configure sources can be found in sources.list(5).
Package and version choices can be expressed via apt_preferences(5).
Security details are available in apt-secure(8).
                                        This APT has Super Cow Powers.
""";


    /// F1 (EV 03-provision-dry.txt, run 2 preflight): the apt flag check read `apt-get --help` for `-y`; apt 2.8.4 does not list it. The provisioner still
    /// verifies that the tool answers and advertises the `install` command it runs.
    @Test
    void anAptGetWhoseHelpListsNoDashYIsAcceptedInThePreflight() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.helpText("apt-get", APT_HELP_2_8_4);

        var r = f.dry(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<F1 apt-get --help without -y: dry rc>> %s", r.out()).isZero();
    }

    /// F2 (EV 03-provision-dry-run2-refused-F2.txt): host-gates.rows prose naming `aether` made a rebuilt host refuse. The v1-login refusal reads passwd and
    /// group FACTS (`getent passwd aether`, tested by `aHostWithTheV1LoginIsRefusedBeforeAnyWrite`), never prose.
    @Test
    void rowsProseNamingTheV1LoginDoesNotRefuseAHostThatHasNoSuchUid() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        ProvisionScenarios.appendAndCommit(f, "ops/v2/gate/rows/host-gates.rows",
                                           "red: TemperGateTest N(a) arms (`setsid -f sleep 600` as the fixture uid `tfixture` in another (r13g: no uid-`aether` process runs on a closed host) session\n"
                                           + "breaks: a label forged by a `docker` member (`aether`, `siy`: RP-14)\n");

        var r = f.dry(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<F2 rows prose naming aether, no such uid: dry rc>> %s", r.out()).isZero();
    }

    /// F3 (EV 03-provision-dry-run3-refused-F3.txt): `REFUSE: /var/spool/cron/crontabs: group/other-writable (mode 1730)`, root-io rc 12. Stock is
    /// root:crontab 1730, written by the setgid `crontab` binary. root-io's trust rule is unchanged (RootIoGateTest); the provisioner reads the owners
    /// another way, and a name counts only when the file is OWNED by the user it names, which a group writer cannot forge.
    @Test
    void theStockCrontabsDirectoryIsReadAndItsOwnersAreAllowed() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.plant("var/spool/cron/crontabs/backup", "# crontab of backup\n");
        Files.setAttribute(f.root.resolve("var/spool/cron/crontabs"), "unix:mode", 01730);

        var r = f.dry(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<F3 stock crontabs mode 1730: dry rc>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<F3 stock crontabs: allow-list names the owner>>").contains("write /etc/cron.allow, /etc/at.allow: backup root");
    }

    @Test
    void aCrontabFileNotOwnedByTheUserItNamesIsNotAllowed() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.plant("var/spool/cron/crontabs/backup", "# crontab of backup\n");
        f.plant("var/spool/cron/crontabs/mallory", "# planted by a member of group crontab\n");
        f.flagWith("find.owner.mallory", "backup");
        Files.setAttribute(f.root.resolve("var/spool/cron/crontabs"), "unix:mode", 01730);

        var r = f.dry(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<F3 forged crontab name: dry rc>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<F3 forged crontab name is not allowed>>").contains("write /etc/cron.allow, /etc/at.allow: backup root").doesNotContain("mallory");
    }

    /// F4 (EV 03-provision-F4-sshd.txt): OpenSSH 9.6 `sshd -T -C user=temper` prints `authorizedkeysfile /etc/ssh/authorized_keys/%u`, the token unexpanded.
    @Test
    void sshdPrintingThePercentUTokenUnexpandedStillSelectsTheRootOwnedKeyFile() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("sshd.stock");

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<F4 sshd -T prints %%u: live rc>> %s", r.out()).isZero();
    }

    /// F5 (EV 03-provision-checks-r1.txt, check 3/6): `useradd --create-home` on an existing /home/rhx printed "the home directory /home/rhx already exists.
    /// Not copying any file from skel directory into it." and left `drwxr-xr-x 2 root root /home/rhx`. A temper whose home is root-owned cannot clone its mirrors.
    /// [guess: the provisioner refuses before any write, as for every other foreign state; it does not chown a directory whose content it did not make.]
    @Test
    void aHomeDirectoryThatAlreadyExistsIsRefusedBeforeUseraddLeavesItRootOwned() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        Files.createDirectories(f.root.resolve("home/temper"));
        f.tighten();

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<F5 pre-existing home: live rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<F5 pre-existing home: the refusal names the home>>").contains("/home/temper");
        assertThat(f.snapshot()).as("<<F5 pre-existing home: root unchanged>>").isEqualTo(before);
        assertThat(f.traceText()).as("<<F5 pre-existing home: useradd never ran>>").doesNotContain("useradd");
    }

    /// C-V267-R1 1 (invariant): the check passes ONLY when sshd's effective AuthorizedKeysFile for temper is exactly KEY_DIR/temper, every sshd token other than `%u`
    /// (`%U`, `%h`, `%%`, ...) being not-temper's. Probe P1: each line below is what a drop-in could make `sshd -T` print; none selects /etc/ssh/authorized_keys/temper.
    static Stream<String> keyFilesThatAreNotTempersKeyFile() {
        return Stream.of("authorizedkeysfile /etc/ssh/authorized_keys/%U",
                         "authorizedkeysfile /etc/ssh/authorized_keys/%%u",
                         "authorizedkeysfile /etc/ssh/authorized_keys/%h",
                         "authorizedkeysfile /ETC/ssh/authorized_keys/%u",
                         "authorizedkeysfile /etc/ssh/authorized_keys/Temper",
                         "authorizedkeysfile /etc/ssh/Authorized_Keys/%u",
                         "AuthorizedKeysFile /etc/ssh/authorized_keys/%u");
    }

    @ParameterizedTest(name = "sshd -T prints {0}")
    @MethodSource("keyFilesThatAreNotTempersKeyFile")
    void aKeyPathThatIsNotExactlyTheRootOwnedFileOfTemperFailsTheSshdCheck(String printed) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flagWith("sshd.say", printed + "\n");

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<P1 %s: live rc>> %s", printed, r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<P1 %s: the sshd check says why>>", printed).contains("sshd -T does not select");
    }

    /// m08 (C-V267-R1 3): a crontab counts only when its owner IS the name (`rootx` owned by `root` merely extends its owner's name).
    @Test
    void aCrontabWhoseNameOnlyExtendsItsOwnersNameIsNotAllowed() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.plant("var/spool/cron/crontabs/backup", "# crontab of backup\n");
        f.plant("var/spool/cron/crontabs/rootx", "# a crontab named after root, owned by root\n");
        f.flagWith("find.owner.rootx", "root");

        var r = f.dry(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<F3 rootx owned by root: dry rc>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<F3 rootx owned by root is not allowed>>").contains("write /etc/cron.allow, /etc/at.allow: backup root").doesNotContain("rootx");
    }

    /// m22 (C-V267-R1 3): `/home` exists and holds other homes, temper's own is absent: useradd creates it, the run is not refused.
    @Test
    void aHomeParentThatExistsWithoutTempersHomeIsNoReasonToRefuse() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        Files.createDirectories(f.root.resolve("home/rhx"));
        f.tighten();

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<F5 /home present, temper home absent: live rc>> %s", r.out()).isZero();
        assertThat(f.root.resolve("home/temper")).as("<<F5 temper home created by useradd>>").isDirectory();
    }

    /// The tool-map check below skips the fake `sudo`: it is a tool of the S3 reader (its own DRIFT_BIN, PATH = the tool dir alone), never one the provisioner runs.
    /// That skip is true only while no sudo call carries the provisioner's own fixed PATH: a provisioner that ran sudo would call it with FIXED_PATH.
    @Test
    void theFakeSudoIsCalledByTheReaderAloneNeverByTheProvisioner() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitRealDriftRead();
        f.sudoer("owner", 1001);
        f.sudoer("bob", 1002);
        f.live(ProvisionFixture.SCRIPT);

        var calls = Files.readAllLines(work.resolve("sudo-calls.log"));

        assertThat(calls).as("<<sudo the reader asked sudo>>").isNotEmpty();
        assertThat(calls).as("<<sudo only the reader called it: PATH is the tool dir alone>>").allMatch(l -> l.endsWith(" PATH=" + f.tools));
    }

    /// m02 (C-V267-R1 3): every other test hands the script its own tools dir, so REAL_TOOLS (the map a real host runs) was never read. Each tool the fixture fakes (the
    /// set the script runs) must resolve through the production map to an absolute path under the fixed PATH.
    @Test
    void everyToolTheProvisionerRunsResolvesThroughTheProductionToolMap() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var names = new java.util.ArrayList<String>();

        try (var list = Files.list(f.tools)) {
            // `sudo` is a tool of the S3 reader (drift-read looks it up in its own DRIFT_BIN), never one the provisioner runs: it has no REAL_TOOLS entry
            list.map(p -> p.getFileName().toString()).filter(n -> !n.equals("sudo")).sorted().forEach(names::add);
        }

        var py = """
                import importlib.machinery as m, importlib.util as u, sys, os
                l = m.SourceFileLoader("tp", sys.argv[1]); s = u.spec_from_loader("tp", l); mod = u.module_from_spec(s); l.exec_module(mod)
                class A: root = "/"; tools = None; seam_anchor = None; seam_uid = "0"
                c = mod.Ctx(A())
                bad = []
                for n in sys.argv[2:]:
                    try: p = c.tool(n)
                    except KeyError: bad.append(n + ": absent"); continue
                    if os.path.dirname(p) not in mod.FIXED_PATH.split(":"): bad.append(n + ": " + p)
                print("bad=" + ",".join(bad))
                """;
        // -B: importing the script must not leave a __pycache__ .pyc beside it in the real tree, where RootIoGateTest would read it as text (bb5o-green2: MalformedInputException)
        var cmd = new java.util.ArrayList<>(java.util.List.of("python3", "-I", "-B", "-c", py, ProvisionFixture.SCRIPT.toString()));

        cmd.addAll(names);

        var pr = HermeticProcess.start(new ProcessBuilder(cmd).redirectErrorStream(true));
        var out = new String(pr.getInputStream().readAllBytes());

        assertThat(pr.waitFor()).as("<<m02 python rc>> %s", out).isZero();
        assertThat(names).as("<<m02 the fixture fakes tools>>").isNotEmpty();
        assertThat(ProvisionFixture.SCRIPT.resolveSibling("__pycache__")).as("<<m02 the import left no bytecode in the real tree>>").doesNotExist();
        assertThat(out.strip()).as("<<m02 tools missing from REAL_TOOLS>>").isEqualTo("bad=");
    }

    /// v267a probe P1: sshd -T on stock OpenSSH 9.6 prints %U (numeric uid) verbatim (cloudbb-12 probe); sshd then reads /etc/ssh/authorized_keys/<uid>, not temper's key file.
    @Test
    void probeP1_upperUTokenIsNotTemperKeyFile() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("sshd.upperU");

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<P1 sshd selects %%U: live rc must be non-zero>> %s", r.out()).isNotZero();
    }

    /// v267a control C1: %%u (a literal %u file name) must not read as temper's key file; shows the Failed path is reachable.
    @Test
    void probeC1_escapedPercentIsNotTemperKeyFile() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("sshd.pctpct");

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<C1 sshd selects %%%%u: live rc must be non-zero>> %s", r.out()).isNotZero();
    }
}
