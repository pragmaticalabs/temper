package org.pragmatica.temper.v2.ops.provision;

import java.io.IOException;
import java.net.InetAddress;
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
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.HermeticProcess;
import org.pragmatica.temper.v2.ops.PortAcquisition;

import static org.assertj.core.api.Assertions.assertThat;


/// The refusal test of C-INSTALL-TUNNEL: the tunnel key permits only the forward. The `authorized_keys` file and the `Match User temper` drop-in are what
/// `temper-provision --tunnel-key` WROTE, served by a REAL unprivileged sshd (`/usr/sbin/sshd -D -e -f`, a temp host key, a high port): the Match block's user is
/// the test's own user and its key path the temp file (an unprivileged sshd authenticates only its own user), and the forwarded port 8443 is replaced by a free
/// one in the tunnel line (a shared build host may hold 8443). Every other byte is the provisioner's. Baseline sshd_config is permissive (X11, agent, TTY, TCP and
/// stream-local forwarding all yes), so each refusal below is the KEY's or the drop-in's, never the default's. A missing sshd or ssh-keygen FAILS the test.
/// The one forward that works is `-R 127.0.0.1:<port>`; `AllowTcpForwarding remote` in the drop-in refuses every -L, -D and -W (C-V275-R1: the tunnel needs only -R). Each refusal arm
/// that a CONTROL can reach is read against a rig with the refusing line removed, so the instrument is shown to see what it claims to be absent.
class TunnelSshdTest {
    static final Path SSHD = Path.of("/usr/sbin/sshd");
    static final Path SSH = Path.of("/usr/bin/ssh");
    static final Path KEYGEN = Path.of("/usr/bin/ssh-keygen");
    static final Path AGENT = Path.of("/usr/bin/ssh-agent");
    static final int CONTROLLER_PORT = 8443;

    @TempDir
    Path work;

    private final List<Process> started = new ArrayList<>();
    private java.util.function.IntConsumer beforeSshd = p -> {};
    /// Called with the picked port just before a forward's ssh is started: the squatter probes take the port here, between pick and use.
    private java.util.function.IntConsumer beforeForward = p -> {};

    @AfterEach
    void stop() {
        started.forEach(Process::destroyForcibly);
    }

    private Process spawn(List<String> command, Map<String, String> env, Path out) throws IOException {
        var b = HermeticProcess.cleared(HermeticProcess.builder(command));

        b.environment().put("PATH", "/usr/bin:/bin");
        b.environment().put("HOME", work.toString());
        b.environment().putAll(env);
        b.redirectErrorStream(true);
        b.redirectOutput(out.toFile());

        var p = HermeticProcess.start(b);

        started.add(p);

        return p;
    }

    private static String text(Path p) throws IOException {
        return Files.exists(p) ? Files.readString(p, StandardCharsets.UTF_8) : "";
    }

    /// The provisioner's output served by a real sshd. `agentSock` is a running ssh-agent's socket.
    final class Rig {
        int port;
        final int fwd;
        final Path clientKey;
        final Path loginKey;
        final Path sshdLog;
        final Path agentSock;
        final String tag;
        final String user = System.getProperty("user.name");
        int seq;

        Rig() throws Exception {
            this("r", UnaryOperator.identity(), UnaryOperator.identity(), "");
        }

        /// `tag` names this rig's files (several rigs per test); `keyEdit` and `dropinEdit` rewrite what the provisioner wrote, to build the CONTROL a refusal is read against
        Rig(String tag, UnaryOperator<String> keyEdit, UnaryOperator<String> dropinEdit) throws Exception {
            this(tag, keyEdit, dropinEdit, "");
        }

        /// A rig whose tunnel line permits `fwd`: the tests that make sshd or ssh BIND that port pass a port they obtained through `PortAcquisition`. The others only name it as a refused or
        /// unreached forward's destination or label, never bind it, so the provisioner's own 8443 stands for it.
        Rig(int fwd, String tag) throws Exception {
            this(fwd, tag, SAME, SAME, "");
        }

