package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper-keys check controller|agent` (INSTALL I3): the preflight other install pieces call before their first write. It refuses when a key file is
/// missing or its owner, group or mode differs from the table; it reads metadata only, never a value (I2). Every test is one input.
class KeysCheckTest {
    static final String TIP = "0123456789abcdef0123456789abcdef01234567";

    @TempDir
    Path tmp;

    KeysFixture fx;
    Path keys;

    private void placed() throws Exception {
        fx = new KeysFixture(tmp);
        keys = fx.generated();
        assertThat(fx.place(KeysFixture.bigboyTar(keys), "--live", TIP).rc()).isZero();
    }

    private void mode(String name, String perms) throws Exception {
        Files.setPosixFilePermissions(fx.etc(name), PosixFilePermissions.fromString(perms));
    }

    private long mutations() throws Exception {
        return fx.rioLog().lines().filter(l -> l.contains(" write ") || l.contains(" mkdir ") || l.contains(" remove ")).count();
    }

    @Test
    void aPlacedControllerHostPassesAndTheAnswerNamesEachFileWithItsModeAndOwner() throws Exception {
        placed();

        var out = fx.check("controller");

        assertThat(out.rc()).as(out.text()).isZero();
        assertThat(out.out()).contains("/etc/temper/temperd.env").contains("0600").contains("/etc/temper/agent.env").contains("0640").contains("root:temper");
    }

    @Test
    void aControllerEnvAtMode0644IsRefused() throws Exception {
        placed();
        mode("temperd.env", "rw-r--r--");

        var before = mutations();
        var out = fx.check("controller");

        assertThat(out.rc()).as(out.text()).isEqualTo(1);
        assertThat(out.err()).contains("temperd.env").contains("0644").contains("0600");
        assertThat(mutations()).as("<<check writes nothing>>").isEqualTo(before);
    }

    @Test
    void anAgentEnvOfGroupRootIsRefused() throws Exception {
        placed();
        fx.groupOf("agent.env", "root");

        var out = fx.check("controller");

        assertThat(out.rc()).as(out.text()).isEqualTo(1);
        assertThat(out.err()).contains("agent.env").contains("root:root");
    }

    @Test
    void aTunnelKeyAtMode0600IsRefusedBecauseTheTunnelUnitRunsAsTemper() throws Exception {
        placed();
        mode("tunnel-key", "rw-------");

        var out = fx.check("controller");

        assertThat(out.rc()).as(out.text()).isEqualTo(1);
        assertThat(out.err()).contains("tunnel-key").contains("0640");
    }

    @Test
    void aMissingKeyFileIsRefusedByName() throws Exception {
        placed();
        Files.delete(fx.etc("tunnel.env"));

        var out = fx.check("controller");

        assertThat(out.rc()).as(out.text()).isEqualTo(1);
        assertThat(out.err()).contains("tunnel.env").containsIgnoringCase("missing");
    }

    @Test
    void everyProblemIsReportedNotOnlyTheFirst() throws Exception {
        placed();
        mode("temperd.env", "rw-r--r--");
        Files.delete(fx.etc("temper2-pg.pw"));

        var out = fx.check("controller");

        assertThat(out.rc()).isEqualTo(1);
        assertThat(out.err()).contains("temperd.env").contains("temper2-pg.pw");
    }

    @Test
    void anAgentOnlyHostPassesTheAgentCheckAndFailsTheControllerCheck() throws Exception {
        fx = new KeysFixture(tmp);
        keys = fx.generated();
        assertThat(fx.place(Files.readAllBytes(keys.resolve("agent.tar")), "--live", TIP).rc()).isZero();

        assertThat(fx.check("agent").rc()).isZero();

        var controller = fx.check("controller");

        assertThat(controller.rc()).isEqualTo(1);
        assertThat(controller.err()).contains("temperd.env");
    }

    @Test
    void aSymlinkInPlaceOfAKeyFileIsRefused() throws Exception {
        placed();
        Files.delete(fx.etc("agent.env"));
        Files.createSymbolicLink(fx.etc("agent.env"), fx.etc("tunnel.env"));

        var out = fx.check("agent");

        assertThat(out.rc()).as(out.text()).isEqualTo(1);
    }

    @Test
    void aTreeTheTrustedUserDoesNotOwnIsRefused() throws Exception {
        placed();

        var out = fx.run(null, "check", "controller", "--root", fx.root.toString(), "--tools", fx.tools.toString(), "--seam-anchor", fx.work.toString(), "--seam-uid",
                         Integer.toString(fx.uid + 1));

        assertThat(out.rc()).as("<<owner is part of the table: files not owned by the trusted uid are never accepted>>" + out.text()).isEqualTo(1);
    }

    @Test
    void anUnknownSetIsAUsageError() throws Exception {
        placed();

        assertThat(fx.check("bigboy").rc()).isEqualTo(2);
    }

    @Test
    void noValueIsPrinted() throws Exception {
        placed();
        mode("agent.env", "rw-rw-rw-");

        var out = fx.check("controller");

        for (var secret : KeysFixture.secrets(keys)) {
            assertThat(out.text()).doesNotContain(secret);
        }
    }

    /// The agent's USER unit runs `check agent` as uid temper with no root (`ExecStartPre=+` grants nothing on a user unit). So the agent check may open only
    /// what temper can: agent.env (root:temper 0640, group read) and the stamp (0644). The test uid is the OWNER of the fixture files, so it stands in for
    /// temper only through this: every other key file is made unreadable (mode 0000) and the check must still pass and must not name one of them. A real
    /// group-only reader is the rehearsal row (ops/v2/cutover/REHEARSAL.md, one-generation row).
    @Test
    void checkAgentOpensOnlyAgentEnvAndTheStampSoItRunsWithoutRoot() throws Exception {
        placed();
        for (var name : java.util.List.of("temperd.env", "temper2-pg.pw", "tunnel.env", "tunnel-key")) {
            mode(name, "---------");
        }
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(fx.etc("agent.env")))).as("<<group read, no world read>>").isEqualTo("rw-r-----");

        var mark = fx.rioLog().length();
        var out = fx.check("agent");
        var calls = fx.rioLog().substring(mark);

        assertThat(out.rc()).as("<<check agent must not need the 0600 files>>" + out.text()).isZero();
        assertThat(calls).contains("/etc/temper/agent.env").contains("/etc/temper/keys.gen");
        assertThat(calls).doesNotContain("temperd.env").doesNotContain("temper2-pg.pw").doesNotContain("tunnel.env").doesNotContain("tunnel-key");
        assertThat(System.getProperty("user.name")).as("<<the seam refuses uid 0: this test runs without root>>").isNotEqualTo("root");
    }
}
