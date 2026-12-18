package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.channels.SocketChannel;

/// A loopback port that nothing listens on, for a test that expects "connection refused". Picking a port by binding a ServerSocket and closing it lets any process on a shared
/// build host listen there before the test connects, and the client then reaches a stranger instead of nothing. Here the port stays BOUND by a socket that never listens: a connect
/// to a bound, non-listening TCP port is refused, and while this object is open nobody else can bind the port (a `SocketChannel` sets no SO_REUSEADDR). Close it after the call.
/// temper-agent, temper-cli and ops-tests share no test module, so each keeps its own copy (ops-tests: `PortAcquisition.unlistened`, temper-cli: its `UnlistenedPort`); `PortPickGuardArchTest` fails the build on a release-then-use pick anywhere else.
final class UnlistenedPort implements AutoCloseable {
    private final SocketChannel holder;
    private final int port;

    private UnlistenedPort(SocketChannel holder, int port) {
        this.holder = holder;
        this.port = port;
    }

    static UnlistenedPort hold() throws IOException {
        var holder = SocketChannel.open();

        try {
            holder.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));

            return new UnlistenedPort(holder, ((InetSocketAddress) holder.getLocalAddress()).getPort());
        } catch (IOException | RuntimeException e) {
            holder.close();
            throw e;
        }
    }

    int port() {
        return port;
    }

    @Override
    public void close() throws IOException {
        holder.close();
    }
}