        /// `global` is appended to the main config, before the Match block
        Rig(String tag, UnaryOperator<String> keyEdit, UnaryOperator<String> dropinEdit, String global) throws Exception {
            this(CONTROLLER_PORT, tag, keyEdit, dropinEdit, global);
        }

        Rig(int fwd, String tag, UnaryOperator<String> keyEdit, UnaryOperator<String> dropinEdit, String global) throws Exception {
            this.fwd = fwd;
            this.tag = tag;
            clientKey = work.resolve(tag + "-tunnel-key");
            loginKey = work.resolve(tag + "-login-key");
            sshdLog = work.resolve(tag + "-sshd.log");
            agentSock = work.resolve(tag + "-agent.sock");

            for (var tool : List.of(SSHD, SSH, KEYGEN, AGENT)) {
                assertThat(Files.isExecutable(tool)).as("%s is needed: a fake would prove nothing about sshd", tool).isTrue();
            }

            run(List.of(KEYGEN.toString(), "-q", "-t", "ed25519", "-C", "tunnel-test", "-N", "", "-f", clientKey.toString()));
            run(List.of(KEYGEN.toString(), "-q", "-t", "ed25519", "-C", "login-test", "-N", "", "-f", loginKey.toString()));
            run(List.of(KEYGEN.toString(), "-q", "-t", "ed25519", "-N", "", "-f", work.resolve(tag + "-host-key").toString()));

            var f = ProvisionScenarios.fresh(work.resolve(tag + "-fx"));

            f.plant("tunnel.pub", Files.readString(Path.of(clientKey + ".pub")));
            f.plant("login.pub", Files.readString(Path.of(loginKey + ".pub")));

            var r = f.provision(ProvisionFixture.SCRIPT, "--live", "--tunnel-key", "/tunnel.pub");

            assertThat(r.rc()).as(r.out()).isZero();

            var keys = Files.readString(f.root.resolve("etc/ssh/authorized_keys/temper"));
            var dropin = Files.readString(f.root.resolve("etc/ssh/sshd_config.d/90-temper-login.conf"));

            assertThat(keys).contains("permitlisten=\"127.0.0.1:8443\"").doesNotContain("permitopen");

            var ak = work.resolve(tag + "-authorized_keys.test");

            Files.writeString(ak, keyEdit.apply(keys.replace("127.0.0.1:8443", "127.0.0.1:" + fwd)));

            var match = dropinEdit.apply(dropin).replace("Match User temper", "Match User " + user).replace("/etc/ssh/authorized_keys/%u", ak.toString());
            var conf = "Port @PORT@\nListenAddress 127.0.0.1\nHostKey " + work.resolve(tag + "-host-key") + "\nPidFile " + work.resolve(tag + "-sshd.pid")
                       + "\nUsePAM no\nPasswordAuthentication no\nKbdInteractiveAuthentication no\nPubkeyAuthentication yes\nStrictModes no\nX11Forwarding yes"
                       + "\nAllowAgentForwarding yes\nAllowTcpForwarding yes\nAllowStreamLocalForwarding yes\nPermitTTY yes\nLogLevel DEBUG1\n" + global + match;

            startSshd(conf);
            spawn(List.of(AGENT.toString(), "-D", "-a", agentSock.toString()), Map.of(), work.resolve(tag + "-agent.out"));
        }

        /// The port comes from `PortAcquisition.handOff`, picked per attempt: the longer a freed port waits for its sshd, the likelier another test fork takes it. Readiness is sshd's own
        /// "Server listening on 127.0.0.1 port N" line, not a connect: a stranger holding the port answers a connect, and ssh then reports only "Connection closed".
        /// A failed bind (or no confirmation in time) abandons that port for a fresh one; every port tried and its sshd log end in the final failure.
        private void startSshd(String confTemplate) throws Exception {
            PortAcquisition.handOff("sshd", (p, note) -> bringUp(p, confTemplate, note));
        }

