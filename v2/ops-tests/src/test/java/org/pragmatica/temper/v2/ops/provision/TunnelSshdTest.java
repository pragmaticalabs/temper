package org.pragmatica.temper.v2.ops.provision;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;


/// The refusal test of C-INSTALL-TUNNEL: the tunnel key permits only the forward. The `authorized_keys` file and the `Match User temper` drop-in are what
/// `temper-provision --tunnel-key` WROTE, served by a REAL unprivileged sshd (`/usr/sbin/sshd -D -e -f`, a temp host key, a high port): the Match block's user is
/// the test's own user and its key path the temp file (an unprivileged sshd authenticates only its own user), and the forwarded port 8443 is replaced by a free
/// one in the tunnel line (a shared build host may hold 8443). Every other byte is the provisioner's. Baseline sshd_config is permissive (X11, agent, TTY, TCP and
/// stream-local forwarding all yes), so each refusal below is the KEY's or the drop-in's, never the default's. A missing sshd or ssh-keygen FAILS the test.
/// The one forward that works is `-R 127.0.0.1:<port>`; a `-L` to the same port stays allowed by design (it reaches only what `-R` already exposes).
class TunnelSshdTest {
    static final Path SSHD = Path.of("/usr/sbin/sshd");
    static final Path SSH = Path.of("/usr/bin/ssh");
    static final Path KEYGEN = Path.of("/usr/bin/ssh-keygen");
    static final Path AGENT = Path.of("/usr/bin/ssh-agent");

    @TempDir
    Path work;

    private final List<Process> started = new ArrayList<>();

    @AfterEach
    void stop() {
        started.forEach(Process::destroyForcibly);
    }

