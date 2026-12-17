package org.pragmatica.temper.v2.cli.adapter;

import java.net.BindException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The two properties `UnlistenedPort` rests on (#432): nothing answers a connect to the port, and no stranger can take it while the holder is open. The second is the squatter probe of this
/// site kind: the pick-to-use window is closed by construction, so the stranger's bind fails instead of winning.
class UnlistenedPortTest {
    @Test
    void aConnectToTheHeldPort_isRefused() throws Exception {
        try (var nothing = UnlistenedPort.hold(); var client = new Socket()) {
            assertThatThrownBy(() -> client.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), nothing.port()), 2_000)).isInstanceOf(ConnectException.class);
        }
    }

    @Test
    void aStrangerCannotBindTheHeldPort() throws Exception {
        try (var nothing = UnlistenedPort.hold()) {
            assertThatThrownBy(() -> new ServerSocket(nothing.port(), 1, InetAddress.getLoopbackAddress()).close()).isInstanceOf(BindException.class);
        }
    }

    @Test
    void afterClose_thePortIsFreeAgain() throws Exception {
        int port;

        try (var nothing = UnlistenedPort.hold()) {
            port = nothing.port();
        }

        try (var stranger = new ServerSocket(port, 1, InetAddress.getLoopbackAddress())) {
            assertThat(stranger.getLocalPort()).isEqualTo(port);
        }
    }
}