        private Optional<Integer> bringUp(int p, String confTemplate, Consumer<String> note) throws Exception {
            port = p;
            Files.writeString(work.resolve(tag + "-sshd.conf"), confTemplate.replace("@PORT@", String.valueOf(p)));
            beforeSshd.accept(p);

            var sshd = spawn(List.of(SSHD.toString(), "-D", "-e", "-f", work.resolve(tag + "-sshd.conf").toString()), Map.of(), sshdLog);

            if (confirmedListening(sshd)) {
                return Optional.of(p);
            }

            var log = text(sshdLog);

            note.accept(log.substring(Math.max(0, log.length() - 600)));
            sshd.destroyForcibly();
            sshd.waitFor(5, TimeUnit.SECONDS);

            return Optional.empty();
        }

        private boolean confirmedListening(Process sshd) throws Exception {
            var wanted = "Server listening on 127.0.0.1 port " + port;
            var end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);

            while (System.nanoTime() < end && sshd.isAlive()) {
                if (text(sshdLog).contains(wanted)) {
                    return true;
                }

                Thread.sleep(50);
            }

            return sshd.isAlive() && text(sshdLog).contains(wanted);
        }

        private void run(List<String> command) throws Exception {
            var p = spawn(command, Map.of(), work.resolve("tool.out"));

            assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(p.exitValue()).as(text(work.resolve("tool.out"))).isZero();
        }