    private static int freePort() throws IOException {
        try (var s = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }

    private Process spawn(List<String> command, Map<String, String> env, Path out) throws IOException {
        var b = HermeticProcess.cleared(HermeticProcess.builder(command));

        b.environment().put("PATH", "/usr/bin:/bin");
        b.environment().put("HOME", work.toString());
        b.environment().putAll(env);
        b.redirectErrorStream(true);
        b.redirectOutput(out.toFile());

        var p = b.start();

        started.add(p);

        return p;
    }

    private static String text(Path p) throws IOException {
        return Files.exists(p) ? Files.readString(p, StandardCharsets.UTF_8) : "";
    }

    /// The provisioner's output served by a real sshd. `agentSock` is a running ssh-agent's socket.
    final class Rig {
        final int port = freePort();
        final int fwd = freePort();
        final Path clientKey = work.resolve("tunnel-key");
        final Path loginKey = work.resolve("login-key");
        final Path sshdLog = work.resolve("sshd.log");
        final Path agentSock = work.resolve("agent.sock");
        final String user = System.getProperty("user.name");
        int seq;

        Rig() throws Exception {
            for (var tool : List.of(SSHD, SSH, KEYGEN, AGENT)) {
                assertThat(Files.isExecutable(tool)).as("%s is needed: a fake would prove nothing about sshd", tool).isTrue();
            }

            run(List.of(KEYGEN.toString(), "-q", "-t", "ed25519", "-C", "tunnel-test", "-N", "", "-f", clientKey.toString()));
            run(List.of(KEYGEN.toString(), "-q", "-t", "ed25519", "-C", "login-test", "-N", "", "-f", loginKey.toString()));
            run(List.of(KEYGEN.toString(), "-q", "-t", "ed25519", "-N", "", "-f", work.resolve("host-key").toString()));

            var f = ProvisionScenarios.fresh(work.resolve("fx"));

            f.plant("tunnel.pub", Files.readString(work.resolve("tunnel-key.pub")));
            f.plant("login.pub", Files.readString(work.resolve("login-key.pub")));

            var r = f.provision(ProvisionFixture.SCRIPT, "--live", "--tunnel-key", "/tunnel.pub");

            assertThat(r.rc()).as(r.out()).isZero();

            var keys = Files.readString(f.root.resolve("etc/ssh/authorized_keys/temper"));
            var dropin = Files.readString(f.root.resolve("etc/ssh/sshd_config.d/90-temper-login.conf"));

            assertThat(keys).contains("permitlisten=\"127.0.0.1:8443\"", "permitopen=\"127.0.0.1:8443\"");

            var ak = work.resolve("authorized_keys.test");

            Files.writeString(ak, keys.replace("127.0.0.1:8443", "127.0.0.1:" + fwd));

            var match = dropin.replace("Match User temper", "Match User " + user).replace("/etc/ssh/authorized_keys/%u", ak.toString());
            var conf = "Port " + port + "\nListenAddress 127.0.0.1\nHostKey " + work.resolve("host-key") + "\nPidFile " + work.resolve("sshd.pid")
                       + "\nUsePAM no\nPasswordAuthentication no\nKbdInteractiveAuthentication no\nPubkeyAuthentication yes\nStrictModes no\nX11Forwarding yes"
                       + "\nAllowAgentForwarding yes\nAllowTcpForwarding yes\nAllowStreamLocalForwarding yes\nPermitTTY yes\nLogLevel DEBUG1\n" + match;

            Files.writeString(work.resolve("sshd.conf"), conf);
            spawn(List.of(SSHD.toString(), "-D", "-e", "-f", work.resolve("sshd.conf").toString()), Map.of(), sshdLog);
            spawn(List.of(AGENT.toString(), "-D", "-a", agentSock.toString()), Map.of(), work.resolve("agent.out"));
            await(() -> listening(port), "sshd listening: " + text(sshdLog));
        }

        private void run(List<String> command) throws Exception {
            var p = spawn(command, Map.of(), work.resolve("tool.out"));

            assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(p.exitValue()).as(text(work.resolve("tool.out"))).isZero();
        }

        List<String> ssh(String... args) {
            return sshWith(clientKey, args);
        }

        List<String> sshWith(Path key, String... args) {
            var c = new ArrayList<String>(List.of(SSH.toString(), "-F", "/dev/null", "-i", key.toString(), "-o", "IdentitiesOnly=yes", "-o", "StrictHostKeyChecking=no", "-o",
                                                  "UserKnownHostsFile=/dev/null", "-o", "BatchMode=yes", "-o", "ConnectTimeout=10", "-p", String.valueOf(port)));

            c.addAll(List.of(args));
            c.add(user + "@127.0.0.1");

            return c;
        }

        /// ssh with args then the command words; returns (exit, output)
        Result session(List<String> args, String... remote) throws Exception {
            var all = ssh(args.toArray(new String[0]));

            all.addAll(List.of(remote));

            var out = work.resolve("c" + (seq++) + ".out");
            var p = spawn(all, Map.of("DISPLAY", "localhost:0", "SSH_AUTH_SOCK", agentSock.toString()), out);

            assertThat(p.waitFor(30, TimeUnit.SECONDS)).as("ssh session ended").isTrue();

            return new Result(p.exitValue(), text(out));
        }

        /// A forward-only ssh (`-N`); the caller destroys nothing: @AfterEach does.
        Fwd forward(String... args) throws Exception {
            return forwardWith(clientKey, args);
        }

        /// the same, with the LOGIN key: the drop-in's sshd_config lines apply to it, the tunnel line's options do not
        Fwd forwardWith(Path key, String... args) throws Exception {
            var all = sshWith(key, args);

            all.add(all.size() - 1, "-N");
            all.add(all.size() - 1, "-o");
            all.add(all.size() - 1, "ExitOnForwardFailure=yes");

            var out = work.resolve("f" + (seq++) + ".out");

            return new Fwd(spawn(all, Map.of(), out), out);
        }
    }

    record Result(int rc, String out) {}

    record Fwd(Process p, Path out) {
        boolean exitedWithin(int seconds) throws InterruptedException {
            return p.waitFor(seconds, TimeUnit.SECONDS);
        }
    }

    interface Check {
        boolean ok() throws Exception;
    }

    static void await(Check c, String what) throws Exception {
        var end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);

        while (System.nanoTime() < end) {
            if (c.ok()) {
                return;
            }

            Thread.sleep(100);
        }

        throw new AssertionError("timed out waiting for " + what);
    }

