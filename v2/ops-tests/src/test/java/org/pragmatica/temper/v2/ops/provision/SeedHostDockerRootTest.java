package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.temper.v2.ops.DockerRootForms;
import org.pragmatica.temper.v2.ops.DockerRootForms.Form;

import static org.assertj.core.api.Assertions.assertThat;

/// D1 (CTO 2026-12-11): the rootless docker's data root is defined once, in ops/v2/provision/docker-root; the agent's drift check packs the same file. seed-host renders
/// the unit's `--data-root` from that file (never from a literal of its own) and makes the directory, owned by uid temper, before the unit starts.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class SeedHostDockerRootTest {
    private static final Pattern DATA_ROOT = Pattern.compile("--data-root (\\S+)");
    private static final String UNIT = "etc/systemd/user/temper-docker.service";
    private static final String LIB_FILE = "usr/local/lib/temper-v2/provision/docker-root";

    @TempDir
    java.nio.file.Path work;

    SeedHostFixture fx;

    @BeforeEach
    void setUp() throws Exception {
        fx = new SeedHostFixture(work);
    }

    @AfterEach
    void tearDown() throws Exception {
        fx.relax();
    }

    private String renderedDataRoot() throws Exception {
        var m = DATA_ROOT.matcher(Files.readString(fx.root.resolve(UNIT)));

        assertThat(m.find()).as("<<the unit has a --data-root>>").isTrue();

        return m.group(1);
    }

    @Test
    void theRenderedDataRootIsTheOneDefinitionAndNeverTheHomePath() throws Exception {
        assertThat(fx.apply().rc()).isZero();

        assertThat(renderedDataRoot()).as("<<the unit's --data-root is the content of ops/v2/provision/docker-root>>").isEqualTo(SeedHostFixture.dockerRoot());
        assertThat(Files.readString(fx.root.resolve(UNIT))).as("<<no home-path data root in the unit>>").doesNotContain("%h").doesNotContain(".local/share/docker");
    }

    @Test
    void aDifferentDefinitionRendersADifferentUnitSoNoSecondLiteralExists() throws Exception {
        fx.plant(LIB_FILE, "/var/lib/other-root\n");

        assertThat(fx.apply().rc()).isZero();

        assertThat(renderedDataRoot()).as("<<seed-host follows the file, not a literal>>").isEqualTo("/var/lib/other-root");
        assertThat(Files.isDirectory(fx.root.resolve("var/lib/other-root"))).as("<<the row's directory follows the file too>>").isTrue();
    }

    @Test
    void theDataRootIsMadeByRootIoOwnedByTemperAt0700() throws Exception {
        assertThat(fx.apply().rc()).isZero();

        var dir = fx.root.resolve(SeedHostFixture.dockerRoot().substring(1));

        assertThat(Files.isDirectory(dir)).isTrue();
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(dir))).isEqualTo("rwx------");
        assertThat(fx.rioLog()).as("<<root-io makes it with the owner set, not seed-host's own mkdir>>").contains("mkdir --mode 0700 --owner temper " + SeedHostFixture.dockerRoot());
    }

    @Test
    void aSecondApplyMakesNoWriteCall() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        fx.reboot();
        fx.resetLogs();
        assertThat(fx.apply().rc()).isZero();

        assertThat(fx.writeCalls(0)).as("<<the second run wrote nothing>>").isEmpty();
    }

    @Test
    void aUnitAnOlderSeedHostWroteWithTheHomePathIsRestored() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        fx.reboot();

        var unit = fx.root.resolve(UNIT);
        var old = Files.readString(unit).replace(SeedHostFixture.dockerRoot(), "%h/.local/share/docker");

        Files.setPosixFilePermissions(unit, PosixFilePermissions.fromString("rw-r--r--"));
        Files.writeString(unit, old);

        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(renderedDataRoot()).as("<<the migration: the home-path unit is rewritten to the one definition>>").isEqualTo(SeedHostFixture.dockerRoot());
    }

    private void assertNearLegacyUnitIsRefused(String extra, boolean append) throws Exception {
        assertThat(fx.apply().rc()).isZero();
        fx.reboot();
        fx.resetLogs();

        var unit = fx.root.resolve(UNIT);
        var legacy = Files.readString(unit).replace(SeedHostFixture.dockerRoot(), "%h/.local/share/docker");

        Files.setPosixFilePermissions(unit, PosixFilePermissions.fromString("rw-r--r--"));
        Files.writeString(unit, append ? legacy + extra : legacy.replace("--data-root %h/.local/share/docker", "--data-root %h/.local/share/docker" + extra));
        fx.tighten();

        var before = fx.snapshot();

        fx.assertRefused(fx.apply(), before);
    }

    @Test
    void aLegacyUnitWithOneExtraFlagIsRefusedNotRestored() throws Exception {
        assertNearLegacyUnitIsRefused(" --debug", false);
    }

    @Test
    void aLegacyUnitWithAnAppendedLineIsRefusedNotRestored() throws Exception {
        assertNearLegacyUnitIsRefused("Environment=X=1\n", true);
    }

    @Test
    void aMalformedDefinitionIsRefusedAndNothingIsWritten() throws Exception {
        fx.plant(LIB_FILE, "%h/.local/share/docker\n");
        fx.tighten();

        var before = fx.snapshot();

        fx.assertRefused(fx.apply(), before);
    }

    static Stream<Form> forms() {
        return DockerRootForms.all().stream();
    }

    @ParameterizedTest
    @MethodSource("forms")
    void theDataRootFormIsTheSameOneRootIoMkdirOwnerAcceptsAndARefusalWritesNothing(Form form) throws Exception {
        fx.plant(LIB_FILE, form.input() + "\n");
        fx.tighten();

        var before = fx.snapshot();
        var out = fx.apply();

        if (form.accepted()) {
            assertThat(out.rc()).as(form + ": " + out.out()).isZero();
        } else {
            fx.assertRefused(out, before);
        }
    }
}
