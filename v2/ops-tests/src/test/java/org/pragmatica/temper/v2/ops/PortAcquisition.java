package org.pragmatica.temper.v2.ops;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.channels.SocketChannel;
import java.util.Optional;
import java.util.function.Consumer;

/// The one place an ops test obtains a port; `PortPickGuardArchTest` fails the build on a `new ServerSocket(0` anywhere else.
/// Release-then-use (bind port 0, read the number, close, hand the number to another process) lets any process on a shared build host take the port in between.
/// Two shapes remain, each sound for its consumer:
/// - `listener`: the consumer is this JVM. The socket stays bound, and the caller closes it when done.
/// - `handOff`: the consumer is another process (sshd, `ssh -L/-D/-R`) that binds the port itself, so the number must be released. The attempt starts the consumer and
///   returns empty unless it has PROOF the consumer owns the listener (its own log line, not a connect: a stranger answers a connect). Empty re-picks, up to `TRIES`.
/// - `unlistened`: the consumer is a client that must find NOTHING listening. The port stays bound by a socket that never listens (a connect is refused; nobody else can bind it); the caller closes it after the call.
/// The release lives only in this class. No shared test module exists between ops-tests and temper-cli, so temper-cli keeps its own `UnlistenedPort`.
public final class PortAcquisition {
    /// Ports tried before a hand-off gives up with every note the attempts left.
    public static final int TRIES = 5;

    private PortAcquisition() {}

    /// One start of the consumer on `port`: the value once the consumer has proven it holds the port, empty otherwise (after cleaning up). `note` records why an attempt failed.
    public interface Attempt<T> {
        Optional<T> on(int port, Consumer<String> note) throws Exception;
    }

    /// A loopback listener this JVM holds until the caller closes it.
    public static ServerSocket listener() throws IOException {
        return listener(InetAddress.getLoopbackAddress());
    }

    /// The same on `host`.
    public static ServerSocket listener(InetAddress host) throws IOException {
        return new ServerSocket(0, 1, host);
    }

    /// A loopback port that nothing listens on. Stopping a server and reusing its number would let a stranger answer there; this socket is bound, never listens, and sets no SO_REUSEADDR, so a connect is refused and nobody else can bind it.
    public static Unlistened unlistened() throws IOException {
        var holder = SocketChannel.open();

        try {
            holder.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));

            return new Unlistened(holder, ((InetSocketAddress) holder.getLocalAddress()).getPort());
        } catch (IOException | RuntimeException e) {
            holder.close();
            throw e;
        }
    }

    /// The held, never-listening port of `unlistened`; closing it releases the port.
    public static final class Unlistened implements AutoCloseable {
        private final SocketChannel holder;
        private final int port;

        private Unlistened(SocketChannel holder, int port) {
            this.holder = holder;
            this.port = port;
        }

        public int port() {
            return port;
        }

        @Override
        public void close() throws IOException {
            holder.close();
        }
    }

    /// Runs `attempt` on freshly picked ports until one yields a value; `what` names the consumer in the failure.
    public static <T> T handOff(String what, Attempt<T> attempt) throws Exception {
        var tried = new StringBuilder();

        for (var n = 1; n <= TRIES; n++) {
            var port = release();
            var found = attempt.on(port, note -> tried.append("port ").append(port).append(": ").append(note).append('\n'));

            if (found.isPresent()) {
                return found.get();
            }
        }

        throw new AssertionError(what + " did not come up on any of " + TRIES + " ports: " + tried);
    }

    private static int release() throws IOException {
        try (var s = listener()) {
            return s.getLocalPort();
        }
    }
}
