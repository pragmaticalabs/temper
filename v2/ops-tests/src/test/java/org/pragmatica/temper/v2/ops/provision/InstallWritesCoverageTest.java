package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.InstallWrites;

import static org.assertj.core.api.Assertions.assertThat;


/// C-V276-R3 1 enforcer: S3's temper paths are ONE table, ops/v2/lib/install-writes, and every path an installer writes is covered by it. The provisioner's
/// targets are what a fresh live run actually changes in the fake root (a new write without a row is red here); seed-host's are its own write table (ROWS).
/// temper-install's arm is install/TemperInstallWritesCoverageTest.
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

    /// C-SWITCH-R1 (c): the docker drop-in's old path, under the package-owned symlink /etc/xdg/systemd/user, is in neither the write table nor root-io's REMOVABLE table.
    @Test
    void theXdgDockerDropInPathIsInNeitherTheWriteTableNorRootIosRemovableTable() throws Exception {
        var rootIo = Path.of("..", "..", "ops", "v2", "lib", "root-io").toAbsolutePath().normalize();

        assertThat(Files.readString(InstallWrites.TABLE)).as("<<install-writes names no xdg path>>").doesNotContain("xdg");
        assertThat(Files.readString(rootIo)).as("<<root-io names no xdg path>>").doesNotContain("\"xdg\"").doesNotContain("/xdg/");
        assertThat(Files.readString(rootIo)).as("<<the real path is removable>>").contains("(\"etc\", \"systemd\", \"user\", \"temper-docker.service.d\", \"dockerd.conf\")");
        assertThat(Files.readString(SEED_HOST)).as("<<seed-host writes the real path>>").doesNotContain("/xdg/");
    }

    /// seed-host's write table, with its own path vocabulary (SYSTEM, PORTS_CONF, DOCKER_DROPIN, LEDGER, `<home>`) resolved the way it resolves them.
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
        return out.toString().replace("<home>", "/home/temper").replace("<docker-root>", SeedHostFixture.dockerRoot());
    }

    /// `NAME = expr` or a tuple assignment `A, NAME, C = a, expr, c` (seed-host's round 2 binds LEDGER that way); tuple values carry no commas of their own
    private static String constant(String text, String name) {
        var m = Pattern.compile("^([A-Z_][A-Z0-9_, ]*) = (.+)$", Pattern.MULTILINE).matcher(text);

        while (m.find()) {
            var names = m.group(1).split(",");
            var exprs = m.group(2).split("  #", 2)[0].trim().split(",");

            for (int i = 0; i < names.length && names.length == exprs.length; i++) {
                if (names[i].trim().equals(name)) {
                    return seedHostPath(text, exprs[i].trim());
                }
            }
        }
        return "<unresolved " + name + ">";
    }

    /// install-writes holds the data root as a literal row (shipped data, read by the gate's drift-read, which has no `<docker-root>` token): THIS test is the enforcer
    /// that the row equals ops/v2/provision/docker-root, the one definition.
    @Test
    void theDataRootRowEqualsTheOneDefinition() throws Exception {
        assertThat(InstallWrites.rowsOf("seed-host")).as("<<install-writes names the data root of provision/docker-root>>").contains(SeedHostFixture.dockerRoot());
    }
}
