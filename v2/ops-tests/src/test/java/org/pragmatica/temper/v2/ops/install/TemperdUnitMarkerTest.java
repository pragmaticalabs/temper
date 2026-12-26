package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// The ownership rule of `temper-install temperd`'s three unit files (CTO ruling, owner run 4 2026-12-13): a file is OURS iff it is a root-owned regular file with one link
/// whose FIRST LINE is the managed-by marker; it need not match the current rendering. Ours is replaced (DO); the exact current rendering is SKIP; anything else is foreign
/// and REFUSEd with nothing written. Enforcer: `file_state` in temper-install. Owner run 4 failed because the old rule took "exact bytes" as the only ours, so a changed
/// `--java-home` (the provisioned zulu toolchain instead of the hand-installed 12-10 path) refused every later temper-update.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class TemperdUnitMarkerTest {
    /// The one marker line every rendering starts with; the owner's adopt step writes exactly this line.
    static final String MARKER = "# managed-by: temper-install (replaced on update; do not edit)\n";
    /// temper-update passes the provisioned toolchain's JDK (ops/v2/provision/toolchain): the java home of owner run 4.
    static final String ZULU = "/usr/local/lib/temper-tools/zulu25";
    /// bigboy's three files as installed by hand on 2026-12-10 (before the marker), byte for byte: root:root 0644, one link; md5 temperd.service
    /// 4133d75eff123562823593cfb2e7b845, 10-limits.conf 49fcbfca04616c3b0b8f61ad235982f4, 20-ipfilter.conf e7310b1d1c13f9343259445cc90f1740.
    static final Path BIGBOY = Path.of("src", "test", "resources", "systemd-captures", "bigboy-2026-12-10").toAbsolutePath();
    static final List<String> FILES = List.of(InstallFixture.UNIT, InstallFixture.LIMITS, InstallFixture.IPFILTER);

    @TempDir
    Path work;

    private InstallFixture installed() throws Exception {
        var fx = InstallFixture.forTemperd(work);
        var r = fx.temperd(true);

        assertThat(r.rc()).as("<<the first install>> %s", r.out()).isZero();
        return fx;
    }

    private static void assertRefusedUntouched(InstallFixture fx, String needle, String... extra) throws Exception {
        var before = fx.hostSnapshot();
        var mark = fx.traceText().length();
        var r = fx.temperd(true, extra);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).containsPattern("plan unit\\s+REFUSE").contains(needle).contains("nothing was written");
        assertThat(fx.hostSnapshot()).as("<<a refused run writes nothing>>").isEqualTo(before);

        var delta = fx.traceText().substring(mark);

        for (var m : InstallFixture.MUTATING) {
            assertThat(delta).as("no %s", m).doesNotContain(m);
        }
    }

    @Test
    void everyFileTheInstallWritesStartsWithTheMarkerLine() throws Exception {
        var fx = installed();

        for (var f : FILES) {
            assertThat(fx.file(f)).as("<<%s is rendered with the marker as its first line>>", f).startsWith(MARKER);
        }

        assertThat(Files.readString(InstallFixture.SCRIPT)).as("<<the script's one marker constant>>")
                .contains("MARKER = b\"" + MARKER.replace("\n", "\\n") + "\"");
    }

    /// (a) owner run 4: the unit an older temper-install rendered (another java home) is ours, so it is replaced by the new rendering, not refused.
    @Test
    void anOlderMarkedRenderingWithAnotherJavaHomeIsReplacedByTheNewRendering() throws Exception {
        var fx = installed();
        var old = fx.file(InstallFixture.UNIT);
        var limits = fx.file(InstallFixture.LIMITS);
        var mark = fx.traceText().length();
        var r = fx.temperd(true, "--java-home", ZULU);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out()).containsPattern("plan unit\\s+DO").contains("DONE temperd");
        assertThat(fx.file(InstallFixture.UNIT)).as("<<the new rendering, byte for byte>>")
                .isEqualTo(old.replace("Environment=JAVA_HOME=" + InstallFixture.JAVA_HOME + "\n", "Environment=JAVA_HOME=" + ZULU + "\n"))
                .isNotEqualTo(old);
        assertThat(fx.file(InstallFixture.LIMITS)).isEqualTo(limits);
        assertThat(fx.traceText().substring(mark)).as("<<the changed unit is reloaded>>").contains("daemon-reload");
    }

    /// (a) for each file: an older marked rendering (any body after the marker) is replaced by the current rendering.
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {InstallFixture.UNIT, InstallFixture.LIMITS, InstallFixture.IPFILTER})
    void anOlderMarkedRenderingOfEachFileIsReplaced(String rel) throws Exception {
        var fx = installed();
        var current = fx.file(rel);

        fx.plant(rel, MARKER + "[Service]\nMemoryMax=1\nIPAddressAllow=172.17.0.9\n");

        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out()).containsPattern("plan unit\\s+DO");
        assertThat(fx.file(rel)).isEqualTo(current);
    }

    /// (b) bigboy's exact 12-10 unit (no marker) is foreign: REFUSE, nothing written. Adopting it is the owner's explicit step, never temper-update's.
    @Test
    void bigboysUnmarkedUnitOf1210IsRefusedAndNothingIsWritten() throws Exception {
        var fx = installed();

        fx.plant(InstallFixture.UNIT, Files.readString(BIGBOY.resolve("temperd.service")));
        assertRefusedUntouched(fx, "without the temper-install marker", "--java-home", ZULU);
    }

    /// (b) bigboy's whole 12-10 set, each file alone: an unmarked drop-in is foreign too, also when its bytes equal the old rendering.
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {InstallFixture.UNIT, InstallFixture.LIMITS, InstallFixture.IPFILTER})
    void eachUnmarkedBigboyFileIsRefused(String rel) throws Exception {
        var fx = installed();

        fx.plant(rel, Files.readString(BIGBOY.resolve(Path.of(rel).getFileName())));
        assertRefusedUntouched(fx, "without the temper-install marker");
    }

    /// (b) the current rendering without its marker line (what temper-install wrote before the marker) is foreign: the marker, not the bytes, is the evidence.
    @Test
    void theCurrentRenderingWithoutTheMarkerIsRefused() throws Exception {
        var fx = installed();

        fx.plant(InstallFixture.UNIT, fx.file(InstallFixture.UNIT).substring(MARKER.length()));
        assertRefusedUntouched(fx, "without the temper-install marker");
    }

    /// (b) the marker anywhere but the first line is not the marker.
    @Test
    void aMarkerBelowTheFirstLineIsRefused() throws Exception {
        var fx = installed();

        fx.plant(InstallFixture.UNIT, "[Unit]\n" + MARKER + "Description=x\n");
        assertRefusedUntouched(fx, "without the temper-install marker");
    }

    /// (c) marked but owned by another uid. A build that is not root cannot make a foreign-owned file and root-io's walk refuses one before it answers
    /// (Walker.check), so the answer root-io gives for `read --mode` is put in the script's hands, and the script's own owner compare is what is asserted.
    @Test
    void aMarkedUnitOwnedByAnotherUidIsRefused() throws Exception {
        var fx = installed();

        fx.plant(InstallFixture.UNIT, MARKER + "[Unit]\nDescription=older\n");
        fx.wrapRootIo("""
                for a; do last=$a; done
                case " $* " in *" read --mode "*) [ "$last" = "/etc/systemd/system/temperd.service" ] && { echo "0644 %d"; exit 0; };; esac
                exec "$(dirname "$0")/root-io.real" "$@"
                """.formatted(Long.parseLong(fx.uid) + 1));

        // fx.run, not fx.temperd: fx.temperd re-copies the real root-io over the wrapper (InstallFixture.install)
        var before = fx.hostSnapshot();
        var mark = fx.traceText().length();
        var r = fx.run(List.of("temperd", "--tip", InstallFixture.TIP, "--java-home", InstallFixture.JAVA_HOME, "--live"));

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).containsPattern("plan unit\\s+REFUSE").contains("is owned by uid " + (Long.parseLong(fx.uid) + 1)).contains("nothing was written");
        assertThat(fx.hostSnapshot()).isEqualTo(before);
        assertThat(fx.traceText().substring(mark)).doesNotContain("daemon-reload").doesNotContain("restart");
    }

    /// (d) a symlink at the unit path, pointing at the exact current rendering: root-io's walk refuses the link (classify), nothing is followed or written.
    @Test
    void aSymlinkAtTheUnitPathIsRefused() throws Exception {
        var fx = installed();
        var unit = fx.root.resolve(InstallFixture.UNIT);
        var target = work.resolve("temperd.service.real");

        Files.copy(unit, target);
        Files.delete(unit);
        Files.createSymbolicLink(unit, target);
        fx.tighten();
        assertRefusedUntouched(fx, "symlink");
        assertThat(Files.isSymbolicLink(unit)).isTrue();
    }

    /// (e) the exact current rendering is SKIP: nothing written, nothing restarted.
    @Test
    void theExactCurrentRenderingIsSkipped() throws Exception {
        var fx = installed();
        var before = fx.hostSnapshot();
        var mark = fx.traceText().length();
        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out()).containsPattern("plan unit\\s+SKIP");
        assertThat(fx.hostSnapshot()).isEqualTo(before);
        assertThat(fx.traceText().substring(mark)).doesNotContain("daemon-reload").doesNotContain("restart");
    }

    /// (f) a marked unit with a second hard link: the content is not ours alone, so it is foreign (root-io `read --links`).
    @Test
    void aMarkedUnitWithASecondHardLinkIsRefused() throws Exception {
        var fx = installed();
        var unit = fx.root.resolve(InstallFixture.UNIT);

        fx.plant(InstallFixture.UNIT, MARKER + "[Unit]\nDescription=older\n");
        Files.createLink(work.resolve("temperd.service.hardlink"), unit);
        assertRefusedUntouched(fx, "has 2 hard links");
    }
}
