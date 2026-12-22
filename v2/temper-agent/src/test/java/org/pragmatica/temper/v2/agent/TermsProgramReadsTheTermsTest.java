package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.nio.file.Path;
import java.util.List;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.TermsProgram;
import org.pragmatica.temper.v2.agent.guard.Guards;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.terms.TermsClient;

import static org.assertj.core.api.Assertions.assertThat;

/// The terms the agent decides by come from the REAL `temper-terms` program (`v2/temper-terms/src/main/python/temper-terms`, the
/// script the module's own tests run) through `TermsClient`, the one Java code that runs it (never a second parser, never a second
/// hasher): `get A | arc_cap | reserve | disk_floor` and `sha256`, the production caller `TermsProgram.read`. No fake program: a
/// program whose argv or output differs from what the client expects fails here, not on every poll of a live agent
/// (C-V215-ACCEPT F4, carried to WP9). The client looks for the program at `$HOME/.temper/agent/temper-terms`, so the test points
/// `user.home` at a directory whose `temper-terms` is a launcher that runs the real script and appends the program's own test seam
/// `--terms-file` (it reads `/etc/temper/terms` otherwise, absent on a build host; the seam is refused at euid 0, so only a non-root
/// run can use it). The launcher answers nothing itself. MARKED GUESS: the launcher is the smallest way to give the real program a
/// terms file without a root-owned `/etc/temper/terms`; the program's own tests use the same `--terms-file` seam.
/// `user.home` is JVM-global: the lock below keeps this class off any test running beside it should parallel execution be enabled.
@ResourceLock(Resources.SYSTEM_PROPERTIES)
class TermsProgramReadsTheTermsTest {
    /// The sha-256 of `terms-fixture.toml`'s bytes (`shasum -a 256`), the figure the program must print for it.
    private static final String DIGEST = "fbb8bf6279936ad6662137c8493ff4906b75382689783561a614e30ec6d421c3";
    private String home;

    @BeforeEach
    void rememberHome() {
        home = System.getProperty("user.home");
    }

    @AfterEach
    void restoreHome() {
        System.setProperty("user.home", home);
    }

    private static Path fixture(Path root) throws IOException, URISyntaxException {
        var copy = root.resolve("terms");

        Files.copy(Path.of(TermsProgramReadsTheTermsTest.class.getResource("/terms-fixture.toml").toURI()), copy);
        return copy;
    }

    private static TermsProgram installed(Path root, Path terms) throws IOException {
        return installed(root, terms, "");
    }

    /// `prefix` is shell run before the real program: the one place a test answers a call itself.
    private static TermsProgram installed(Path root, Path terms, String prefix) throws IOException {
        var program = root.resolve(".temper/agent/temper-terms");
        var script = System.getProperty("temper.terms.script");

        Files.createDirectories(program.getParent());
        Files.writeString(program, "#!/bin/sh\n" + prefix + "exec python3 -I '" + script + "' \"$@\" --terms-file '" + terms + "'\n");
        Files.setPosixFilePermissions(program, PosixFilePermissions.fromString("rwxr-xr-x"));
        System.setProperty("user.home", root.toString());
        return TermsProgram.termsProgram(TermsClient.installed(), "/work", List.of("/state", "/docker"));
    }

    @Test
    void theRealProgramAnswersTheFourTermsAndTheFileHash_throughTheClient(@TempDir Path root) throws Exception {
        var read = installed(root, fixture(root)).read();

        assertThat(read.isSuccess()).as("the real program's answers, read through the client: %s", read).isTrue();

        var terms = read.unwrap();

        assertThat(terms.a()).isEqualTo(1610625081L);
        assertThat(terms.guard().arcCap()).isEqualTo(4294967296L);
        assertThat(terms.guard().reserve()).isEqualTo(2214592512L);
        assertThat(terms.guard().diskFloor()).isEqualTo(53687091200L);
        assertThat(terms.guard().overlap()).isEqualTo(Option.none());
        assertThat(terms.guard().workspace()).isEqualTo("/work");
        assertThat(terms.guard().extraRoots()).containsExactly("/state", "/docker");
        assertThat(terms.sha256()).isEqualTo(DIGEST);
    }

    /// `derive q` reads the live MemTotal and refuses (82) on a host smaller than the fixture's, so this one call is answered by the
    /// launcher with a fixed figure; `get L`, `get S` and the two sysctl terms are the real program's.
    @Test
    void theRealProgramAnswersTheDriftTerms_throughTheClient(@TempDir Path root) throws Exception {
        var read = installed(root, fixture(root), "[ \"$1 $2\" = 'derive q' ] && { echo 40000000000; exit 0; }\n").drift();

        assertThat(read.isSuccess()).as("the drift terms, read through the client: %s", read).isTrue();

        var terms = read.unwrap();

        assertThat(terms.queueMax()).isEqualTo(40000000000L);
        assertThat(terms.loginMax()).isEqualTo(8589934592L);
        assertThat(terms.standingMax()).isEqualTo(5368709120L);
        assertThat(terms.minFreeKbytes()).isEqualTo(67584L);
        assertThat(terms.watermarkScaleFactor()).isEqualTo(10L);
    }

