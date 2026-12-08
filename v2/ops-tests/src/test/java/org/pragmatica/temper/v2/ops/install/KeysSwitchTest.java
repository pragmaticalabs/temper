package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// INSTALL K2 / G11 / C-V268-R1 F1: the live key set is always ONE generation, and no reader that asks (`check`) ever accepts a mixed one. The switch from
/// one set to the next is a run of `place --live` that is killed here after its k-th key file (the fixture's root-io wrapper SIGKILLs the script); the
/// stamp `/etc/temper/keys.gen` is the non-secret fact `check` reads (I2: no key file's content is read). Every test is one input.
class KeysSwitchTest {
    static final String TIP = "0123456789abcdef0123456789abcdef01234567";
    static final Pattern STAMP = Pattern.compile("(switching|complete) (controller|agent) [0-9a-f]{16}\n");

    @TempDir
    Path tmp;

    KeysFixture fx;
    Path first;
    Path second;

    /// The host holds generation one; generation two is a different tar made by the owner.
    private void rotating() throws Exception {
        fx = new KeysFixture(tmp);
        first = fx.generated();
        second = fx.work.resolve("keys2");

        var made = fx.gen(second);

        assertThat(made.rc()).as(made.text()).isZero();
        assertThat(fx.place(KeysFixture.bigboyTar(first), "--live", TIP).rc()).isZero();
        assertThat(fx.check("controller").rc()).as("<<generation one is whole>>").isZero();
    }

    private String generation(String checkOut) {
        var line = checkOut.lines().filter(l -> l.contains("keys.gen")).findFirst().orElse("");

        return line.substring(line.lastIndexOf(' ') + 1);
    }

    private boolean holds(Path dir, String name) throws Exception {
        return java.util.Arrays.equals(Files.readAllBytes(fx.etc(name)), Files.readAllBytes(dir.resolve(name)));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5})
    void aPlaceKilledAfterItsKthKeyFileLeavesAMixedSetThatCheckRefuses(int k) throws Exception {
        rotating();
        fx.killAfterKeyWrites(k);

        var killed = fx.place(KeysFixture.bigboyTar(second), "--live", TIP);

        assertThat(killed.rc()).as("<<the fixture killed place: " + killed.text() + ">>").isNotZero().isNotEqualTo(1).isNotEqualTo(2);
        long moved = KeysFixture.CONTROLLER_FILES.stream().filter(n -> {
            try {
                return holds(second, n);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }).count();

        assertThat(moved).as("<<the kill left exactly k files of generation two: a mixed set>>").isEqualTo(k);
        fx.noKill();

        var check = fx.check("controller");

        assertThat(check.rc()).as("<<a reader that asks must not be told a mixed set is fine>>" + check.text()).isEqualTo(1);
        assertThat(check.err()).containsIgnoringCase("interrupted").contains("place --live");
        assertThat(fx.check("agent").rc()).as("<<the agent's key is part of the same switch>>").isEqualTo(1);
    }

    @Test
    void aRerunOfPlaceWithTheSameTarCompletesTheHalfDoneSwitch() throws Exception {
        rotating();
        fx.killAfterKeyWrites(2);
        assertThat(fx.place(KeysFixture.bigboyTar(second), "--live", TIP).rc()).isNotZero();
        fx.noKill();
        assertThat(fx.check("controller").rc()).as("<<red between the kill and the re-run>>").isEqualTo(1);

        var rerun = fx.place(KeysFixture.bigboyTar(second), "--live", TIP);

        assertThat(rerun.rc()).as(rerun.text()).isZero();
        for (var name : KeysFixture.CONTROLLER_FILES) {
            assertThat(holds(second, name)).as(name + " moved to generation two").isTrue();
        }

        var check = fx.check("controller");

        assertThat(check.rc()).as(check.text()).isZero();
    }

    @Test
    void aNewTarMovesEveryFileAndTheStampToTheNewGeneration() throws Exception {
        rotating();

        var before = generation(fx.check("controller").out());
        var out = fx.place(KeysFixture.bigboyTar(second), "--live", TIP);

        assertThat(out.rc()).as(out.text()).isZero();
        for (var name : KeysFixture.CONTROLLER_FILES) {
            assertThat(holds(second, name)).as(name + " is generation two").isTrue();
            assertThat(holds(first, name)).as(name + " is no longer generation one").isFalse();
        }

        var after = fx.check("controller");

        assertThat(after.rc()).as(after.text()).isZero();
        assertThat(before).as("<<the stamp names generation one>>").matches("[0-9a-f]{16}");
        assertThat(generation(after.out())).as("<<the stamp moved with the files>>").matches("[0-9a-f]{16}").isNotEqualTo(before);
    }

    @Test
    void theStampIsNonSecretAndWorldReadable() throws Exception {
        rotating();

        var stamp = Files.readString(fx.etc("keys.gen"));

        assertThat(stamp).matches(STAMP.pattern());
        assertThat(stamp).startsWith("complete controller ");
        assertThat(java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(fx.etc("keys.gen")))).isEqualTo("rw-r--r--");
        for (var secret : KeysFixture.secrets(first)) {
            assertThat(stamp).doesNotContain(secret);
        }
        assertThat(fx.rioLog()).as("<<the stamp is written through root-io, with its mode>>").contains("write --mode 0644 /etc/temper/keys.gen");
    }

    @Test
    void aSetWithNoStampIsRefusedBecauseNoPlaceCompletedIt() throws Exception {
        rotating();
        Files.delete(fx.etc("keys.gen"));

        var out = fx.check("controller");

        assertThat(out.rc()).as(out.text()).isEqualTo(1);
        assertThat(out.err()).contains("keys.gen");
    }

    @Test
    void aStampNamingAnotherSetOrNoStateIsRefused() throws Exception {
        rotating();
        for (var text : List.of("complete agent 0123456789abcdef\n", "switching controller 0123456789abcdef\n", "complete controller 0123\n", "complete controller 0123456789abcdef", "\n")) {
            Files.writeString(fx.etc("keys.gen"), text);

            var out = fx.check("controller");

            assertThat(out.rc()).as("stamp '" + text.strip() + "': " + out.text()).isEqualTo(1);
        }
    }

    @Test
    void anAgentOnlyPlaceStampsTheAgentSetAndAControllerHostRefusesItAsAControllerSet() throws Exception {
        rotating();
        assertThat(fx.place(java.nio.file.Files.readAllBytes(second.resolve("agent.tar")), "--live", TIP).rc()).isZero();

        assertThat(fx.check("agent").rc()).as("<<agent.env is whole>>").isZero();

        var controller = fx.check("controller");

        assertThat(controller.rc()).as("<<the other four files are still generation one: the stamp says only agent.env moved>>" + controller.text()).isEqualTo(1);
    }

    @Test
    void aDryRunWritesNoStamp() throws Exception {
        rotating();

        var before = Files.readString(fx.etc("keys.gen"));

        assertThat(fx.place(KeysFixture.bigboyTar(second)).rc()).isZero();
        assertThat(Files.readString(fx.etc("keys.gen"))).isEqualTo(before);
    }

    @Test
    void aKillBeforeAnyWriteLeavesGenerationOneWholeAndCheckGreen() throws Exception {
        rotating();

        var refused = fx.place("not a tar".getBytes(), "--live", TIP);

        assertThat(refused.rc()).isEqualTo(1);
        assertThat(fx.check("controller").rc()).as("<<a refused place changed nothing>>").isZero();
        for (var name : KeysFixture.CONTROLLER_FILES) {
            assertThat(holds(first, name)).isTrue();
        }
    }
}
