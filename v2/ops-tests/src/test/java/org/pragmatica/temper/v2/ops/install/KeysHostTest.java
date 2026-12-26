package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.HermeticProcess;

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

        assertThat(names(dir.resolve("agent-cloudbb-14.tar"))).containsExactly("agent.env", "agent.host");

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
        assertThat(out.out()).contains("agent.env is the key of host bigboy, and this machine is host bigboy");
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

    // ---- place --host (CTO 2026-12-10 ruling 1): the tar is placed only as the host it was made for, on the machine that IS that host ----

    @Test
    void placeRefusesAControllerSetWhoseAgentKeyIsAnotherHostsKey_keySwap() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();

        assertThat(fx.host(dir, "cloudbb-14").rc()).isZero();

        var members = KeysFixture.members(dir, KeysFixture.CONTROLLER_FILES);

        members.put("agent.env", ("TEMPER_AGENT_KEY=" + KeysFixture.hostKey(dir, "cloudbb-14") + "\n").getBytes());

        var out = fx.place(KeysFixture.tarOf(members), "--host", "bigboy", "--live", TIP);

        assertThat(out.rc()).as("<<bigboy's agent would poll as cloudbb-14>>" + out.text()).isEqualTo(1);
        assertThat(out.err()).contains("not the key of host bigboy");
        assertThat(fx.noKeyFiles()).isTrue();
    }

    @Test
    void placeRefusesAnotherHostsAgentTar_andATarNamedForAnotherHost() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();

        assertThat(fx.host(dir, "cloudbb-15").rc()).isZero();

        var out = fx.place(Files.readAllBytes(dir.resolve("agent-cloudbb-15.tar")), "--host", "cloudbb-14", "--live", TIP);

        assertThat(out.rc()).as("<<c15's key on c14 would poll as cloudbb-15>>" + out.text()).isEqualTo(1);
        assertThat(out.err()).contains("agent.host does not name host cloudbb-14");

        var controller = fx.place(KeysFixture.bigboyTar(dir), "--host", "cloudbb-15", "--live", TIP);

        assertThat(controller.rc()).as("<<bigboy.tar as cloudbb-15>>" + controller.text()).isEqualTo(1);
        assertThat(fx.noKeyFiles()).isTrue();
    }

    @Test
    void placeRefusesAWellFormedHostOnTheWrongMachine_byTheProvisionersTerms() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();

        assertThat(fx.host(dir, "cloudbb-14").rc()).isZero();
        fx.machine = "cloudbb-15";

        var agent = fx.place(Files.readAllBytes(dir.resolve("agent-cloudbb-14.tar")), "--host", "cloudbb-14", "--live", TIP);

        assertThat(agent.rc()).as("<<c14's tar, named c14, on the machine c15>>" + agent.text()).isEqualTo(1);
        assertThat(agent.err()).contains("this machine is host cloudbb-15");

        var controller = fx.place(KeysFixture.bigboyTar(dir), "--host", "bigboy", "--live", TIP);

        assertThat(controller.rc()).as("<<bigboy.tar on c15>>" + controller.text()).isEqualTo(1);
        assertThat(fx.noKeyFiles()).isTrue();
    }

    @Test
    void placeRefusesAMachineWithNoTermsAndAPlaceWithNoHost() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();
        var noHost = fx.run(KeysFixture.bigboyTar(dir), java.util.stream.Stream.concat(java.util.stream.Stream.of("place"), fx.rootOptions().stream())
                                                                                 .toArray(String[]::new));

        assertThat(noHost.rc()).as("<<--host is required>>" + noHost.text()).isEqualTo(2);

        var withHost = new java.util.ArrayList<>(List.of("place", "--host", "bigboy", "--live", TIP));

        withHost.addAll(fx.rootOptions());

        var out = fx.run(KeysFixture.bigboyTar(dir), withHost.toArray(String[]::new));

        assertThat(out.rc()).as("<<an unprovisioned machine>>" + out.text()).isEqualTo(1);
        assertThat(out.err()).contains("/etc/temper/terms is missing");
        assertThat(fx.noKeyFiles()).isTrue();
    }

    // ---- a stopped mint is RESTARTABLE (CTO 2026-12-10, ruling 2 revised): a re-run finishes it with the key temperd.env holds, no new secret ----

    @Test
    void aMintStoppedBetweenItsRenames_isFinishedByARerunWithTheSameKey() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();
        var bigboy = Files.readAllBytes(dir.resolve("bigboy.tar"));

        // the second rename (bigboy.tar) fails for real: the mint stops after temperd.env was replaced, before either tar
        Files.delete(dir.resolve("bigboy.tar"));
        Files.createDirectory(dir.resolve("bigboy.tar"));

        var stopped = fx.host(dir, "cloudbb-14");

        assertThat(stopped.rc()).as(stopped.text()).isEqualTo(2);
        Files.delete(dir.resolve("bigboy.tar"));
        Files.write(dir.resolve("bigboy.tar"), bigboy);
        Files.setPosixFilePermissions(dir.resolve("bigboy.tar"), PosixFilePermissions.fromString("rw-------"));

        var env = Files.readString(dir.resolve("temperd.env"));
        var key = KeysFixture.hostKey(dir, "cloudbb-14");

        assertThat(dir.resolve("agent-cloudbb-14.tar")).as("<<stopped before the agent tar>>").doesNotExist();

        var other = fx.host(dir, "cloudbb-15");

        assertThat(other.rc()).as("<<another host waits for the stopped one>>" + other.text()).isEqualTo(1);
        assertThat(other.err()).contains("finish it first").contains("temper-keys host " + dir + " cloudbb-14");

        var rerun = fx.host(dir, "cloudbb-14");

        assertThat(rerun.rc()).as(rerun.text()).isZero();
        assertThat(rerun.out()).contains("finished the stopped mint of host cloudbb-14").contains("no new secret");
        assertRebuiltFrom(dir, env, key);
        assertThat(fx.place(KeysFixture.bigboyTar(dir), "--live", TIP).rc()).isZero();
    }

    @Test
    void aMintStoppedBeforeItsAgentTar_isFinishedByARerunWithTheSameKey() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();

        assertThat(fx.host(dir, "cloudbb-14").rc()).isZero();
        // the state a stop between the second and the third rename leaves: temperd.env and bigboy.tar carry the host, its agent tar is absent
        Files.delete(dir.resolve("agent-cloudbb-14.tar"));

        var env = Files.readString(dir.resolve("temperd.env"));
        var rerun = fx.host(dir, "cloudbb-14");

        assertThat(rerun.rc()).as(rerun.text()).isZero();
        assertRebuiltFrom(dir, env, KeysFixture.hostKey(dir, "cloudbb-14"));
        assertThat(fx.host(dir, "cloudbb-14").rc()).as("<<finished, so a duplicate again>>").isEqualTo(1);
    }

    @Test
    void aHostATarCarriesButTemperdEnvDoesNot_isRefused_theReverseHalfState() throws Exception {
        var fx = new KeysFixture(tmp);
        var dir = fx.generated();

        assertThat(fx.host(dir, "cloudbb-14").rc()).isZero();

        var dropped = Files.readAllLines(dir.resolve("temperd.env")).stream().filter(l -> !l.contains("CLOUDBB_14")).map(l -> l + "\n")
                           .collect(java.util.stream.Collectors.joining());

        Files.writeString(dir.resolve("temperd.env"), dropped);

        var before = snapshot(dir);
        var both = fx.host(dir, "cloudbb-14");

        assertThat(both.rc()).as("<<both tars carry it, temperd.env does not>>" + both.text()).isEqualTo(1);
        assertThat(both.err()).contains("not in").contains("temperd.env");
        assertThat(snapshot(dir)).isEqualTo(before);

        // the agent tar alone: bigboy.tar rebuilt without the host by another mint first
        assertThat(fx.host(dir, "cloudbb-15").rc()).isZero();

        var tarOnly = fx.host(dir, "cloudbb-14");

        assertThat(tarOnly.rc()).as("<<only agent-cloudbb-14.tar carries it>>" + tarOnly.text()).isEqualTo(1);
    }

    /// A finished re-run: temperd.env is byte-for-byte what the stopped mint left (no new secret), bigboy.tar carries exactly it, and the agent tar
    /// carries exactly the entry's key.
    private static void assertRebuiltFrom(Path dir, String env, String key) throws Exception {
        assertThat(Files.readString(dir.resolve("temperd.env"))).as("<<no new secret>>").isEqualTo(env);
        assertThat(member(dir.resolve("bigboy.tar"), "temperd.env")).isEqualTo(env);
        assertThat(member(dir.resolve("agent-cloudbb-14.tar"), "agent.env")).as("<<the rebuilt tar's key is temperd.env's>>").isEqualTo("TEMPER_AGENT_KEY=" + key + "\n");
        assertThat(member(dir.resolve("agent-cloudbb-14.tar"), "agent.host")).isEqualTo("cloudbb-14\n");
        for (var name : List.of("temperd.env", "bigboy.tar", "agent-cloudbb-14.tar")) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve(name)))).as(name).isEqualTo("rw-------");
        }
    }

    private static String member(Path tar, String name) throws Exception {
        var p = HermeticProcess.start(new ProcessBuilder("tar", "xOf", tar.toString(), name));
        var text = new String(p.getInputStream().readAllBytes());

        assertThat(p.waitFor()).as("tar xOf " + tar + " " + name).isZero();
        return text;
    }

    private static List<String> names(Path tar) throws Exception {
        var p = HermeticProcess.start(new ProcessBuilder("tar", "tf", tar.toString()).redirectErrorStream(true));
        var text = new String(p.getInputStream().readAllBytes());

        p.waitFor();
        return text.lines().filter(l -> !l.isBlank()).toList();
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
