package org.pragmatica.temper.v2.ops.oomd;

import org.pragmatica.temper.v2.ops.HermeticProcess;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

import static org.pragmatica.temper.v2.ops.oomd.OomdHost.USER_ROW;

/// C-OOMD-NO-IS-INVALID (CTO 2026-12-07, v265a F1): `ManagedOOMMemoryPressure=no` is not a systemd value (only `auto` and `kill`), so the
/// manager of uid temper inherits `kill` from row 1 (`user@.service.d`, installed by `oomd-dropins on`). The invariant (FI22): systemd-oomd
/// never acts on uid temper's user manager; the mechanism: `user@<T>.service.d/90-temper.conf` (written by the seed-host PR, not here) sets
/// `=auto`, which replaces `kill` because the instance drop-in and the later name win. Each test reads the EFFECTIVE value from the fake
/// `systemctl show user@<uid>.service -p ManagedOOMMemoryPressure`, whose merge follows systemd: files of `user@.service.d` and
/// `user@<uid>.service.d` sorted by name (the instance after the template on a tie), the last VALID value wins, an invalid one is ignored.
class OomdEffectiveValueTest {
    static final String TEMPER = "1001";
    static final String OWNER = "1000";
    static final String INSTANCE_DIR = "etc/systemd/system/user@" + TEMPER + ".service.d/";

    @TempDir
    Path tmp;

    private OomdHost hostWithRowOne() throws Exception {
        var h = OomdHost.create(tmp);

        h.flag("pkg");
        assertThat(h.run("on").rc()).as("<<on installs row 1>>").isZero();
        assertThat(h.get(USER_ROW)).as("<<row 1 is the kill default>>").contains("ManagedOOMMemoryPressure=kill");
        return h;
    }

    /// What `systemctl show user@<uid>.service -p ManagedOOMMemoryPressure` prints on the fake host (the whole output, rc included on failure).
    private static String effective(OomdHost h, String uid) throws IOException, InterruptedException {
        var builder = HermeticProcess.cleared(HermeticProcess.builder(h.base.resolve("bin/systemctl").toString(),
                                                                      "show",
                                                                      "user@" + uid + ".service",
                                                                      "-p",
                                                                      "ManagedOOMMemoryPressure"));

        builder.environment().put("PATH", "/usr/bin:/bin");
        builder.redirectErrorStream(true);
        var process = HermeticProcess.start(builder);
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();

        assertThat(process.waitFor(30, TimeUnit.SECONDS)).as("<<the fake show returns>>").isTrue();
        return process.exitValue() == 0
               ? output
               : "rc=" + process.exitValue() + " " + output;
    }

    static Stream<Arguments> instanceDropIns() {
        return Stream.of(Arguments.of("90-temper.conf", "auto", "ManagedOOMMemoryPressure=auto"),
                         Arguments.of("90-temper.conf", "no", "ManagedOOMMemoryPressure=kill"),
                         Arguments.of("90-temper.conf", "yes", "ManagedOOMMemoryPressure=kill"),
                         Arguments.of("05-temper.conf", "auto", "ManagedOOMMemoryPressure=kill"));
    }

    /// The failing input is `=no` (and a file that sorts before 10-oomd): the value is ignored or overridden, and the manager reads `kill`.
    @ParameterizedTest(name = "{0} {1} reads {2}")
    @MethodSource("instanceDropIns")
    void theEffectiveValueOnTemperWithRowOneInstalledIsAutoOnlyForAutoInALaterFile(String file, String value, String expected) throws Exception {
        var h = hostWithRowOne();

        h.put(INSTANCE_DIR + file, "[Service]\nManagedOOMMemoryPressure=" + value + "\n");
        assertThat(effective(h, TEMPER)).as("<<%s with =%s: the effective value of uid temper's manager>>", file, value).isEqualTo(expected);
    }

    @Test
    void theOwnersLoginKeepsKillWhileTemperReadsAuto() throws Exception {
        var h = hostWithRowOne();

        h.put(INSTANCE_DIR + "90-temper.conf", "[Service]\nManagedOOMMemoryPressure=auto\n");
        assertThat(effective(h, TEMPER)).as("<<temper reads auto>>").isEqualTo("ManagedOOMMemoryPressure=auto");
        assertThat(effective(h, OWNER)).as("<<the owner's manager keeps oomd's kill>>").isEqualTo("ManagedOOMMemoryPressure=kill");
    }

