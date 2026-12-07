package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// C-R1-STOCK (CTO 2026-12-07): "do not merge a provisioner that fails on the target OS". Each test feeds a fake what the real stock Ubuntu 24.04 host
/// r1 (apt 2.8.4, systemd 255, OpenSSH 9.6) printed or held, quoted from ~/temper-wt/rehearsal/2026-12-07-staged/ (EV), and asks for the run a stock host needs.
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
}
