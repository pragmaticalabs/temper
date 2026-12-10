package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/// `temper-keys place [--live TIP]` (INSTALL K2, G5, G6, I2, I3): the owner pipes a tar of the key files on stdin; each file is written through root-io
/// with its mode (and group), never opened by the shell as root. DRY unless `--live <tip>`. Every test is one input.
class KeysPlaceTest {
    static final String TIP = "0123456789abcdef0123456789abcdef01234567";
    static final Map<String, String> MODES = Map.of("temperd.env", "rw-------", "temper2-pg.pw", "rw-------", "tunnel.env", "rw-------", "tunnel-key", "rw-r-----", "agent.env",
                                                    "rw-r-----");

    @TempDir
    Path tmp;

    KeysFixture fx;
    Path keys;

    private void ready() throws Exception {
        fx = new KeysFixture(tmp);
        keys = fx.generated();
    }

    private void assertNothingPlaced() throws Exception {
        assertThat(fx.noKeyFiles()).as("<<the host is untouched>>").isTrue();
        assertThat(fx.rioLog()).as("<<no write reached root-io>>").doesNotContain("write ").doesNotContain("mkdir ");
    }

    @Test
    void liveWritesTheFiveFilesWithTheOwnerAndModeOfTheTable() throws Exception {
        ready();

        var out = fx.place(KeysFixture.bigboyTar(keys), "--live", TIP);

        assertThat(out.rc()).as(out.text()).isZero();
        for (var name : KeysFixture.CONTROLLER_FILES) {
            assertThat(Files.readAllBytes(fx.etc(name))).as(name).isEqualTo(Files.readAllBytes(keys.resolve(name)));
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(fx.etc(name)))).as(name).isEqualTo(MODES.get(name));
        }
    }

    @Test
    void theGroupTemperIsRequestedForTheTunnelKeyAndAgentEnvAndForNothingElse() throws Exception {
        ready();
        assertThat(fx.place(KeysFixture.bigboyTar(keys), "--live", TIP).rc()).isZero();

        var log = fx.rioLog();

        assertThat(log).contains("write --mode 0640 --group temper /etc/temper/tunnel-key").contains("write --mode 0640 --group temper /etc/temper/agent.env");
        assertThat(log).contains("write --mode 0600 /etc/temper/temperd.env").contains("write --mode 0600 /etc/temper/temper2-pg.pw")
                       .contains("write --mode 0600 /etc/temper/tunnel.env");
        assertThat(log.lines().filter(l -> l.contains("--group")).count()).as("<<exactly two files are group temper>>").isEqualTo(2);
    }

    @Test
    void dryWritesNothingAndSaysWhatItWouldWrite() throws Exception {
        ready();

        var out = fx.place(KeysFixture.bigboyTar(keys));

        assertThat(out.rc()).as(out.text()).isZero();
        assertThat(out.out()).contains("DRY").contains("/etc/temper/temperd.env").contains("/etc/temper/agent.env");
        assertNothingPlaced();
    }

    @Test
    void theAgentTarPlacesAgentEnvOnly() throws Exception {
        ready();

        var out = fx.place(fx.agentTar(keys), "--live", TIP);

        assertThat(out.rc()).as(out.text()).isZero();
        assertThat(Files.readString(fx.etc("agent.env"))).as("<<the cloud host's own key>>").isEqualTo("TEMPER_AGENT_KEY=" + KeysFixture.hostKey(keys, KeysFixture.CLOUD_HOST) + "\n");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(fx.etc("agent.env")))).isEqualTo("rw-r-----");
        for (var name : List.of("temperd.env", "temper2-pg.pw", "tunnel.env", "tunnel-key")) {
            assertThat(fx.etc(name)).as("<<a cloud host gets agent.env only: " + name + ">>").doesNotExist();
        }
    }

    @Test
    void noSecretValueReachesTheTerminalTheLogOrTheLedgerInDryOrLive() throws Exception {
        ready();

        var dry = fx.place(KeysFixture.bigboyTar(keys));
        var live = fx.place(KeysFixture.bigboyTar(keys), "--live", TIP);
        var check = fx.check("controller");
        var everything = dry.text() + live.text() + check.text() + fx.rioLog();

        assertThat(live.rc()).as(live.text()).isZero();
        for (var secret : KeysFixture.secrets(keys)) {
            assertThat(everything).as("<<a value was printed or logged>>").doesNotContain(secret);
        }
    }

    @Test
    void anExtraMemberRefusesTheWholeTarAndNothingIsWritten() throws Exception {
        ready();

        var members = KeysFixture.members(keys, KeysFixture.CONTROLLER_FILES);

        members.put("authorized_keys", "ssh-ed25519 AAAA evil\n".getBytes());

        var out = fx.place(KeysFixture.tarOf(members), "--live", TIP);

        assertThat(out.rc()).as(out.text()).isEqualTo(1);
        assertNothingPlaced();
    }

    @Test
    void aMissingMemberOfTheFiveRefusesAndNothingIsWritten() throws Exception {
        ready();

        var members = KeysFixture.members(keys, KeysFixture.CONTROLLER_FILES);

        members.remove("tunnel.env");

        var out = fx.place(KeysFixture.tarOf(members), "--live", TIP);

        assertThat(out.rc()).as(out.text()).isEqualTo(1);
        assertNothingPlaced();
    }

    @Test
    void aMemberNamedWithADotDotOrASlashIsRefused() throws Exception {
        ready();
        for (var name : List.of("../agent.env", "etc/temper/agent.env", "/etc/temper/agent.env", "./agent.env")) {
            var out = fx.place(KeysFixture.tarOf(Map.of(name, Files.readAllBytes(keys.resolve("agent.env")))), "--live", TIP);

            assertThat(out.rc()).as(name + ": " + out.text()).isEqualTo(1);
        }
        assertNothingPlaced();
    }

    @Test
    void aSymlinkOrDirectoryMemberIsRefused() throws Exception {
        ready();

        var agent = Files.readAllBytes(keys.resolve("agent.env"));
        var link = new ArrayList<>(List.of(new KeysFixture.Entry("agent.env", '2', new byte[0], "/etc/shadow")));
        var dir = new ArrayList<>(List.of(new KeysFixture.Entry("agent.env", '5', new byte[0], "")));
        var twice = new ArrayList<>(List.of(KeysFixture.Entry.file("agent.env", agent), KeysFixture.Entry.file("agent.env", agent)));

        for (var entries : List.of(link, dir, twice)) {
            var out = fx.place(KeysFixture.tar(entries), "--live", TIP);

            assertThat(out.rc()).as(entries.get(0).type() + ": " + out.text()).isEqualTo(1);
        }
        assertNothingPlaced();
    }

    @Test
    void anAgentKeyThatIsNoneOfTheControllersHostKeysIsRefused() throws Exception {
        ready();

        var members = KeysFixture.members(keys, KeysFixture.CONTROLLER_FILES);

        members.put("agent.env", ("TEMPER_AGENT_KEY=" + "ab".repeat(32) + "\n").getBytes());

        var out = fx.place(KeysFixture.tarOf(members), "--live", TIP);

        assertThat(out.rc()).as("<<the agent would be locked out at the first poll>>" + out.text()).isEqualTo(1);
        assertNothingPlaced();
    }

    @Test
    void aTunnelKeyThatIsNotTheControllersTunnelKeyIsRefused() throws Exception {
        ready();

        var members = KeysFixture.members(keys, KeysFixture.CONTROLLER_FILES);

        members.put("tunnel.env", ("TEMPER_TUNNEL_KEY=" + "ef".repeat(32) + "\n").getBytes());

        var out = fx.place(KeysFixture.tarOf(members), "--live", TIP);

        assertThat(out.rc()).as("<<the tunnel would be refused at its first post>>" + out.text()).isEqualTo(1);
        assertNothingPlaced();
    }

    @Test
    void aPasswordThatIsNotTheOneInTheJdbcUrlIsRefused() throws Exception {
        ready();

        var members = KeysFixture.members(keys, KeysFixture.CONTROLLER_FILES);

        members.put("temper2-pg.pw", ("cd".repeat(24) + "\n").getBytes());

        var out = fx.place(KeysFixture.tarOf(members), "--live", TIP);

        assertThat(out.rc()).as(out.text()).isEqualTo(1);
        assertNothingPlaced();
    }

    @Test
    void aBlankApiKeyIsRefused() throws Exception {
        ready();

        var members = KeysFixture.members(keys, KeysFixture.CONTROLLER_FILES);
        var env = new String(members.get("temperd.env")).replaceAll("(?m)^TERRA_API_KEYS__ADMIN__KEY=.*$", "TERRA_API_KEYS__ADMIN__KEY=");

        members.put("temperd.env", env.getBytes());

        var out = fx.place(KeysFixture.tarOf(members), "--live", TIP);

        assertThat(out.rc()).as("<<Terra refuses to start on a blank key>>" + out.text()).isEqualTo(1);
        assertNothingPlaced();
    }

    @Test
    void theSameValueForTwoApiKeysIsRefused() throws Exception {
        ready();

        var members = KeysFixture.members(keys, KeysFixture.CONTROLLER_FILES);
        var env = new String(members.get("temperd.env"));
        var admin = env.lines().filter(l -> l.startsWith("TERRA_API_KEYS__ADMIN__KEY=")).findFirst().orElseThrow();
        var submit = env.lines().filter(l -> l.startsWith("TERRA_API_KEYS__SUBMIT__KEY=")).findFirst().orElseThrow();

        members.put("temperd.env", env.replace(submit, "TERRA_API_KEYS__SUBMIT__KEY=" + admin.substring(admin.indexOf('=') + 1)).getBytes());

        var out = fx.place(KeysFixture.tarOf(members), "--live", TIP);

        assertThat(out.rc()).as("<<a submit key that is the admin key makes a submitter an admin>>" + out.text()).isEqualTo(1);
        assertNothingPlaced();
    }

    @Test
    void anExtraLineInTheControllerEnvIsRefused() throws Exception {
        ready();

        var members = KeysFixture.members(keys, KeysFixture.CONTROLLER_FILES);

        members.put("temperd.env", (new String(members.get("temperd.env")) + "JAVA_TOOL_OPTIONS=-javaagent:/tmp/x.jar\n").getBytes());

        var out = fx.place(KeysFixture.tarOf(members), "--live", TIP);

        assertThat(out.rc()).as(out.text()).isEqualTo(1);
        assertNothingPlaced();
    }

    @Test
    void aTunnelKeyThatIsNotAnOpensshPrivateKeyIsRefused() throws Exception {
        ready();

        var members = KeysFixture.members(keys, KeysFixture.CONTROLLER_FILES);

        members.put("tunnel-key", "not a key\n".getBytes());

        var out = fx.place(KeysFixture.tarOf(members), "--live", TIP);

        assertThat(out.rc()).as(out.text()).isEqualTo(1);
        assertNothingPlaced();
    }

    @Test
    void aJdbcUrlThatDisagreesWithTheNamesFileIsRefused() throws Exception {
        ready();
        fx.pgNames("user temper\ndb temper\nport 55443\n");

        var out = fx.place(KeysFixture.bigboyTar(keys), "--live", TIP);

        assertThat(out.rc()).as("<<the file changed, the URL did not: the controller would dial the wrong database>>" + out.text()).isEqualTo(1);
        assertNothingPlaced();
    }

    @Test
    void aKeySetMadeFromAChangedNamesFileIsAcceptedWhenTheFileIsTheSame() throws Exception {
        fx = new KeysFixture(tmp);
        fx.pgNames("user appuser\ndb appdb\nport 55999\n");
        keys = fx.generated();

        var out = fx.place(KeysFixture.bigboyTar(keys), "--live", TIP);

        assertThat(out.rc()).as(out.text()).isZero();
    }

    @Test
    void liveNeedsAHexTip() throws Exception {
        ready();
        for (var tip : List.of("", "zz", "not-a-sha")) {
            var out = fx.place(KeysFixture.bigboyTar(keys), "--live", tip);

            assertThat(out.rc()).as("tip '" + tip + "': " + out.text()).isNotZero();
        }
        assertNothingPlaced();
    }

    @Test
    void aFakeRootWithoutTheSeamIsRefused() throws Exception {
        ready();

        var out = fx.run(KeysFixture.bigboyTar(keys), "place", "--host", KeysFixture.CONTROLLER_HOST, "--root", fx.root.toString());

        // rc 1 is the refusal; rc 2 would be a usage error that never reached the seam check
        assertThat(out.rc()).as("<<--root is for tests and comes with the seam>>" + out.text()).isEqualTo(1);
        assertNothingPlaced();
    }

    @Test
    void aLiveRunAsAnUnprivilegedUserOnTheRealRootIsRefusedBeforeAnyWrite() throws Exception {
        assumeFalse("root".equals(System.getProperty("user.name")), "the real root would be written");
        ready();

        var out = fx.run(KeysFixture.bigboyTar(keys), "place", "--host", KeysFixture.CONTROLLER_HOST, "--live", TIP);

        assertThat(out.rc()).as(out.text()).isEqualTo(1);
        assertThat(out.err()).containsIgnoringCase("root");
        assertThat(fx.rioLog()).doesNotContain("write ");
    }

    @Test
    void aGroupThatDidNotTakeIsRedAfterTheWrite() throws Exception {
        ready();
        fx.groupOf("agent.env", "root");

        var out = fx.place(KeysFixture.bigboyTar(keys), "--live", TIP);

        assertThat(out.rc()).as("<<the post-check reads the group the host reports>>" + out.text()).isEqualTo(2);
        assertThat(out.err()).contains("agent.env");
    }

    @Test
    void aSecondLiveRunReplacesTheFilesAndStaysCorrect() throws Exception {
        ready();
        assertThat(fx.place(KeysFixture.bigboyTar(keys), "--live", TIP).rc()).isZero();

        var again = fx.place(KeysFixture.bigboyTar(keys), "--live", TIP);

        assertThat(again.rc()).as(again.text()).isZero();
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(fx.etc("temperd.env")))).isEqualTo("rw-------");
    }
}