    @Test
    void withoutRowOneAndNoInstanceFileTheValueIsTheDefaultAuto() throws Exception {
        var h = OomdHost.create(tmp);

        assertThat(effective(h, TEMPER)).as("<<no drop-in at all: the default>>").isEqualTo("ManagedOOMMemoryPressure=auto");
    }

    @Test
    void offRemovesRowOneSoAnAutoInstanceFileStillReadsAuto() throws Exception {
        var h = hostWithRowOne();

        h.put(INSTANCE_DIR + "90-temper.conf", "[Service]\nManagedOOMMemoryPressure=auto\n");
        assertThat(h.run("off").rc()).isZero();
        assertThat(effective(h, OWNER)).as("<<after off the owner's manager is back to the default>>").isEqualTo("ManagedOOMMemoryPressure=auto");
        assertThat(effective(h, TEMPER)).isEqualTo("ManagedOOMMemoryPressure=auto");
    }

    /// The rehearsal text must carry the same value as the test: `=no` is ignored by systemd, so no check may expect it (it may still name `=no` as the failing input).
    private static final java.util.regex.Pattern INVALID_NO = java.util.regex.Pattern.compile("(= |reads )`no`|ManagedOOMMemoryPressure=no(?![a-z])|\\(`=no`\\)");

    private static String lineWith(Path file, String marker) throws IOException {
        return Files.readAllLines(file).stream().filter(l -> l.contains(marker)).findFirst().orElseThrow(() -> new AssertionError("no line with " + marker + " in " + file));
    }

    @Test
    void rehearsalCheck20ExpectsAutoWithRowOnePresentNeverNo() throws IOException {
        var line = lineWith(OomdHost.OPS.resolve("provision/REHEARSAL.md"), "LAYERING");

        assertThat(INVALID_NO.matcher(line).find()).as("<<check 20 LAYERING expects no `no` value (systemd ignores it)>> %s", line).isFalse();
        assertThat(line).as("<<check 20 expects auto on temper's manager>>").contains("`auto`").contains("`kill`").contains("90-temper.conf");
    }

    /// F2 (v265a): row 2 `ManagedOOMSwap=auto` equals systemd's default, so an effective-value check cannot go red. Check 20 asserts what the row changes:
    /// the drop-in is loaded (`show -.slice -p DropInPaths`), plus the file's bytes. F3: G5's settler is `oomctl dump`, not PID 1's property.
    @Test
    void rehearsalChecksRowTwoByItsLoadedDropInAndBytesNotTheDefaultValue() throws IOException {
        var line = lineWith(OomdHost.OPS.resolve("provision/REHEARSAL.md"), "After `on`:");

        assertThat(line).as("<<the effective ManagedOOMSwap value is the default: it cannot go red, so it is not the check>>")
                        .doesNotContain("`systemctl show -.slice -p ManagedOOMSwap` = ");
        assertThat(line).as("<<row 2 is checked by what it changes: the loaded drop-in, and its bytes, marked a guess settled by V21>>")
                        .contains("systemctl show -.slice -p DropInPaths")
                        .contains("10-oomd-root-slice-defaults.conf")
                        .contains("[Slice]")
                        .contains("ManagedOOMSwap=auto")
                        .contains("[guess, settle V21");
        assertThat(line).as("<<G5's settler reads oomd's monitoring, not PID 1's property>>").contains("oomctl dump").contains("r2");
        assertThat(line).as("<<the old settler is gone>>").doesNotContain("still reads the old value after `on`");
    }

    @Test
    void theFakeListsRowTwoAsLoadedOnlyWhileItIsInstalled() throws Exception {
        var h = hostWithRowOne();

        assertThat(dropInPaths(h)).as("<<after on row 2 is loaded>>").contains("/" + OomdHost.SLICE_ROW);
        assertThat(h.run("off").rc()).isZero();
        assertThat(dropInPaths(h)).as("<<after off the check reads red: row 2 is not loaded>>").doesNotContain("/" + OomdHost.SLICE_ROW);
    }

    private static String dropInPaths(OomdHost h) throws IOException, InterruptedException {
        var builder = HermeticProcess.cleared(HermeticProcess.builder(h.base.resolve("bin/systemctl").toString(), "show", "-.slice", "-p", "DropInPaths"));

        builder.environment().put("PATH", "/usr/bin:/bin");
        builder.redirectErrorStream(true);
        var process = HermeticProcess.start(builder);
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();

        assertThat(process.waitFor(30, TimeUnit.SECONDS)).as("<<the fake show returns>>").isTrue();
        assertThat(process.exitValue()).as("<<the fake show succeeds>> %s", output).isZero();
        return output;
    }
}
