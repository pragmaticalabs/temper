package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// `temper-install tunnel <host> <hostkey-line>` (INSTALL T1, C-INSTALL-TUNNEL) against a fake host: the unit template, the alias map, the pinned host key.
class TunnelInstallTest {
    @TempDir
    Path work;

    private TunnelFixture fx() throws Exception {
        return new TunnelFixture(work);
    }

    @Test
    void freshLiveRunWritesTheTemplateTheAliasMapAndTheHostKeyAndEnablesNothing() throws Exception {
        var fx = fx();
        var r = fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY, "--address", "2.31.0.9");

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out()).contains("DONE tunnel");
        assertThat(fx.file(TunnelFixture.CONF)).contains("Host cloudbb-9\n    HostName 2.31.0.9\n    HostKeyAlias cloudbb-9\n");
        assertThat(fx.file(TunnelFixture.KNOWN)).isEqualTo("cloudbb-9 " + TunnelFixture.HOSTKEY + "\n");
        assertThat(Files.getPosixFilePermissions(fx.root.resolve(TunnelFixture.UNIT))).isEqualTo(PosixFilePermissions.fromString("rw-r--r--"));

        var t = fx.traceText();

        assertThat(t).contains("daemon-reload");
        assertThat(t).as("installed disabled: nothing enables or starts the unit").doesNotContain("enable").doesNotContain("start");
    }

    @Test
    void theUnitCarriesTheDesignArgvAndTheLockedDownService() throws Exception {
        var fx = fx();

        assertThat(fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY).rc()).isZero();

        var u = fx.file(TunnelFixture.UNIT);

        assertThat(u).contains("User=temper\n", "NoNewPrivileges=yes\n", "EnvironmentFile=/etc/temper/tunnel.env\n", "Restart=always\n", "RestartSec=5\n");
        assertThat(u).contains("-F /etc/temper/tunnel-ssh.conf", "-R 127.0.0.1:8443:127.0.0.1:8443", "ExitOnForwardFailure=yes", "ServerAliveInterval=15",
                               "ServerAliveCountMax=3", "ControlMaster=no", "ControlPath=none", "-i /etc/temper/tunnel-key", "temper@%i");
        assertThat(u).contains("StrictHostKeyChecking=yes", "UserKnownHostsFile=/etc/temper/known_hosts", "BatchMode=yes");
        assertThat(u).contains("X-API-Key", "/api/v1/hosts/%i/tunnel").doesNotContain(TunnelFixture.CANARY);
    }

    // C-V268-R1 (b): the unit refuses to start on a controller key set that fails the check, as root (`+`), before it posts or dials anything.
    @Test
    void theUnitRunsTheKeysCheckAsRootBeforeAnythingElse() throws Exception {
        var fx = fx();

        assertThat(fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY).rc()).isZero();

        var u = fx.file(TunnelFixture.UNIT);
        var check = "ExecStartPre=+/usr/local/lib/temper-v2/install/temper-keys check controller\n";

        assertThat(u).contains(check);
        assertThat(u.indexOf(check)).as("the check is the first start step").isLessThan(u.indexOf("ExecStartPre=-")).isLessThan(u.indexOf("ExecStart=/"));
        assertThat(fx.traceText()).as("the installer ran the same check").contains("temper-keys check controller");
    }

    @Test
    void aFailingKeysCheckRefusesTheInstall() throws Exception {
        var fx = fx();

        fx.flag("keys.fail");
        refused("keys check fails", fx, "cloudbb-9", TunnelFixture.HOSTKEY);
        assertThat(fx.tunnel(false, "cloudbb-9", TunnelFixture.HOSTKEY).out()).as("the dry run refuses too").contains("REFUSE");
    }

    /// C-V275-R1 N6: the check that exits 0 with only stderr output is UNREADABLE (root-io), which the installer turns into a REFUSE before the first write.
    @Test
    void aKeysCheckThatExitsZeroWithOnlyStderrIsRefusedAsUnreadable() throws Exception {
        var fx = fx();

        fx.flag("keys.stderronly");
        refusedBy("keys check stderr only", "UNREADABLE", fx, "cloudbb-9", TunnelFixture.HOSTKEY);
        refused("keys check stderr only leaves the host untouched", fx, "cloudbb-9", TunnelFixture.HOSTKEY);
    }

    // G12: a down controller (or a 404 for a host with no row) must not stop the transport; the failure stays visible in the journal.
    @Test
    void thePostsCannotStopTheTransportAndTheirFailuresAreJournaled() throws Exception {
        var fx = fx();

        assertThat(fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY).rc()).isZero();

        var u = fx.file(TunnelFixture.UNIT);

        assertThat(u).containsPattern("(?m)^ExecStartPre=-/bin/sh -c '.*--data starting ");
        assertThat(u).containsPattern("(?m)^ExecStopPost=-/bin/sh -c '.*--data \"down\\(\\$\\$SERVICE_RESULT\\)\" ");
        assertThat(u.lines().filter(l -> l.startsWith("ExecStartPre=-") || l.startsWith("ExecStopPost=")).toList()).hasSize(2).allMatch(l -> l.contains("curl -fsS"));
        assertThat(u).as("the key goes in through the environment, never an argv a `ps` shows").contains("$$TEMPER_TUNNEL_KEY").doesNotContain("${TEMPER_TUNNEL_KEY}");
    }

    @Test
    void dryRunWritesNothing() throws Exception {
        var fx = fx();
        var before = fx.snapshot();
        var r = fx.tunnel(false, "cloudbb-9", TunnelFixture.HOSTKEY);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out()).contains("DRY: nothing written").containsPattern("plan unit\\s+DO");
        assertThat(fx.snapshot()).isEqualTo(before);
        assertThat(fx.traceText()).doesNotContain("daemon-reload");
    }

    @Test
    void secondRunSkipsEveryStepAndChangesNothing() throws Exception {
        var fx = fx();

        assertThat(fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY).rc()).isZero();

        var before = fx.snapshot();
        var r = fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out()).doesNotContain("act ").containsPattern("plan unit\\s+SKIP").containsPattern("plan ssh-conf\\s+SKIP").containsPattern("plan known-hosts\\s+SKIP");
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    // G9: one writer of the alias map; a second host adds its block and never disturbs the first.
    @Test
    void aSecondHostAddsItsBlocksAndKeepsTheFirst() throws Exception {
        var fx = fx();

        assertThat(fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY, "--address", "2.31.0.9").rc()).isZero();

        var unit = fx.file(TunnelFixture.UNIT);
        var r = fx.tunnel(true, "cloudbb-10", TunnelFixture.HOSTKEY2, "--address", "2.31.0.10");

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(fx.file(TunnelFixture.CONF)).contains("Host cloudbb-9\n    HostName 2.31.0.9\n", "Host cloudbb-10\n    HostName 2.31.0.10\n");
        assertThat(fx.file(TunnelFixture.KNOWN)).isEqualTo("cloudbb-9 " + TunnelFixture.HOSTKEY + "\ncloudbb-10 " + TunnelFixture.HOSTKEY2 + "\n");
        assertThat(fx.file(TunnelFixture.UNIT)).isEqualTo(unit);
    }

    @Test
    void aHostWithoutAnAddressMapsToItsOwnName() throws Exception {
        var fx = fx();

        assertThat(fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY).rc()).isZero();
        assertThat(fx.file(TunnelFixture.CONF)).contains("Host cloudbb-9\n    HostName cloudbb-9\n");
    }

    private void refused(String label, TunnelFixture fx, String host, String hostKey, String... extra) throws Exception {
        var before = fx.snapshot();
        var traceBefore = fx.traceText();
        var r = fx.tunnel(true, host, hostKey, extra);

        assertThat(r.rc()).as("<<%s>> %s", label, r.out()).isEqualTo(3);
        assertThat(r.out()).as(label).contains("REFUSED").contains("nothing was written");
        assertThat(fx.snapshot()).as("%s leaves the host byte-identical", label).isEqualTo(before);
        assertThat(fx.traceText().substring(traceBefore.length()).lines().filter(l -> !l.startsWith("systemctl show ") && !l.startsWith("temper-keys check ")).toList())
                .as("%s: the refused run's trace delta holds only read lines (systemctl show, temper-keys check)", label).isEmpty();
    }

    @Test
    void aMissingTunnelEnvIsRefused() throws Exception {
        var fx = fx();

        fx.remove(TunnelFixture.ENV);
        refused("no tunnel.env", fx, "cloudbb-9", TunnelFixture.HOSTKEY);
    }

    @Test
    void aReadableTunnelEnvIsRefused() throws Exception {
        var fx = fx();

        fx.chmod(TunnelFixture.ENV, "rw-r--r--");
        refused("tunnel.env 0644", fx, "cloudbb-9", TunnelFixture.HOSTKEY);
    }

    @Test
    void aWorldReadableTunnelKeyIsRefused() throws Exception {
        var fx = fx();

        fx.chmod(TunnelFixture.KEYFILE, "rw-r--r--");
        refused("tunnel-key 0644", fx, "cloudbb-9", TunnelFixture.HOSTKEY);
    }

    @Test
    void aMissingTunnelKeyIsRefused() throws Exception {
        var fx = fx();

        fx.remove(TunnelFixture.KEYFILE);
        refused("no tunnel-key", fx, "cloudbb-9", TunnelFixture.HOSTKEY);
    }

    @Test
    void aChangedHostKeyIsNeverOverwritten() throws Exception {
        var fx = fx();

        assertThat(fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY).rc()).isZero();
        refused("host key changed", fx, "cloudbb-9", TunnelFixture.HOSTKEY2);
    }

    @Test
    void aHostAlreadyMappedToAnotherAddressIsRefused() throws Exception {
        var fx = fx();

        assertThat(fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY, "--address", "2.31.0.9").rc()).isZero();
        refused("address changed", fx, "cloudbb-9", TunnelFixture.HOSTKEY, "--address", "2.31.0.99");
    }

    @Test
    void aForeignUnitFileIsRefused() throws Exception {
        var fx = fx();

        fx.write(TunnelFixture.UNIT, "[Service]\nExecStart=/bin/true\n", "rw-r--r--");
        refused("foreign unit", fx, "cloudbb-9", TunnelFixture.HOSTKEY);
    }

    @Test
    void aHostKeyLineThatIsNotOneBareKeyIsRefusedAsUsage() throws Exception {
        var fx = fx();
        var before = fx.snapshot();

        for (var bad : List.of("cloudbb-9 " + TunnelFixture.HOSTKEY, "@cert-authority * " + TunnelFixture.HOSTKEY, "command=\"x\" " + TunnelFixture.HOSTKEY, "not-a-key",
                               TunnelFixture.HOSTKEY + "\nssh-rsa AAAA")) {
            var r = fx.tunnel(true, "cloudbb-9", bad);

            assertThat(r.rc()).as("<<%s>> %s", bad, r.out()).isEqualTo(2);
        }

        assertThat(fx.tunnel(true, "bad host", TunnelFixture.HOSTKEY).rc()).isEqualTo(2);
        assertThat(fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY, "--address", "x;y").rc()).isEqualTo(2);
        assertThat(fx.snapshot()).isEqualTo(before);
    }
    // ---- C-V275-R1 item 9: every refusal is asserted by its message and rc, not by a rc alone; the unit's identity and direction are pinned ----

    private void refusedBy(String label, String message, TunnelFixture fx, String host, String hostKey, String... extra) throws Exception {
        var r = fx.tunnel(true, host, hostKey, extra);

        assertThat(r.rc()).as("<<%s>> %s", label, r.out()).isEqualTo(3);
        assertThat(r.out()).as("%s names its cause", label).contains("REFUSE").contains(message);
    }

    @Test
    void anUnreadableTunnelKeyIsRefusedAsUnreadableNamingThePath() throws Exception {
        var fx = fx();

        fx.chmod(TunnelFixture.KEYFILE, "---------");
        refusedBy("tunnel-key 0000", "read --mode /" + TunnelFixture.KEYFILE + ": root-io rc 11: UNREADABLE", fx, "cloudbb-9", TunnelFixture.HOSTKEY);
    }

    @Test
    void aMissingTunnelKeyIsRefusedNamingThePathAndTheKeyLane() throws Exception {
        var fx = fx();

        fx.remove(TunnelFixture.KEYFILE);
        refusedBy("no tunnel-key", "/etc/temper/tunnel-key is absent: lane-keys' key placement comes first", fx, "cloudbb-9", TunnelFixture.HOSTKEY);
    }

    @Test
    void aChangedHostKeyAndAChangedAddressAreRefusedNamingTheFileAndTheHost() throws Exception {
        var fx = fx();

        assertThat(fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY, "--address", "2.31.0.9").rc()).isZero();
        refusedBy("host key changed", "/etc/temper/known_hosts already holds a different entry for cloudbb-9: it is never overwritten here", fx, "cloudbb-9", TunnelFixture.HOSTKEY2,
                  "--address", "2.31.0.9");
        refusedBy("address changed", "/etc/temper/tunnel-ssh.conf already holds a different entry for cloudbb-9: it is never overwritten here", fx, "cloudbb-9", TunnelFixture.HOSTKEY,
                  "--address", "2.31.0.99");
    }

    @Test
    void aSharedFileWithTheWrongModeIsRefusedNamingTheModeAndTheOwner() throws Exception {
        var fx = fx();

        assertThat(fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY).rc()).isZero();
        fx.chmod(TunnelFixture.KNOWN, "rw-------");
        refusedBy("known_hosts 0600", "/etc/temper/known_hosts is owned by uid", fx, "cloudbb-9", TunnelFixture.HOSTKEY);
        refusedBy("known_hosts 0600 mode", "with mode 600 (want the trusted uid, 0644)", fx, "cloudbb-10", TunnelFixture.HOSTKEY2);
    }

    @Test
    void theUsageErrorsNameTheirArgument() throws Exception {
        var fx = fx();
        var key = fx.tunnel(true, "cloudbb-9", "not-a-key");
        var host = fx.tunnel(true, "bad host", TunnelFixture.HOSTKEY);
        var addr = fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY, "--address", "x;y");

        assertThat(key.out()).contains("hostkey is exactly one bare public key");
        assertThat(host.out()).contains("host is an id token; --address a host name or address");
        assertThat(addr.out()).contains("host is an id token; --address a host name or address");
        assertThat(java.util.List.of(key.rc(), host.rc(), addr.rc())).containsOnly(2);
    }

    /// The unit's identity and direction: uid temper, no privilege gain, and exactly one forward, a REMOTE one with the same loopback endpoint on both sides.
    @Test
    void theUnitRunsAsTemperWithNoNewPrivilegesAndForwardsOnlyRemoteWithMatchingEndpoints() throws Exception {
        var fx = fx();

        assertThat(fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY).rc()).isZero();

        var lines = fx.file(TunnelFixture.UNIT).lines().toList();
        var exec = lines.stream().filter(l -> l.startsWith("ExecStart=")).toList();

        assertThat(lines).contains("User=temper", "NoNewPrivileges=yes");
        assertThat(exec).hasSize(1);

        var words = java.util.Arrays.asList(exec.get(0).split(" "));

        assertThat(words).containsOnlyOnce("-R").doesNotContain("-L", "-D", "-W");
        assertThat(words.get(words.indexOf("-R") + 1)).isEqualTo("127.0.0.1:8443:127.0.0.1:8443");
    }
}