    @Test
    void driftTermsFromAnAbsentTermsFile_areAFailure(@TempDir Path root) throws Exception {
        assertThat(installed(root, root.resolve("no-such-terms"), "[ \"$1 $2\" = 'derive q' ] && { echo 1; exit 0; }\n").drift().isFailure()).isTrue();
    }

    /// C17: a `[terms.overlap]` block in the terms file reaches the reserve guard as `some(bytes)`; without it (the test above) the
    /// guard keeps the upper bound (`none`). Zero is a value, not an absent term.
    @Test
    void anOverlapTermInTheFile_reachesTheGuard_asSome(@TempDir Path root) throws Exception {
        var terms = fixture(root);

        Files.writeString(terms,
                          "\n[terms.overlap]\nvalue = 1480000000\nprovisional = true\nmeasured_in = \"S0\"\nbasis = \"C17 test\"\n",
                          StandardOpenOption.APPEND);

        var read = installed(root, terms).read();

        assertThat(read.isSuccess()).as("terms with an overlap: %s", read).isTrue();
        assertThat(read.unwrap().guard().overlap()).isEqualTo(Option.some(1480000000L));
    }

    /// #551: the committed terms of each cloud builder, through the real program, against what the three hosts read on 2026-12-22 at
    /// 16:13:52Z while they offered nothing: most of the uncharged memory is reclaimable slab, which must not cost the host its headroom.
    @Test
    void aCloudBuilderWithIdleReclaimableCache_keepsItsHeadroom(@TempDir Path root) throws Exception {
        idleCacheKeepsHeadroom(root, "cloudbb-18", "MemTotal: 32089128 kB\nMemFree: 14144048 kB\nKReclaimable: 2318988 kB\n",
                               "anon 1320075264\nfile 14049992704\nkernel 1115148288\nsock 12288\nslab_reclaimable 1075738872\n");
        idleCacheKeepsHeadroom(root, "cloudbb-19", "MemTotal: 32089136 kB\nMemFree: 12760336 kB\nKReclaimable: 2497492 kB\n",
                               "anon 1359253504\nfile 15227252736\nkernel 1235050496\nsock 12288\nslab_reclaimable 1198163960\n");
        idleCacheKeepsHeadroom(root, "cloudbb-20", "MemTotal: 32089120 kB\nMemFree: 9815780 kB\nKReclaimable: 2373008 kB\n",
                               "anon 3999973376\nfile 15520788480\nkernel 1284591616\nsock 12288\nslab_reclaimable 1237282504\n");
    }

    private static void idleCacheKeepsHeadroom(Path root, String name, String meminfo, String rootStat) throws IOException {
        var committed = Path.of("..", "..", "ops", "v2", "provision", "terms", name + ".toml").toAbsolutePath().normalize();
        var terms = installed(root, committed).read().unwrap().guard();
        var host = FakeHost.under(root.resolve(name)).file(HostPath.MEMINFO.path(), meminfo).file(HostPath.ROOT_MEMORY_STAT.path(), rootStat);
        var reading = Guards.read(host.files(), FakeDisk.uniform(terms.diskFloor() * 2), terms).unwrap();

        assertThat(reading.alarms()).as("%s: pinned uncharged %d against reserve %d", name, reading.reserveUsed(), terms.reserve()).isEmpty();
        assertThat(reading.headroomZero()).as(name).isFalse();
    }

    @Test
    void aMalformedOverlapTerm_failsTheRead_itIsNeverReadAsNone(@TempDir Path root) throws Exception {
        var terms = fixture(root);

        Files.writeString(terms,
                          "\n[terms.overlap]\nvalue = -1\nprovisional = true\nmeasured_in = \"S0\"\nbasis = \"C17 test\"\n",
                          StandardOpenOption.APPEND);

        assertThat(installed(root, terms).read().isFailure()).isTrue();
    }

    @Test
    void aTermsFileThatIsAbsent_isAFailure_theProgramRefusesAndTheClientDefaultsNothing(@TempDir Path root) throws Exception {
        assertThat(installed(root, root.resolve("no-such-terms")).read().isFailure()).isTrue();
    }

    @Test
    void aTermsFileThatIsNotTerms_isAFailure(@TempDir Path root) throws Exception {
        var terms = Files.writeString(root.resolve("terms"), "schema = 7\n");

        assertThat(installed(root, terms).read().isFailure()).isTrue();
    }

    @Test
    void anAbsentProgram_isAFailure(@TempDir Path root) {
        System.setProperty("user.home", root.toString());

        assertThat(TermsProgram.termsProgram(TermsClient.installed(), "/work", List.of("/state", "/docker")).read().isFailure()).isTrue();
    }
}
