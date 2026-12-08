package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.InstallWrites;

import static org.assertj.core.api.Assertions.assertThat;


/// C-V276-R3 1 enforcer: S3's temper paths are ONE table, ops/v2/lib/install-writes, and every path an installer writes is covered by it. The provisioner's
/// targets are what a fresh live run actually changes in the fake root (a new write without a row is red here); seed-host's are its own write table (ROWS).
/// temper-install's arm is install/InstallWritesCoverageTest.
class InstallWritesCoverageTest {
    static final Path SEED_HOST = Path.of("..", "..", "ops", "v2", "provision", "seed-host").toAbsolutePath().normalize();
    /// a seed-host write-table row: `Row("<id>", "<stage>", "<kind>", <path expression>`
    static final Pattern ROW = Pattern.compile("^\\s*Row\\(\"[^\"]+\", \"[^\"]+\", \"[^\"]+\", ([^,)]+)", Pattern.MULTILINE);

    static final String FAKE_DPKG = "/var/lib/fake-dpkg";

    @TempDir
    Path work;

    @Test
    void everyPathAFreshLiveProvisionWritesIsInTheTable() throws Exception {
        assertThat(InstallWrites.TABLE).as("<<the installers' one write table exists>>").exists();

        var f = ProvisionScenarios.fresh(work);
        var before = InstallWrites.snapshot(f.root);
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<RUN-CRASH coverage live rc>> %s", r.out()).isZero();

        // the fake apt-get's package record (the stand-in for apt's dpkg database): package installs are apt's writes, not a v2 path S3 judges
        var written = InstallWrites.written(before, InstallWrites.snapshot(f.root)).stream().filter(p -> !p.equals(FAKE_DPKG)).toList();

        assertThat(written).as("<<the live run wrote something>>").isNotEmpty();
        assertThat(InstallWrites.uncovered(written)).as("<<provisioner writes outside install-writes>> of %s", written).isEmpty();
    }

    /// Tripwire (C-V276-R4): seed-host is on its own PR (#284), so the real arm below is @Disabled; a skip would read as green, so this ENABLED check fails
    /// the day seed-host lands. Whichever of #276/#284 merges second enables the arm and deletes this tripwire in the same PR.
    @Test
    void seedHostIsAbsent_tripwireUntilItsArmIsEnabled() throws Exception {
        assertThat(InstallWrites.TABLE).as("<<the installers' one write table exists>>").exists();
        assertThat(InstallWrites.rowsOf("seed-host")).as("<<seed-host rows in the table>>").isNotEmpty();
        assertThat(SEED_HOST).as("seed-host landed (#284): enable InstallWritesCoverageTest's seed-host arm and delete this tripwire").doesNotExist();
    }

    /// seed-host's write table, with its own path vocabulary (SYSTEM, PORTS_CONF, DOCKER_DROPIN, LEDGER, `<home>`) resolved the way it resolves them.
    @Disabled("seed-host is on #284; enabled by whichever of #276/#284 merges second (C-V276-R4), with the tripwire above deleted")
    @Test
    void everySeedHostWriteTableRowIsInTheTable() throws Exception {
        assertThat(InstallWrites.TABLE).as("<<the installers' one write table exists>>").exists();
        assertThat(InstallWrites.rowsOf("seed-host")).as("<<seed-host rows in the table>>").isNotEmpty();

        var text = Files.readString(SEED_HOST);
        var targets = new ArrayList<String>();
        var m = ROW.matcher(text);

        while (m.find()) {
            targets.add(seedHostPath(text, m.group(1).trim()));
        }

        assertThat(targets).as("<<seed-host write table read>>").isNotEmpty();
        assertThat(InstallWrites.uncovered(targets)).as("<<seed-host writes outside install-writes>> of %s", targets).isEmpty();
    }

    /// `SYSTEM + "/x"`, `"/x"` or `NAME` (a module constant of seed-host), with `<home>` as temper's home
    private static String seedHostPath(String text, String expr) {
        var out = new StringBuilder();

        for (var part : expr.split("\\+")) {
            var p = part.trim();

            out.append(p.startsWith("\"") ? p.substring(1, p.length() - 1) : constant(text, p));
        }
        return out.toString().replace("<home>", "/home/temper");
    }

    private static String constant(String text, String name) {
        var m = Pattern.compile("^" + name + " = (.+)$", Pattern.MULTILINE).matcher(text);

        return m.find() ? seedHostPath(text, m.group(1).split("  #", 2)[0].trim()) : "<unresolved " + name + ">";
    }
}
