package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper-keys host DIR NAME` (CTO 2026-12-10, per-host agent keys): the owner's key machine is the ONE key writer; each host gets its own agent
/// key whose entry NAME is the host (temperd polls it as that host), delivered by the existing `place`. Enforcer: temper-keys-gen `host_refusal`,
/// `private_dir_refusal` and `mint`; on the host, temper-keys `judge`/`hosts_of`. Every refused input leaves DIR byte-for-byte as it was.
class KeysHostTest {
    private static final String TIP = "0".repeat(40);

    @TempDir
    Path tmp;

    @Test
    void aKeyMintedForCloudbb14IsTheEntryCloudbb14WithTheAgentRoleOnly_andItsTarCarriesThatKey() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();
        var out = fx.host(dir, "cloudbb-14");

        assertThat(out.rc()).as(out.text()).isZero();

        var env = Files.readAllLines(dir.resolve("temperd.env"));
        var key = KeysFixture.hostKey(dir, "cloudbb-14");

        assertThat(env).as("<<the entry is the host, `-` as `_`; its one role is agent>>").contains("TERRA_API_KEYS__CLOUDBB_14__ROLES=agent");
        assertThat(env.stream().filter(l -> l.contains("CLOUDBB_14")).toList()).hasSize(2);
        assertThat(key).as("<<not the controller host's key>>").isNotEqualTo(KeysFixture.hostKey(dir, KeysFixture.CONTROLLER_HOST)).matches("[0-9a-f]{64}");
        assertThat(env).noneMatch(l -> l.startsWith("TERRA_API_KEYS__AGENT__"));

        var placed = fx.place(Files.readAllBytes(dir.resolve("agent-cloudbb-14.tar")), "--live", TIP);

        assertThat(placed.rc()).as(placed.text()).isZero();
        assertThat(Files.readString(fx.etc("agent.env"))).isEqualTo("TEMPER_AGENT_KEY=" + key + "\n");
    }

    @Test
    void theRebuiltBigboyTarCarriesTheNewEntryAndPlaceNamesTheControllersOwnAgentHost() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();

        assertThat(fx.host(dir, "cloudbb-14").rc()).isZero();
        assertThat(fx.host(dir, "cloudbb-15").rc()).isZero();

        var out = fx.place(KeysFixture.bigboyTar(dir), "--live", TIP);

        assertThat(out.rc()).as(out.text()).isZero();
        assertThat(out.out()).contains("agent.env is the key of host bigboy");
        assertThat(Files.readString(fx.etc("temperd.env"))).isEqualTo(Files.readString(dir.resolve("temperd.env")))
                                                           .contains("TERRA_API_KEYS__CLOUDBB_14__ROLES=agent\n")
                                                           .contains("TERRA_API_KEYS__CLOUDBB_15__ROLES=agent\n");
        assertThat(Files.readString(fx.etc("agent.env"))).isEqualTo("TEMPER_AGENT_KEY=" + KeysFixture.hostKey(dir, KeysFixture.CONTROLLER_HOST) + "\n");
    }

    @Test
    void mintingBigboyTwiceOrAnyHostTwiceIsRefusedAndNothingChanges() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();

        assertThat(fx.host(dir, "cloudbb-14").rc()).isZero();

        var before = snapshot(dir);

        for (var name : List.of(KeysFixture.CONTROLLER_HOST, "cloudbb-14")) {
            var out = fx.host(dir, name);

            assertThat(out.rc()).as("<<a second mint of " + name + " is a silent rotation>>" + out.text()).isEqualTo(1);
            assertThat(out.err()).contains("already minted");
            assertThat(snapshot(dir)).isEqualTo(before);
        }
    }

    @Test
    void aNameWhoseEntryWouldNotNameItAloneIsRefused_underscoreDoubleDashTrailingDashUpperCase() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();

        assertThat(fx.host(dir, "cloudbb-14").rc()).isZero();

        var before = snapshot(dir);

        for (var name : List.of("cloudbb_14", "cloud--14", "cloud-", "-cloud", "Cloudbb-15", "a".repeat(64), "", "../x")) {
            var out = fx.host(dir, name);

            assertThat(out.rc()).as("<<'" + name + "'>>" + out.text()).isEqualTo(1);
            assertThat(snapshot(dir)).isEqualTo(before);
        }
    }

    @Test
    void theBuiltInKeyNamesAreRefusedAsHosts() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();
        var before = snapshot(dir);

        for (var name : List.of("agent", "tunnel", "submit", "admin")) {
            var out = fx.host(dir, name);

            assertThat(out.rc()).as("<<" + name + ">>" + out.text()).isEqualTo(1);
            assertThat(out.err()).contains("built-in key name");
            assertThat(snapshot(dir)).isEqualTo(before);
        }
    }

    @Test
    void everyFileTheMintWritesIsMode0600_andNoSecretIsPrinted() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();
        var out = fx.host(dir, "cloudbb-14");

        assertThat(out.rc()).as(out.text()).isZero();
        for (var name : List.of("temperd.env", "bigboy.tar", "agent-cloudbb-14.tar")) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve(name)))).as(name).isEqualTo("rw-------");
        }
        for (var secret : KeysFixture.secrets(dir)) {
            assertThat(out.text()).as("<<a value reached the terminal>>").doesNotContain(secret);
        }
        try (var list = Files.list(dir)) {
            assertThat(list.map(p -> p.getFileName().toString()).filter(n -> n.startsWith(".")).toList()).as("<<no staging left>>").isEmpty();
        }
    }

    @Test
    void aGroupOrWorldWritableKeyDirIsRefusedAndNothingIsWritten() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();
        var before = snapshot(dir);

        for (var mode : List.of("rwxrwx---", "rwx---rwx", "rwxrwxrwx")) {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString(mode));

            var out = fx.host(dir, "cloudbb-14");

            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));
            assertThat(out.rc()).as("<<" + mode + ">>" + out.text()).isEqualTo(1);
            assertThat(out.err()).contains("writable");
            assertThat(snapshot(dir)).isEqualTo(before);
        }
    }

    @Test
    void placeRefusesAControllerSetWithAHostEntryNamedAgentOrAPairOfTwoNames() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();
        var members = KeysFixture.members(dir, KeysFixture.CONTROLLER_FILES);
        var env = new String(members.get("temperd.env"));

        for (var bad : List.of(env.replace("__BIGBOY__", "__AGENT__"),
                               env.replace("TERRA_API_KEYS__BIGBOY__ROLES", "TERRA_API_KEYS__CLOUDBB_14__ROLES"),
                               env.replace("TERRA_API_KEYS__BIGBOY__ROLES=agent", "TERRA_API_KEYS__BIGBOY__ROLES=admin"),
                               env.replace("__BIGBOY__", "__BIG__BOY__"))) {
            members.put("temperd.env", bad.getBytes());

            var out = fx.place(KeysFixture.tarOf(members), "--live", TIP);

            assertThat(out.rc()).as(out.text()).isEqualTo(1);
            assertThat(fx.etc("temperd.env")).doesNotExist();
        }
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
