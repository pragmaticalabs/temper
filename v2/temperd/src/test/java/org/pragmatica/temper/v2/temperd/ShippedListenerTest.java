package org.pragmatica.temper.v2.temperd;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import org.pragmatica.terra.launcher.TerraLaunchPlan;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.pragmatica.lang.io.TimeSpan.timeSpan;
import static org.assertj.core.api.Assertions.assertThat;


/// C-S3A-PLAN Q1: `temperd` listens on bigboy's `127.0.0.1:8443` (the tunnel's local end, S3A C4), not on `8080`. The shipped
/// `terra.toml` carries the port. It cannot carry the bind address: the frozen Terra (96f7df9ae661, `LaunchHttp`) reads no
/// bind-host setting, refuses any other `http.*` key as unknown, and builds its listener config with no `bindHost`, so the listener
/// takes every interface. [#launcher_hasNoBindAddressSetting] pins that, so the day the launcher gains the key this test goes red
/// and the shipped file takes `127.0.0.1` (until then the loopback bound is the unit's: S3A's `temperd.service`).
class ShippedListenerTest {
    private static final Path TERRA = Path.of("src/main/terra");
    private static final Path SHIPPED = TERRA.resolve("terra.toml");
    private static final Pattern PORT = Pattern.compile("(?m)^port\\s*=\\s*(\\d+)\\s*$");

    @TempDir
    Path directory;

    @Test
    void shippedFile_listensOnPort8443() throws IOException {
        var found = PORT.matcher(Files.readString(SHIPPED));

        assertThat(found.find()).as("a port = line in the shipped terra.toml").isTrue();
        assertThat(found.group(1)).isEqualTo("8443");
    }

    @Test
    void launcher_hasNoBindAddressSetting() throws IOException {
        copyShipped();
        Files.writeString(directory.resolve("terra.toml"),
                          """
                [http]
                port = 8443
                bind_host = "127.0.0.1"
                security_mode = "api-key"

                [api_keys.admin]
                key = "test-admin-key-0123456789abcdef01234"
                roles = ["admin"]
                authorization_role = "ADMIN"
                """);
        Files.writeString(directory.resolve("resources.toml"), "[database]\njdbc_url = \"jdbc:postgresql://localhost:1/none\"\n");
        var plan = TerraLaunchPlan.load(directory).await(timeSpan(15).seconds());

        assertThat(plan.isFailure()).isTrue();
        plan.onFailure(cause -> assertThat(cause.message()).contains("Unknown host setting: http.bind_host"));
    }

    private void copyShipped() throws IOException {
        try (var tree = Files.walk(TERRA)) {
            for (var source : tree.toList()) {
                var target = directory.resolve(TERRA.relativize(source).toString());

                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(source, target);
                }
            }
        }
    }

    private void copyShippedBeside() throws IOException {
        try (var tree = Files.walk(Path.of("src/main/terra"))) {
            for (var source : tree.filter(Files::isRegularFile).toList()) {
                Files.copy(source, directory.resolve(source.getFileName().toString()));
            }
        }
    }
}
