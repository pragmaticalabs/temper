package org.pragmatica.temper.v2.agent;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.AgentMain;

import static org.assertj.core.api.Assertions.assertThat;

/// N1 (C-SSTART-SPLIT), LEVEL B: the boot refusal sits in `AgentMain.assemble`, before anything is built, so a refused agent has no
/// loop to poll: against a fake controller on loopback, the mount that carries `memory_localevents` (or one that cannot be confirmed)
/// ends in a failure that names the option and zero requests reach the controller. `main` turns that failure into exit 2 as it does
/// every refusal (`AgentMain.refuse`). The refusal is a boot one only: no protocol or `RefusalReason` change.
class AgentMainRefusesALocaleventsMountTest {
    private record Controller(HttpServer server, AtomicInteger requests) {
        static Controller started() throws Exception {
            var requests = new AtomicInteger();
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

            server.createContext("/", exchange -> {
                requests.incrementAndGet();
                exchange.sendResponseHeaders(500, -1);
                exchange.close();
            });
            server.start();
            return new Controller(server, requests);
        }

        Map<String, String> environment(Path home) {
            return Map.of("TEMPER_AGENT_KEY", EntryFixtures.KEY_VALUE, "TEMPER_AGENT_HOST", "h", "HOME", home.toString(),
                          "TEMPER_AGENT_UID", "1001", "TEMPER_AGENT_JOB_SCRIPT", "/home/temper/.temper/agent/job.sh",
                          "TEMPER_AGENT_CONTROLLER_URL", "http://127.0.0.1:" + server.getAddress().getPort());
        }
    }

    private static String refusalOver(Path home, String mountinfo) throws Exception {
        var controller = Controller.started();

        try {
            var refused = AgentMain.assemble(controller.environment(home), MountFixture.with(home, mountinfo));

            assertThat(controller.requests().get()).as("polls sent by a refused agent").isZero();
            return refused.fold(cause -> cause.message(), _ -> "ASSEMBLED");
        } finally {
            controller.server().stop(0);
        }
    }

    @Test
    void aMountCarryingMemoryLocalevents_refusesBeforeAnyPoll(@TempDir Path home) throws Exception {
        assertThat(refusalOver(home, MountFixture.LOCAL_EVENTS)).contains("memory_localevents");
    }

    @Test
    void noCgroup2Line_refusesBeforeAnyPoll(@TempDir Path home) throws Exception {
        assertThat(refusalOver(home, "25 1 8:1 / / rw - ext4 /dev/sda1 rw\n")).contains("memory_localevents");
    }

    @Test
    void anUnreadableMountinfo_refusesBeforeAnyPoll(@TempDir Path home) throws Exception {
        assertThat(refusalOver(home, "garbage\n")).contains("memory_localevents");
    }

    @Test
    void aCleanMount_assembles(@TempDir Path home) throws Exception {
        assertThat(refusalOver(home, MountFixture.CLEAN)).isEqualTo("ASSEMBLED");
    }
}
