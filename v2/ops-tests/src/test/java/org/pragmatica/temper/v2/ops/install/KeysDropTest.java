package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper-keys drop DIR NAME` (cattle phase 1, design §4 step 2): a deleted host's agent key leaves the set. Its two temperd.env lines go,
/// bigboy.tar is rebuilt from the new temperd.env, and agent-NAME.tar goes. The renames run temperd.env first, the set's authority, so a
/// stop leaves a state that a re-run of `drop` finishes. Enforcer: temper-keys-gen `drop`. Every refused input leaves DIR byte for byte as it was.
class KeysDropTest {
    private static final String TIP = "0".repeat(40);

    @TempDir
    Path tmp;

    @Test
    void aDropRemovesTheHostsEntryAndTar_andRebuildsBigboyTarWithoutIt_leavingEveryOtherHost() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();

        assertThat(fx.host(dir, "cloudbb-14").rc()).isZero();
        assertThat(fx.host(dir, "cloudbb-15").rc()).isZero();

        var envBefore = Files.readString(dir.resolve("temperd.env"));
        var agent15 = Files.readAllBytes(dir.resolve("agent-cloudbb-15.tar"));
        var out = fx.drop(dir, "cloudbb-14");

        assertThat(out.rc()).as(out.text()).isZero();

        var env = Files.readString(dir.resolve("temperd.env"));

        assertThat(env).as("<<exactly the two lines of the entry are gone>>")
                       .isEqualTo(envBefore.lines().filter(l -> !l.startsWith("TERRA_API_KEYS__CLOUDBB_14__")).map(l -> l + "\n").reduce("", String::concat));
        assertThat(env).contains("TERRA_API_KEYS__CLOUDBB_15__ROLES=agent\n").doesNotContain("CLOUDBB_14");
        assertThat(dir.resolve("agent-cloudbb-14.tar")).doesNotExist();
        assertThat(Files.readAllBytes(dir.resolve("agent-cloudbb-15.tar"))).isEqualTo(agent15);
        for (var name : List.of("temperd.env", "bigboy.tar")) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve(name)))).as(name).isEqualTo("rw-------");
        }

        var placed = fx.place(KeysFixture.bigboyTar(dir), "--live", TIP);

        assertThat(placed.rc()).as(placed.text()).isZero();
        assertThat(Files.readString(fx.etc("temperd.env"))).as("<<bigboy.tar carries the new temperd.env>>").isEqualTo(env);
        for (var name : List.of("temper2-pg.pw", "tunnel.env", "tunnel-key", "agent.env")) {
            assertThat(Files.readAllBytes(fx.etc(name))).as("<<%s unchanged>>", name).isEqualTo(Files.readAllBytes(dir.resolve(name)));
        }
    }

    @Test
    void noSecretIsPrinted_andNoStagingIsLeft() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();

        assertThat(fx.host(dir, "cloudbb-14").rc()).isZero();

        var secrets = KeysFixture.secrets(dir);
        var out = fx.drop(dir, "cloudbb-14");

        assertThat(out.rc()).as(out.text()).isZero();
        for (var secret : secrets) {
            assertThat(out.text()).as("<<a value reached the terminal>>").doesNotContain(secret);
        }
        try (var list = Files.list(dir)) {
            assertThat(list.map(p -> p.getFileName().toString()).filter(n -> n.startsWith(".")).toList()).as("<<no staging left>>").isEmpty();
        }
    }

    @Test
    void anAbsentName_isRefused_andNothingIsWritten() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();

        assertThat(fx.host(dir, "cloudbb-14").rc()).isZero();

        var before = snapshot(dir);
        var out = fx.drop(dir, "cloudbb-15");

        assertThat(out.rc()).as(out.text()).isEqualTo(1);
        assertThat(out.err()).contains("cloudbb-15").contains("not in");
        assertThat(snapshot(dir)).isEqualTo(before);
    }

    @Test
    void aBuiltInName_orTheControllerHost_orABadName_isRefused_andNothingIsWritten() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();
        var before = snapshot(dir);

        for (var name : List.of("agent", "tunnel", "submit", "admin")) {
            var out = fx.drop(dir, name);

            assertThat(out.rc()).as("<<" + name + ">>" + out.text()).isEqualTo(1);
            assertThat(out.err()).contains("built-in key name");
            assertThat(snapshot(dir)).isEqualTo(before);
        }

        var controller = fx.drop(dir, KeysFixture.CONTROLLER_HOST);

        assertThat(controller.rc()).as(controller.text()).isEqualTo(1);
        assertThat(controller.err()).contains("controller host");
        assertThat(snapshot(dir)).isEqualTo(before);

        for (var name : List.of("Cloudbb-14", "cloudbb_14", "cloudbb--14", "")) {
            var out = fx.drop(dir, name);

            assertThat(out.rc()).as("<<" + name + ">>" + out.text()).isEqualTo(1);
            assertThat(snapshot(dir)).isEqualTo(before);
        }
    }

    @Test
    void aDropStoppedAfterTemperdEnv_isFinishedByARerun() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();

        assertThat(fx.host(dir, "cloudbb-14").rc()).isZero();

        var bigboy = Files.readAllBytes(dir.resolve("bigboy.tar"));

        // the second rename (bigboy.tar) fails for real: the drop stops after temperd.env was replaced
        Files.delete(dir.resolve("bigboy.tar"));
        Files.createDirectory(dir.resolve("bigboy.tar"));

        var stopped = fx.drop(dir, "cloudbb-14");

        assertThat(stopped.rc()).as(stopped.text()).isEqualTo(2);
        assertThat(stopped.err()).contains("temper-keys drop " + dir + " cloudbb-14");
        Files.delete(dir.resolve("bigboy.tar"));
        Files.write(dir.resolve("bigboy.tar"), bigboy);
        Files.setPosixFilePermissions(dir.resolve("bigboy.tar"), PosixFilePermissions.fromString("rw-------"));
        assertThat(Files.readString(dir.resolve("temperd.env"))).doesNotContain("CLOUDBB_14");

        var rerun = fx.drop(dir, "cloudbb-14");

        assertThat(rerun.rc()).as(rerun.text()).isZero();
        assertThat(rerun.out()).contains("finished the stopped drop of host cloudbb-14");
        assertThat(KeysFixture.tarText(KeysFixture.bigboyTar(dir), "temperd.env")).isEqualTo(Files.readString(dir.resolve("temperd.env")));
        assertThat(dir.resolve("agent-cloudbb-14.tar")).doesNotExist();
        assertThat(fx.drop(dir, "cloudbb-14").rc()).as("<<finished, so absent now>>").isEqualTo(1);
        assertThat(fx.host(dir, "cloudbb-14").rc()).as("<<a dropped name can be minted again, with a new key>>").isZero();
    }

    private static Map<String, String> snapshot(Path dir) throws Exception {
        var map = new java.util.TreeMap<String, String>();

        try (var list = Files.list(dir)) {
            for (var path : list.toList()) {
                map.put(path.getFileName().toString(), java.util.HexFormat.of().formatHex(Files.readAllBytes(path))
                                                       + PosixFilePermissions.toString(Files.getPosixFilePermissions(path)));
            }
        }
        return map;
    }
}