        /// `sshd -T` for the test user under this rig's config: the effective values sshd itself would apply to the tunnel session
        String effective() throws Exception {
            var out = work.resolve(tag + "-T.out");
            var p = spawn(List.of(SSHD.toString(), "-T", "-C", "user=" + user + ",host=x,addr=127.0.0.1", "-f", work.resolve(tag + "-sshd.conf").toString()), Map.of(), out);

            assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(p.exitValue()).as(text(out)).isZero();

            return text(out).toLowerCase();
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

            var out = work.resolve(tag + "-c" + (seq++) + ".out");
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

            var out = work.resolve(tag + "-f" + (seq++) + ".out");

            return new Fwd(spawn(all, Map.of(), out), out);
        }
    }

    record Result(int rc, String out) {}

    record Fwd(Process p, Path out) {
        boolean exitedWithin(int seconds) throws InterruptedException {
            return p.waitFor(seconds, TimeUnit.SECONDS);
        }
    }

    record Forwarded(Rig rig, Fwd f) {}

    record Bound(int port, Fwd f) {}

    /// ssh's own `-v` line once it has finished setting up its forwards and entered the session: with `ExitOnForwardFailure=yes` a failed local bind is fatal BEFORE this line, so seeing it
    /// proves the local listener is ssh's, which a connect cannot (a stranger answers one). False if ssh died or said nothing within 15 s; the caller then re-picks.
    private boolean sshOwnsItsListeners(Fwd f, Consumer<String> note) throws Exception {
        var end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);

        while (System.nanoTime() < end && f.p().isAlive() && !text(f.out()).contains("Entering interactive session")) {
            Thread.sleep(50);
        }

        if (f.p().isAlive() && text(f.out()).contains("Entering interactive session")) {
            return true;
        }

        note.accept(text(f.out()));
        f.p().destroyForcibly();
        f.p().waitFor(5, TimeUnit.SECONDS);

        return false;
    }

    /// An ssh `-L`/`-D` forward whose local listener ssh binds on a port `PortAcquisition.handOff` picks; `spec` renders the forward from that port.
    private Bound localForward(Rig rig, Path key, String flag, IntFunction<String> spec) throws Exception {
        return PortAcquisition.handOff("ssh " + flag + " listener",
                                       (lp, note) -> {
                                           beforeForward.accept(lp);

                                           var f = rig.forwardWith(key, "-v", flag, spec.apply(lp));

                                           return sshOwnsItsListeners(f, note)
                                                  ? Optional.of(new Bound(lp, f))
                                                  : Optional.empty();
                                       });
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
        var got = PortAcquisition.handOff("the controller-port forward", (p, note) -> remoteGranted(p, note));
        var rig = got.rig();
        var f = got.f();

        await(() -> listening(rig.fwd), "the remote listener on 127.0.0.1:" + rig.fwd + "; ssh said: " + text(f.out()) + " sshd said: " + text(rig.sshdLog));
        assertThat(f.p().isAlive()).as(text(f.out())).isTrue();
    }

    /// sshd binds the forwarded port itself, so the attempt proves ownership with ssh's `-v` line "remote forward success for: listen 127.0.0.1:<port>" (the server granted the bind), not a connect.
    private Optional<Forwarded> remoteGranted(int p, Consumer<String> note) throws Exception {
        var rig = new Rig(p, "r" + p);

        beforeForward.accept(p);

        var f = rig.forward("-v", "-R", "127.0.0.1:" + p + ":127.0.0.1:" + p);
        var granted = "remote forward success for: listen 127.0.0.1:" + p;
        var end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);

        while (System.nanoTime() < end && f.p().isAlive() && !text(f.out()).contains(granted)) {
            Thread.sleep(50);
        }

        if (f.p().isAlive() && text(f.out()).contains(granted)) {
            return Optional.of(new Forwarded(rig, f));
        }

        note.accept("ssh said: " + text(f.out()) + " sshd said: " + text(rig.sshdLog));
        f.p().destroyForcibly();

        return Optional.empty();
    }

    // ---- everything else is refused ----

    private void remoteRefused(String spec, String label) throws Exception {
        PortAcquisition.handOff("refused forward: " + label, (p, note) -> refusedBySshd(p, spec, label, note));
    }

    /// A stranger on the forwarded port would make sshd's own bind fail and ssh print the same "remote port forwarding failed" as a refusal by the key. A refusal by the key never reaches a bind,
    /// so an "Address already in use" in the sshd log means this attempt says nothing about the key: re-pick.
    private Optional<Boolean> refusedBySshd(int p, String spec, String label, Consumer<String> note) throws Exception {
        var rig = new Rig(p, "r" + p);

        beforeForward.accept(p);

        var f = rig.forward("-R", spec.replace("PORT", String.valueOf(rig.fwd)).replace("OTHER", String.valueOf(rig.fwd + 1)).replace("SOCK", work.resolve("r.sock").toString()));

        assertThat(f.exitedWithin(15)).as("%s: ssh must give up, not keep a forward: %s; sshd said: %s", label, text(f.out()), text(rig.sshdLog)).isTrue();

        if (text(rig.sshdLog).contains("Address already in use")) {
            note.accept("a stranger holds the port; sshd said: " + text(rig.sshdLog));

            return Optional.empty();
        }

        assertThat(f.p().exitValue()).as(label).isNotZero();
        assertThat(text(f.out())).as("%s; sshd said: %s", label, text(rig.sshdLog)).contains("remote port forwarding failed");

        return Optional.of(true);
    }

    @Test
    void aStrangerHoldingTheFirstPickedPortDoesNotFoolTheRig() throws Exception {
        var squatters = new ArrayList<ServerSocket>();

        beforeSshd = p -> squatFirst(p, squatters);

        try {
            var rig = new Rig();
            var f = rig.forward("-R", "" + rig.fwd + ":127.0.0.1:" + rig.fwd);

            f.exitedWithin(15);
            assertThat(squatters).as("the stranger held the first port").hasSize(1);
            assertThat(rig.port).as("the rig moved off the stranger's port").isNotEqualTo(squatters.get(0).getLocalPort());
            assertThat(text(f.out())).as("ssh output; sshd said: %s", text(rig.sshdLog)).contains("remote port forwarding failed");
        } finally {
            for (var s : squatters) {
                s.close();
            }
        }
    }

    @Test
    void aStrangerHoldingTheFirstPickedLocalForwardPortDoesNotFoolTheForward() throws Exception {
        var squatters = new ArrayList<ServerSocket>();

        beforeForward = p -> squatFirst(p, squatters);

        try (var target = PortAcquisition.listener()) {
            var rig = new Rig();
            var b = localForward(rig, rig.clientKey, "-L", lp -> "127.0.0.1:" + lp + ":127.0.0.1:" + target.getLocalPort());

            assertThat(squatters).as("the stranger held the first port").hasSize(1);
            assertThat(b.port()).as("the forward moved off the stranger's port").isNotEqualTo(squatters.get(0).getLocalPort());
            assertThat(b.f().p().isAlive()).as(text(b.f().out())).isTrue();
        } finally {
            for (var s : squatters) {
                s.close();
            }
        }
    }

    @Test
    void aStrangerHoldingTheFirstPickedRemoteForwardPortDoesNotFoolTheForward() throws Exception {
        var squatters = new ArrayList<ServerSocket>();

        beforeForward = p -> squatFirst(p, squatters);

        try {
            var got = PortAcquisition.handOff("the controller-port forward", (p, note) -> remoteGranted(p, note));

            assertThat(squatters).as("the stranger held the first port").hasSize(1);
            assertThat(got.rig().fwd).as("the forward moved off the stranger's port").isNotEqualTo(squatters.get(0).getLocalPort());
            assertThat(got.f().p().isAlive()).as(text(got.f().out())).isTrue();
        } finally {
            for (var s : squatters) {
                s.close();
            }
        }
    }

    @Test
    void aStrangerHoldingTheFirstPickedRefusedForwardPortDoesNotChangeTheVerdict() throws Exception {
        var squatters = new ArrayList<ServerSocket>();

        beforeForward = p -> squatFirst(p, squatters);

        try {
            remoteRefused("127.0.0.1:OTHER:127.0.0.1:PORT", "other port, stranger on the controller port");
            assertThat(squatters).as("the stranger held the first port").hasSize(1);
        } finally {
            for (var s : squatters) {
                s.close();
            }
        }
    }

    private void squatFirst(int port, List<ServerSocket> into) {
        if (!into.isEmpty()) {
            return;
        }

        try {
            var s = new ServerSocket(port, 5, InetAddress.getLoopbackAddress());

            into.add(s);

            var t = new Thread(() -> acceptAndClose(s));

            t.setDaemon(true);
            t.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void acceptAndClose(ServerSocket s) {
        try {
            while (true) {
                s.accept().close();
            }
        } catch (IOException e) {
            // closed by the test
        }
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

        try (var target = PortAcquisition.listener()) {
            target.setSoTimeout(3000);

            var b = localForward(rig, rig.clientKey, "-L", lp -> "127.0.0.1:" + lp + ":127.0.0.1:" + target.getLocalPort());
            var lp = b.port();
            var f = b.f();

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

        try (var target = PortAcquisition.listener()) {
            target.setSoTimeout(3000);

            var b = localForward(rig, rig.clientKey, "-D", dp -> "127.0.0.1:" + dp);
            var dp = b.port();
            var f = b.f();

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

            var b = localForward(rig, rig.clientKey, "-L", lp -> "127.0.0.1:" + lp + ":" + sock);
            var lp = b.port();
            var f = b.f();

            await(() -> listening(lp), "the local listener; ssh said: " + text(f.out()));

            try (var s = new Socket("127.0.0.1", lp)) {
                s.getOutputStream().write('x');
                s.setSoTimeout(5000);
                s.getInputStream().read();
            } catch (IOException ignored) {
                // a refused channel closes the connection
            }

            await(() -> text(f.out()).contains("open failed"), "ssh reporting the refused channel (sshd answers a refused stream-local channel as `open failed`): " + text(f.out()));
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

            var b = localForward(rig, rig.loginKey, "-L", lp -> "127.0.0.1:" + lp + ":" + sock);
            var lp = b.port();
            var f = b.f();

            await(() -> listening(lp), "the local listener; ssh said: " + text(f.out()));

            try (var s = new Socket("127.0.0.1", lp)) {
                s.getOutputStream().write('x');
                s.setSoTimeout(5000);
                s.getInputStream().read();
            } catch (IOException ignored) {
                // a refused channel closes the connection
            }

            await(() -> text(f.out()).contains("open failed"), "ssh reporting the refused channel (sshd answers a refused stream-local channel as `open failed`): " + text(f.out()));
            assertThat(target.accept()).as("the login key reached a unix socket through -L").isNull();
        }

        var r = rig.forwardWith(rig.loginKey, "-R", work.resolve("lr.sock") + ":127.0.0.1:" + rig.fwd);

        assertThat(r.exitedWithin(15)).as("ssh must give up on the unix listener: " + text(r.out())).isTrue();
        assertThat(text(r.out())).contains("remote port forwarding failed");
    }

    // ---- C-V275-R1 N1/N2: -L to the controller port itself, -W, -L to another host, a shell, sftp: refused, each with a control ----

    private static final UnaryOperator<String> SAME = UnaryOperator.identity();
    private static final UnaryOperator<String> NO_TCP_PIN = d -> d.replace("AllowTcpForwarding remote\n", "");
    private static final UnaryOperator<String> NO_COMMAND = k -> k.replace("command=\"/usr/sbin/nologin\"", "").replace(",,", ",").replace(",\" ", "\" ").replace(", ", " ");

    /// The controller port is the held target's own, so the rig's tunnel line permits exactly the port the target listens on.
    private boolean localReached(String tag, UnaryOperator<String> dropinEdit, String bindHost, String destHost) throws Exception {
        try (var target = PortAcquisition.listener(InetAddress.getByName(bindHost))) {
            target.setSoTimeout(4000);

            var rig = new Rig(target.getLocalPort(), tag, SAME, dropinEdit, "");
            var b = localForward(rig, rig.clientKey, "-L", lp -> "127.0.0.1:" + lp + ":" + destHost + ":" + rig.fwd);
            var lp = b.port();
            var f = b.f();

            await(() -> listening(lp), "the local listener; ssh said: " + text(f.out()));

            try (var s = new Socket("127.0.0.1", lp)) {
                s.getOutputStream().write('x');
            } catch (IOException ignored) {
                // a refused channel closes the connection
            }

            try {
                target.accept().close();

                return true;
            } catch (SocketTimeoutException e) {
                await(() -> text(f.out()).contains("administratively prohibited"), "ssh reporting the refused channel: " + text(f.out()));

                return false;
            }
        }
    }

    @Test
    void aLocalForwardToTheControllerPortItselfIsRefusedAndTheControlWithoutTheTcpPinReachesIt() throws Exception {
        assertThat(localReached("prov", SAME, "127.0.0.1", "127.0.0.1")).as("PROVISIONED: -L 127.0.0.1:<controller port> reached the listener").isFalse();
        assertThat(localReached("ctl", NO_TCP_PIN, "127.0.0.1", "127.0.0.1")).as("CONTROL (no AllowTcpForwarding remote): the instrument must see -L reach it").isTrue();
    }

    @Test
    void aLocalForwardToAnotherHostOnTheControllerPortIsRefusedAndTheControlReachesIt() throws Exception {
        assertThat(localReached("prov", SAME, "127.0.0.2", "127.0.0.2")).as("PROVISIONED: -L reached 127.0.0.2:<controller port>").isFalse();
        assertThat(localReached("ctl", NO_TCP_PIN, "127.0.0.2", "127.0.0.2")).as("CONTROL: the instrument must see -L reach 127.0.0.2").isTrue();
    }

    private boolean stdioReached(Rig rig) throws Exception {
        try (var target = PortAcquisition.listener()) {
            target.setSoTimeout(4000);

            var out = work.resolve(rig.tag + "-W.out");
            var p = spawn(rig.ssh("-W", "127.0.0.1:" + target.getLocalPort()), Map.of(), out);

            p.getOutputStream().write('x');
            p.getOutputStream().flush();

            try {
                target.accept().close();

                return true;
            } catch (SocketTimeoutException e) {
                await(() -> text(out).contains("administratively prohibited") || !p.isAlive(), "ssh -W giving up: " + text(out));

                return false;
            }
        }
    }

    @Test
    void aStdioForwardReachesNothingAndTheControlReachesIt() throws Exception {
        assertThat(stdioReached(new Rig("prov", SAME, SAME))).as("PROVISIONED: -W reached a listener").isFalse();
        assertThat(stdioReached(new Rig("ctl", SAME, NO_TCP_PIN))).as("CONTROL: the instrument must see -W reach a listener").isTrue();
    }

    private boolean shellRan(Rig rig) throws Exception {
        var marker = work.resolve("SHELL-RAN-" + rig.tag);
        var out = work.resolve(rig.tag + "-shell.out");
        var p = spawn(rig.ssh("-T"), Map.of(), out);

        p.getOutputStream().write(("touch " + marker + "\nexit 0\n").getBytes(StandardCharsets.UTF_8));
        p.getOutputStream().close();
        assertThat(p.waitFor(30, TimeUnit.SECONDS)).as("shell session ended: " + text(out)).isTrue();

        return Files.exists(marker);
    }

    @Test
    void aShellRequestWithoutACommandRunsNothingAndTheControlWithoutTheForcedCommandRunsIt() throws Exception {
        assertThat(shellRan(new Rig("prov", SAME, SAME))).as("PROVISIONED: a shell ran the stdin commands").isFalse();
        assertThat(shellRan(new Rig("ctl", NO_COMMAND, SAME))).as("CONTROL (no command=): the instrument must see a shell run").isTrue();
    }

    private boolean sftpWrote(Rig rig) throws Exception {
        var sftp = Path.of("/usr/bin/sftp");

        assertThat(Files.isExecutable(sftp)).as("%s is needed for the subsystem arm", sftp).isTrue();

        var local = work.resolve("payload-" + rig.tag);
        var remote = work.resolve("SFTP-WROTE-" + rig.tag);
        var batch = work.resolve("batch-" + rig.tag);

        Files.writeString(local, "x\n");
        Files.writeString(batch, "put " + local + " " + remote + "\n");

        var c = new ArrayList<String>(List.of(sftp.toString(), "-F", "/dev/null", "-i", rig.clientKey.toString(), "-o", "IdentitiesOnly=yes", "-o", "StrictHostKeyChecking=no", "-o",
                                              "UserKnownHostsFile=/dev/null", "-o", "BatchMode=yes", "-o", "ConnectTimeout=10", "-P", String.valueOf(rig.port), "-b", batch.toString(),
                                              rig.user + "@127.0.0.1"));
        var out = work.resolve(rig.tag + "-sftp.out");
        var p = spawn(c, Map.of(), out);

        assertThat(p.waitFor(30, TimeUnit.SECONDS)).as("sftp ended: " + text(out)).isTrue();

        return Files.exists(remote);
    }

    @Test
    void anSftpSubsystemWritesNothingAndTheControlWithoutTheForcedCommandWrites() throws Exception {
        assertThat(sftpWrote(new Rig("prov", SAME, SAME, "Subsystem sftp internal-sftp\n"))).as("PROVISIONED: the sftp subsystem wrote a file").isFalse();
        assertThat(sftpWrote(new Rig("ctl", NO_COMMAND, SAME, "Subsystem sftp internal-sftp\n"))).as("CONTROL (no command=): the instrument must see sftp write").isTrue();
    }

    /// C-V275-R1 N3: the drop-in PINS the values the tunnel's refusals rest on, so a main config that says otherwise cannot loosen them. The main config here says
    /// `PermitTunnel yes` and `PermitUserRC yes`; the effective values for the tunnel user are read from sshd itself (`sshd -T`).
    @Test
    void theDropInPinsTheEffectiveValuesOverAPermissiveMainConfig() throws Exception {
        var seen = new Rig("pin", SAME, SAME, "PermitTunnel yes\nPermitUserRC yes\n").effective();

        assertThat(seen).contains("\nallowtcpforwarding remote\n", "\nallowstreamlocalforwarding no\n", "\nclientaliveinterval 15\n", "\nclientalivecountmax 3\n", "\npermittunnel no\n",
                                  "\npermituserrc no\n");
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
