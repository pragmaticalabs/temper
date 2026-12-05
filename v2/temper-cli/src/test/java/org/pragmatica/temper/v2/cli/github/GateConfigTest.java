package org.pragmatica.temper.v2.cli.github;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.cli.adapter.GateConfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.github.GhWorld.BASE;
import static org.pragmatica.temper.v2.cli.github.GhWorld.cause;
import static org.pragmatica.temper.v2.cli.github.GhWorld.value;

/// The gateway from the owner's home and environment (G4, s5m G2): url from TEMPER_URL else `~/.temper/cli/url`, key from TEMPER_KEY else
/// `~/.temper/cli/key`, repo and base from `~/.temper/cli/gate.properties` with v1's values when it is absent.
class GateConfigTest {
    @TempDir
    Path home;

    private void write(String name, String text) throws IOException {
        var file = home.resolve(".temper/cli").resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    @Test
    void files_giveTheGateway_withTheConfiguredBase() throws IOException {
        write("url", "http://127.0.0.1:8443\n");
        write("key", "k-1\n");
        write("gate.properties", "repo=acme/widgets\nbase=release-9\n");

        var gateway = value(GateConfig.load(home, Map.of()));

        assertThat(gateway.base()).isEqualTo("release-9");
    }

    @Test
    void noGateProperties_isV1sBase() throws IOException {
        write("url", "http://127.0.0.1:8443");
        write("key", "k-1");

        var gateway = value(GateConfig.load(home, Map.of()));

        assertThat(gateway.base()).isEqualTo(BASE);
    }

    @Test
    void theEnvironment_standsInForUrlAndKeyFiles() {
        var gateway = value(GateConfig.load(home, Map.of("TEMPER_URL", "http://127.0.0.1:1", "TEMPER_KEY", "k-env")));

        assertThat(gateway.base()).isEqualTo(BASE);
    }

    @Test
    void noUrl_isRefusedNamingTemperUrl() throws IOException {
        write("key", "k-1");

        assertThat(cause(GateConfig.load(home, Map.of())).message()).contains("TEMPER_URL");
    }

    @Test
    void noKey_isRefusedNamingTemperKey() throws IOException {
        write("url", "http://127.0.0.1:8443");

        assertThat(cause(GateConfig.load(home, Map.of())).message()).contains("TEMPER_KEY");
    }

    @Test
    void aGateProperties_withoutABase_isRefusedNamingBase() throws IOException {
        write("url", "http://127.0.0.1:8443");
        write("key", "k-1");
        write("gate.properties", "repo=acme/widgets\n");

        assertThat(cause(GateConfig.load(home, Map.of())).message()).contains("base");
    }
}
