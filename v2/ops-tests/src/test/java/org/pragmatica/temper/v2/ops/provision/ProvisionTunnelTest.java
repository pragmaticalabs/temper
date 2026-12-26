package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.assertj.core.api.Assertions.assertThat;


/// `temper-provision --tunnel-key FILE` (INSTALL T2, C-INSTALL-TUNNEL): the one writer of `/etc/ssh/authorized_keys/temper` and of the `Match User temper` drop-in
/// adds the tunnel key's restricted line and the ClientAlive lines. The sshd behaviour of that line is `TunnelSshdTest`'s, against a real sshd.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class ProvisionTunnelTest {
    static final String TUNNEL_KEY = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAItunnelkeytunnelkeytunnelkeytunnelkey tunnel@bigboy";
    static final String LINE = "restrict,port-forwarding,permitlisten=\"127.0.0.1:8443\",command=\"/usr/sbin/nologin\" " + TUNNEL_KEY;
    static final String DROPIN = "Match User temper\nAuthorizedKeysFile /etc/ssh/authorized_keys/%u\nClientAliveInterval 15\nClientAliveCountMax 3\nAllowTcpForwarding remote\nAllowStreamLocalForwarding no\nPermitTunnel no\nPermitUserRC no\n";

    @TempDir
    Path work;

    private ProvisionFixture fx() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.plant("tunnel.pub", TUNNEL_KEY + "\n");

        return f;
    }

    @Test
    void theTunnelKeyLandsAsOneRestrictedLineAfterTheLoginKey() throws Exception {
        var f = fx();
        var r = f.provision(ProvisionFixture.SCRIPT, "--live", "--tunnel-key", "/tunnel.pub");

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(Files.readString(f.root.resolve("etc/ssh/authorized_keys/temper"))).isEqualTo(ProvisionFixture.KEY + "\n" + LINE + "\n");
        assertThat(Files.readString(f.root.resolve("etc/ssh/sshd_config.d/90-temper-login.conf"))).isEqualTo(DROPIN);
    }

    @Test
    void withoutTheFlagTheKeyFileHoldsOnlyTheLoginKeyAndTheDropInStillCarriesClientAlive() throws Exception {
        var f = fx();
        var r = f.provision(ProvisionFixture.SCRIPT, "--live");

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(Files.readString(f.root.resolve("etc/ssh/authorized_keys/temper"))).isEqualTo(ProvisionFixture.KEY + "\n");
        assertThat(Files.readString(f.root.resolve("etc/ssh/sshd_config.d/90-temper-login.conf"))).isEqualTo(DROPIN);
    }

    @Test
    void aSecondRunSkipsTheLoginKeyStepAndChangesNothing() throws Exception {
        var f = fx();

        assertThat(f.provision(ProvisionFixture.SCRIPT, "--live", "--tunnel-key", "/tunnel.pub").rc()).isZero();

        var before = f.snapshot();
        var r = f.provision(ProvisionFixture.SCRIPT, "--live", "--tunnel-key", "/tunnel.pub");

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out()).containsPattern("plan login-key\\s+SKIP");
        assertThat(f.snapshot()).isEqualTo(before);
    }

    @Test
    void aKeyFileWithAnythingButOneBarePublicKeyLineIsRefusedBeforeAnyWrite() throws Exception {
        var f = fx();
        var before = f.snapshot();

        for (var bad : new String[] {"command=\"/bin/sh\" " + TUNNEL_KEY + "\n", "restrict,permitopen=\"*:*\" " + TUNNEL_KEY + "\n", TUNNEL_KEY + "\n" + TUNNEL_KEY + "\n", "garbage\n",
                                     ProvisionFixture.KEY + "\n", "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIaether aether@bigboy\n"}) {
            f.plant("tunnel.pub", bad);

            var r = f.provision(ProvisionFixture.SCRIPT, "--live", "--tunnel-key", "/tunnel.pub");

            assertThat(r.rc()).as("<<%s>> %s", bad, r.out()).isEqualTo(3);
            assertThat(r.out()).contains("REFUSED").contains("nothing was written");
        }

        f.plant("tunnel.pub", TUNNEL_KEY + "\n");
        f.root.resolve("tunnel.pub").toFile().delete();

        var missing = f.provision(ProvisionFixture.SCRIPT, "--live", "--tunnel-key", "/tunnel.pub");

        assertThat(missing.rc()).as(missing.out()).isEqualTo(3);

        var gone = f.snapshot();

        gone.remove("tunnel.pub");
        before.remove("tunnel.pub");
        assertThat(gone).isEqualTo(before);
    }

    @Test
    void aHostProvisionedWithoutTheTunnelKeyIsRefusedWhenTheFlagComesLater() throws Exception {
        var f = fx();

        assertThat(f.provision(ProvisionFixture.SCRIPT, "--live").rc()).isZero();

        var r = f.provision(ProvisionFixture.SCRIPT, "--live", "--tunnel-key", "/tunnel.pub");

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("differs");
    }

    /// C-V275-R1 item 8: the entry-points row for the tunnel's login quotes the options the provisioner writes, byte for byte.
    @Test
    void theEntryPointsRowQuotesTheOptionsTheProvisionerWrites() throws Exception {
        var f = fx();

        assertThat(f.provision(ProvisionFixture.SCRIPT, "--live", "--tunnel-key", "/tunnel.pub").rc()).isZero();

        var written = Files.readString(f.root.resolve("etc/ssh/authorized_keys/temper")).lines().filter(l -> l.endsWith(TUNNEL_KEY)).findFirst().orElseThrow();
        var options = written.substring(0, written.length() - TUNNEL_KEY.length() - 1);
        var rows = Files.readString(Path.of("..", "..", "ops", "v2", "gate", "rows", "entry-points.rows").toAbsolutePath().normalize());

        assertThat(rows).as("the tunnel-login row quotes the written options").contains("`authorized_keys` `" + options + "`");
    }
}
