package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper-keys gen DIR` (INSTALL K1, I2): the owner's keys, made once, into a 0700 directory of the Mac. Every test is one input.
class KeysGenTest {
    @TempDir
    Path tmp;

    private static final List<String> FILES = List.of("agent.env", "bigboy.tar", "temper2-pg.pw", "temperd.env", "tunnel-key", "tunnel-key.pub", "tunnel.env");

    @Test
    void genMakesTheDirectoryMode0700WithEveryFileAndNothingElse() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.work.resolve("keys");
        var out = fx.gen(dir);

        assertThat(out.rc()).as(out.text()).isZero();
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(dir))).as("<<the key dir is the owner's alone>>").isEqualTo("rwx------");
        try (var list = Files.list(dir)) {
            assertThat(list.map(p -> p.getFileName().toString()).sorted().toList()).isEqualTo(FILES);
        }
    }

    @Test
    void everySecretFileIsMode0600() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();

        for (var name : List.of("agent.env", "bigboy.tar", "temper2-pg.pw", "temperd.env", "tunnel-key", "tunnel.env")) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve(name)))).as(name).isEqualTo("rw-------");
        }
    }

    @Test
    void theBuiltInKeysTheControllerHostsKeyAndThePasswordAreDistinctRandomValuesOfTheFixedAlphabet_noSharedAgentKey() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();
        var env = Files.readAllLines(dir.resolve("temperd.env"));
        var keys = env.stream().filter(l -> l.startsWith("TERRA_API_KEYS__") && l.contains("__KEY=")).map(l -> l.substring(l.indexOf('=') + 1)).toList();
        var password = Files.readString(dir.resolve("temper2-pg.pw")).strip();

        assertThat(env.stream().filter(l -> l.startsWith("TERRA_API_KEYS__")).map(l -> l.substring(0, l.indexOf('='))).toList())
            .containsExactly("TERRA_API_KEYS__TUNNEL__KEY", "TERRA_API_KEYS__SUBMIT__KEY", "TERRA_API_KEYS__ADMIN__KEY", "TERRA_API_KEYS__BIGBOY__KEY",
                             "TERRA_API_KEYS__BIGBOY__ROLES");
        assertThat(env).contains("TERRA_API_KEYS__BIGBOY__ROLES=agent");
        assertThat(keys).allMatch(k -> k.matches("[0-9a-f]{64}"));
        assertThat(password).matches("[0-9a-f]{48}");
        assertThat(new HashSet<>(keys)).as("<<four different keys>>").hasSize(4);
        assertThat(keys).hasSize(4);
        assertThat(keys).doesNotContain(password);
    }

    @Test
    void theConsumerFilesCarryTheSameValuesTheControllerChecks() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();
        var env = Files.readAllLines(dir.resolve("temperd.env")).stream().collect(Collectors.toMap(l -> l.substring(0, l.indexOf('=')), l -> l.substring(l.indexOf('=') + 1)));
        var password = Files.readString(dir.resolve("temper2-pg.pw")).strip();

        assertThat(Files.readString(dir.resolve("agent.env"))).isEqualTo("TEMPER_AGENT_KEY=" + env.get("TERRA_API_KEYS__BIGBOY__KEY") + "\n");
        assertThat(Files.readString(dir.resolve("tunnel.env"))).isEqualTo("TEMPER_TUNNEL_KEY=" + env.get("TERRA_API_KEYS__TUNNEL__KEY") + "\n");
        assertThat(env.get("TERRA_DATABASE__JDBC_URL")).isEqualTo("jdbc:postgresql://127.0.0.1:55442/temper?user=temper&password=" + password);
        assertThat(Files.readString(dir.resolve("tunnel-key"))).startsWith("-----BEGIN OPENSSH PRIVATE KEY-----\n").endsWith("-----END OPENSSH PRIVATE KEY-----\n");
        assertThat(Files.readString(dir.resolve("tunnel-key.pub"))).startsWith("ssh-ed25519 ");
    }

    @Test
    void noSecretValueIsPrinted() throws Exception {
        var fx = new KeysFixture(tmp);
        var out = fx.gen(fx.work.resolve("keys"));
        var dir = fx.work.resolve("keys");

        assertThat(out.rc()).as(out.text()).isZero();
        for (var secret : KeysFixture.secrets(dir)) {
            assertThat(out.text()).as("<<a value reached the terminal>>").doesNotContain(secret);
        }
        assertThat(out.out()).as("<<it names the files>>").contains(dir.resolve("temperd.env").toString()).contains("tunnel-key.pub");
    }

    @Test
    void bigboyTarHoldsTheFiveFilesAndNoSharedAgentTarIsMade() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();

        assertThat(names(dir.resolve("bigboy.tar"))).containsExactlyInAnyOrderElementsOf(KeysFixture.CONTROLLER_FILES);
        assertThat(dir.resolve("agent.tar")).as("<<one key for every agent is retired (CTO 2026-12-10)>>").doesNotExist();
    }

    @Test
    void genWithoutAControllerHostOrWithAReservedOneIsRefusedAndNoDirectoryIsLeft() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.work.resolve("keys");

        assertThat(fx.run(null, "gen", dir.toString(), "--ssh-keygen", fx.bin.resolve("ssh-keygen").toString()).rc()).as("<<no --host>>").isEqualTo(2);
        assertThat(fx.run(null, "gen", dir.toString(), "--host", "agent", "--ssh-keygen", fx.bin.resolve("ssh-keygen").toString()).rc())
            .as("<<the retired shared name>>").isEqualTo(1);
        assertThat(dir).doesNotExist();
    }

    @Test
    void anExistingDirectoryIsRefusedAndNothingInItChanges() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.work.resolve("keys");

        Files.createDirectory(dir);
        Files.writeString(dir.resolve("agent.env"), "KEEP\n");

        var out = fx.gen(dir);

        assertThat(out.rc()).as("<<an old key set is never overwritten: that would rotate it silently>>").isEqualTo(1);
        assertThat(Files.readString(dir.resolve("agent.env"))).isEqualTo("KEEP\n");
        try (var list = Files.list(dir)) {
            assertThat(list.count()).isEqualTo(1);
        }
    }

    @Test
    void aFailingKeygenLeavesNoDirectoryBehind() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.work.resolve("keys");

        fx.keygenFails();

        var out = fx.gen(dir);

        assertThat(out.rc()).as(out.text()).isEqualTo(2);
        assertThat(dir).as("<<half a key set must not look like a finished one>>").doesNotExist();
    }

    @Test
    void twoRunsMakeDifferentKeys() throws Exception {
        var fx = new KeysFixture(tmp);
        var first = fx.generated();

        var second = fx.work.resolve("keys2");

        assertThat(fx.gen(second).rc()).isZero();
        assertThat(Files.readString(second.resolve("temperd.env"))).isNotEqualTo(Files.readString(first.resolve("temperd.env")));
    }

    @Test
    void theJdbcUrlsUserDatabaseAndPortAreTheNamesFilesAndNotLiterals() throws Exception {
        var fx = new KeysFixture(tmp);
        var shipped = Files.readString(KeysFixture.SRC.resolve("install/temper2-pg.names")).lines().collect(Collectors.toMap(l -> l.split(" ")[0], l -> l.split(" ")[1]));
        var first = fx.generated();
        var url = Files.readAllLines(first.resolve("temperd.env")).stream().filter(l -> l.startsWith("TERRA_DATABASE__JDBC_URL=")).findFirst().orElseThrow();

        assertThat(url).as("<<the shipped file>>").startsWith("TERRA_DATABASE__JDBC_URL=jdbc:postgresql://127.0.0.1:" + shipped.get("port") + "/" + shipped.get("db") + "?user="
                                                                + shipped.get("user") + "&password=");

        fx.pgNames("user appuser\ndb appdb\nport 55999\n");

        var second = fx.work.resolve("keys2");

        assertThat(fx.gen(second).rc()).isZero();
        assertThat(Files.readString(second.resolve("temperd.env"))).as("<<the file changed, so the URL must>>")
                                                                    .contains("jdbc:postgresql://127.0.0.1:55999/appdb?user=appuser&password=");
    }

    @Test
    void aNamesFileThatIsNotThreeLinesIsRefusedAndNoDirectoryIsLeft() throws Exception {
        var fx = new KeysFixture(tmp);

        fx.pgNames("user temper\ndb temper\n");

        var out = fx.gen(fx.work.resolve("keys"));

        assertThat(out.rc()).as(out.text()).isEqualTo(2);
        assertThat(fx.work.resolve("keys")).doesNotExist();
    }

    @Test
    void theHostsRealSshKeygenMakesAKeyTheFormatCheckAccepts() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isExecutable(Path.of("/usr/bin/ssh-keygen")), "no /usr/bin/ssh-keygen on this host");

        var fx = new KeysFixture(tmp);
        var dir = fx.work.resolve("keys");
        var out = fx.run(null, "gen", dir.toString(), "--host", KeysFixture.CONTROLLER_HOST);

        assertThat(out.rc()).as(out.text()).isZero();
        assertThat(Files.readString(dir.resolve("tunnel-key"))).startsWith("-----BEGIN OPENSSH PRIVATE KEY-----\n");
        assertThat(Files.readString(dir.resolve("tunnel-key.pub"))).startsWith("ssh-ed25519 ");

        var place = fx.place(KeysFixture.bigboyTar(dir), "--live", "0".repeat(40));

        assertThat(place.rc()).as("<<place accepts the real key>>" + place.text()).isZero();
    }

    private static List<String> names(Path tar) throws Exception {
        var p = HermeticProcess.start(new ProcessBuilder("tar", "tf", tar.toString()).redirectErrorStream(true));
        var text = new String(p.getInputStream().readAllBytes());

        p.waitFor();
        return text.lines().filter(l -> !l.isBlank()).toList();
    }
}