    static boolean listening(int port) {
        try (var s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 500);

            return true;
        } catch (IOException e) {
            return false;
        }
    }

    // ---- the one thing the key is for ----

    @Test
    void theForwardOfTheControllerPortWorks() throws Exception {
        var rig = new Rig();
        var f = rig.forward("-R", "127.0.0.1:" + rig.fwd + ":127.0.0.1:" + rig.fwd);

        await(() -> listening(rig.fwd), "the remote listener on 127.0.0.1:" + rig.fwd + "; ssh said: " + text(f.out()) + " sshd said: " + text(rig.sshdLog));
        assertThat(f.p().isAlive()).as(text(f.out())).isTrue();
    }

    // ---- everything else is refused ----

    private void remoteRefused(String spec, String label) throws Exception {
        var rig = new Rig();
        var f = rig.forward("-R", spec.replace("PORT", String.valueOf(rig.fwd)).replace("OTHER", String.valueOf(rig.fwd + 1)).replace("SOCK", work.resolve("r.sock").toString()));

        assertThat(f.exitedWithin(15)).as("%s: ssh must give up, not keep a forward: %s", label, text(f.out())).isTrue();
        assertThat(f.p().exitValue()).as(label).isNotZero();
        assertThat(text(f.out())).as(label).contains("remote port forwarding failed");
    }

    @Test
    void aRemoteForwardOnAnotherPortIsRefused() throws Exception {
        remoteRefused("127.0.0.1:OTHER:127.0.0.1:PORT", "other port");
    }

    @Test
    void aRemoteForwardOnAnotherAddressIsRefused() throws Exception {
        remoteRefused("0.0.0.0:PORT:127.0.0.1:PORT", "other address");
    }

    @Test
    void aRemoteForwardWithNoAddressIsRefused() throws Exception {
        remoteRefused("PORT:127.0.0.1:PORT", "default listen address");
    }

    @Test
    void aRemoteForwardOfAUnixSocketIsRefused() throws Exception {
        remoteRefused("SOCK:127.0.0.1:PORT", "unix socket listener");
    }

    @Test
    void aLocalForwardToAnotherPortReachesNothing() throws Exception {
        var rig = new Rig();

        try (var target = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            target.setSoTimeout(3000);

            var lp = freePort();
            var f = rig.forward("-L", "127.0.0.1:" + lp + ":127.0.0.1:" + target.getLocalPort());

            await(() -> listening(lp), "the local listener; ssh said: " + text(f.out()));

            try (var s = new Socket("127.0.0.1", lp)) {
                s.getOutputStream().write('x');
                s.setSoTimeout(5000);
                s.getInputStream().read();
            } catch (IOException ignored) {
                // a refused channel closes the connection
            }

            assertThatNever(target);
            await(() -> text(f.out()).contains("administratively prohibited"), "ssh reporting the refused channel: " + text(f.out()));
        }
    }

    @Test
    void aDynamicForwardReachesNothing() throws Exception {
        var rig = new Rig();

        try (var target = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            target.setSoTimeout(3000);

            var dp = freePort();
            var f = rig.forward("-D", "127.0.0.1:" + dp);

            await(() -> listening(dp), "the SOCKS listener; ssh said: " + text(f.out()));

            try (var s = new Socket("127.0.0.1", dp)) {
                s.setSoTimeout(5000);

                var o = s.getOutputStream();
                var in = s.getInputStream();

                o.write(new byte[] {5, 1, 0});
                o.flush();
                in.readNBytes(2);

                var port = target.getLocalPort();

                o.write(new byte[] {5, 1, 0, 1, 127, 0, 0, 1, (byte) (port >> 8), (byte) port});
                o.flush();
                in.readNBytes(10);
            } catch (IOException ignored) {
                // a refused channel closes the connection
            }

            assertThatNever(target);
            await(() -> text(f.out()).contains("administratively prohibited"), "ssh reporting the refused channel: " + text(f.out()));
        }
    }

    @Test
    void aLocalForwardToAUnixSocketReachesNothing() throws Exception {
        var rig = new Rig();
        var sock = Path.of(work.toString(), "t.sock");

        try (var target = ServerSocketChannel.open(StandardProtocolFamily.UNIX)) {
            target.bind(UnixDomainSocketAddress.of(sock));
            target.configureBlocking(false);

            var lp = freePort();
            var f = rig.forward("-L", "127.0.0.1:" + lp + ":" + sock);

            await(() -> listening(lp), "the local listener; ssh said: " + text(f.out()));

            try (var s = new Socket("127.0.0.1", lp)) {
                s.getOutputStream().write('x');
                s.setSoTimeout(5000);
                s.getInputStream().read();
            } catch (IOException ignored) {
                // a refused channel closes the connection
            }

            Thread.sleep(1500);
            assertThat(target.accept()).as("the unix socket was never reached").isNull();
        }
    }

    // The drop-in applies to the login key too, whose line has no permitopen: only `AllowStreamLocalForwarding no` refuses a unix-socket forward for it.
    @Test
    void theLoginKeyCannotForwardToOrFromAUnixSocketEither() throws Exception {
        var rig = new Rig();
        var sock = Path.of(work.toString(), "l.sock");

        try (var target = ServerSocketChannel.open(StandardProtocolFamily.UNIX)) {
            target.bind(UnixDomainSocketAddress.of(sock));
            target.configureBlocking(false);

            var lp = freePort();
            var f = rig.forwardWith(rig.loginKey, "-L", "127.0.0.1:" + lp + ":" + sock);

            await(() -> listening(lp), "the local listener; ssh said: " + text(f.out()));

            try (var s = new Socket("127.0.0.1", lp)) {
                s.getOutputStream().write('x');
                s.setSoTimeout(5000);
                s.getInputStream().read();
            } catch (IOException ignored) {
                // a refused channel closes the connection
            }

            Thread.sleep(1500);
            assertThat(target.accept()).as("the login key reached a unix socket through -L").isNull();
        }

        var r = rig.forwardWith(rig.loginKey, "-R", work.resolve("lr.sock") + ":127.0.0.1:" + rig.fwd);

        assertThat(r.exitedWithin(15)).as("ssh must give up on the unix listener: " + text(r.out())).isTrue();
        assertThat(text(r.out())).contains("remote port forwarding failed");
    }

    private static void assertThatNever(ServerSocket target) throws IOException {
        try {
            target.accept().close();
            throw new AssertionError("the forwarded connection reached the target: the key permits a forward it must not");
        } catch (SocketTimeoutException expected) {
            // nothing arrived: the channel was refused
        }
    }

    @Test
    void aCommandRunsNothing() throws Exception {
        var rig = new Rig();
        var marker = work.resolve("SHELL-RAN");
        var r = rig.session(List.of(), "touch " + marker);

        assertThat(r.rc()).as(r.out()).isNotZero();
        assertThat(Files.exists(marker)).as("the forced command nologin ran instead of the request: " + r.out()).isFalse();
    }

    @Test
    void aPtyIsRefused() throws Exception {
        var r = new Rig().session(List.of("-tt"), "true");

        assertThat(r.out()).contains("PTY allocation request failed");
    }

    @Test
    void agentAndX11ForwardingAreRefused() throws Exception {
        var rig = new Rig();
        var r = rig.session(List.of("-A", "-Y", "-v"), "true");

        assertThat(r.out()).as("client side").contains("X11 forwarding disabled");
        assertThat(text(rig.sshdLog)).as("sshd side").contains("agent forwarding disabled");
    }
}
