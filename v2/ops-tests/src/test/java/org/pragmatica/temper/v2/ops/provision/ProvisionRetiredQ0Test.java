package org.pragmatica.temper.v2.ops.provision;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;


/// #426 (C-426-1): bigboy's installed temper-update (c3a2, its :615) always passes the retired `--q0 <n>` to the target's temper-provision. #393 removed the flag and the update died with
/// UPD-RC=3, so the provisioner accepts it for one release, ignores it, and says so once on stderr. The value is never parsed: it reaches no file, no ledger line, no plan line.
class ProvisionRetiredQ0Test {
    private static final String LEGAL_BEFORE_393 = "13828734976";
    private static final String NOTICE = "NOTICE: --q0 is retired and ignored";

    @TempDir
    Path work;

    /// c3a2's `provision_args` for a conf with only the required keys, in c3a2's order, then the fixture's seam flags. `q0` is the token list of the retired flag (empty leaves it out); it goes where c3a2 puts it
    /// (before `--digest`), or after everything when `atEnd`.
    private static List<String> c3a2Argv(ProvisionFixture f, List<String> q0, boolean atEnd) throws IOException, InterruptedException {
        return c3a2Argv(f, q0, atEnd, false);
    }

    private static List<String> c3a2Argv(ProvisionFixture f, List<String> q0, boolean atEnd, boolean atStart) throws IOException, InterruptedException {
        var argv = new ArrayList<String>();

        if (atStart) {
            argv.addAll(q0);
        }

        argv.addAll(List.of("--src", f.src.toString(), "--tip", f.tip(), "--host", ProvisionFixture.HOST));

        if (!atEnd && !atStart) {
            argv.addAll(q0);
        }

        argv.addAll(List.of("--digest", ProvisionFixture.DIGEST, "--login-key", ProvisionFixture.KEY_ARG, "--live"));
        argv.addAll(List.of("--root", f.root.toString(), "--tools", f.tools.toString()));
        argv.addAll(f.seam());
        argv.addAll(List.of("--ci-api", ProvisionFixture.ciOkBase()));

        if (atEnd) {
            argv.addAll(q0);
        }

        return argv;
    }

    private static ProvisionFixture.Out run(ProvisionFixture f, List<String> argv) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of(f.install(ProvisionFixture.SCRIPT).toString()));

        command.addAll(argv);

        // c3a2's install_env hands the provisioner SUDO_USER (the owner's login) and nothing else of the caller's
        return ProvisionFixture.run(command, Map.of("SUDO_USER", f.sudoUser));
    }

    private static String normalised(ProvisionFixture f, String text, Path dir) throws IOException, InterruptedException {
        return text.replace(dir.toString(), "WORK").replace(f.tip(), "TIP")
                   .replaceAll("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z", "TS")
                   .lines().filter(l -> !l.startsWith(NOTICE)).collect(Collectors.joining("\n"));
    }

    private static String snapshotText(ProvisionFixture f, Path dir) throws IOException, InterruptedException {
        return normalised(f, f.snapshot().entrySet().stream().map(e -> e.getKey() + " => " + e.getValue()).collect(Collectors.joining("\n")), dir);
    }

    /// Every regular file of the work dir outside the root (the root is `snapshotText`) and outside the source repo's `.git`: the seed-host argv (seed-argv.log, seed.applied), the tool trace (trace.log), the
    /// stubs, the tarballs. At c3a2 the retired value flowed into seed-host's argv, which lives here.
    private static String workDirText(ProvisionFixture f, Path dir) throws IOException, InterruptedException {
        try (var files = Files.walk(f.work)) {
            var rows = new ArrayList<String>();

            for (var p : files.filter(Files::isRegularFile).sorted().toList()) {
                var rel = f.work.relativize(p).toString();

                if (!rel.startsWith("root" + java.io.File.separator) && !rel.startsWith("src" + java.io.File.separator + ".git" + java.io.File.separator)) {
                    rows.add(rel + " => " + normalised(f, new String(Files.readAllBytes(p), java.nio.charset.StandardCharsets.ISO_8859_1), dir));
                }
            }

            return String.join("\n", rows);
        }
    }

    private static long notices(String out) {
        return out.lines().filter(l -> l.startsWith(NOTICE)).count();
    }

    /// The enforcer: c3a2's argv with the retired flag in `q0` spelling succeeds with exactly one NOTICE and is otherwise identical (output, every file under the root, the ledger line, and every file of the work
    /// dir: seed-host argv and tool trace) to the same run without the flag.
    private void assertIgnored(List<String> q0, boolean atEnd, String marker) throws Exception {
        assertIgnored(q0, atEnd, false, marker);
    }

    private void assertIgnored(List<String> q0, boolean atEnd, boolean atStart, String marker) throws Exception {
        var dirA = Files.createDirectory(work.resolve("with"));
        var dirB = Files.createDirectory(work.resolve("without"));
        var a = ProvisionScenarios.fresh(dirA);
        var b = ProvisionScenarios.fresh(dirB);
        var withFlag = run(a, c3a2Argv(a, q0, atEnd, atStart));
        var without = run(b, c3a2Argv(b, List.of(), atEnd, atStart));
        var label = q0 + (atEnd ? " at end" : "");

        assertThat(withFlag.rc()).as("<<%s rc>> %s", label, withFlag.out()).isZero();
        assertThat(without.rc()).as("<<same run without the flag rc>> %s", without.out()).isZero();
        assertThat(notices(withFlag.out())).as("<<%s: exactly one NOTICE>> %s", label, withFlag.out()).isEqualTo(1);
        assertThat(notices(without.out())).as("<<no NOTICE without the flag>>").isZero();
        assertThat(normalised(a, withFlag.out(), dirA)).as("<<%s: output identical but for the NOTICE>>", label).isEqualTo(normalised(b, without.out(), dirB));
        assertThat(snapshotText(a, dirA)).as("<<%s: files written and ledger identical>>", label).isEqualTo(snapshotText(b, dirB));
        assertThat(workDirText(a, dirA)).as("<<%s: work dir (seed-host argv, tool trace) identical>>", label).isEqualTo(workDirText(b, dirB));

        if (marker != null) {
            assertThat(a.filesHolding(marker)).as("<<the value reaches no file under the root>>").isEmpty();
            assertThat(withFlag.out()).as("<<the value reaches no output>>").doesNotContain(marker);
        }
    }

    /// c3a2's exact argv: the value a conf legal before #393 holds.
    @Test
    void c3a2sExactArgvSucceedsWithOneNoticeAndTheSameResultAsWithoutTheFlag() throws Exception {
        assertIgnored(List.of("--q0", LEGAL_BEFORE_393), false, LEGAL_BEFORE_393);
    }

    static Stream<List<String>> everySpelling() {
        return Stream.of(List.of("--q0", LEGAL_BEFORE_393),
                         List.of("--q0=" + LEGAL_BEFORE_393),
                         List.of("--q0", "8G"),
                         List.of("--q0", "notanumber"),
                         List.of("--q0", ""),
                         List.of("--q0="),
                         List.of("--q0", "-1"),
                         List.of("--q0", "-8G"),
                         List.of("--q0=-8G"),
                         List.of("--q0", "--x"),
                         List.of("--q0"),
                         List.of("--q0", "1", "--q0", "2"),
                         List.of("--q0=1", "--q0", "-8G", "--q0"));
    }

    /// No q0 token reaches a refusal: the value, the `=` form, the bare flag (mid-argv: it must not swallow the next real flag `--digest`), option-like and negative values, a repeat.
    @ParameterizedTest
    @MethodSource("everySpelling")
    void everySpellingOfTheRetiredFlagIsIgnoredMidArgv(List<String> q0) throws Exception {
        assertIgnored(q0, false, null);
    }

    /// The same spellings as the last tokens of argv.
    @ParameterizedTest
    @MethodSource("everySpelling")
    void everySpellingOfTheRetiredFlagIsIgnoredAtTheEnd(List<String> q0) throws Exception {
        assertIgnored(q0, true, null);
    }

    /// A bare `--q0` right before `--src X` keeps `--src X`: the run is the same as without q0 (a swallowed --src would be a usage error).
    @Test
    void aBareFlagBeforeSrcKeepsSrc() throws Exception {
        assertIgnored(List.of("--q0"), false, true, null);
    }

    /// A repeated flag prints one NOTICE, not one per token.
    @Test
    void aRepeatedFlagGivesExactlyOneNotice() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var r = run(f, c3a2Argv(f, List.of("--q0", "1", "--q0=2", "--q0", "3"), false));

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(notices(r.out())).as(r.out()).isEqualTo(1);
    }

    /// A dry run with any value writes nothing and plans exactly as without the flag.
    @Test
    void aDryRunWritesNothingAndPlansAsWithoutTheFlag() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var before = f.snapshot();
        var plain = dry(f, List.of());

        for (var q0 : List.of(List.of("--q0", LEGAL_BEFORE_393), List.of("--q0", "-8G"), List.of("--q0"))) {
            var r = dry(f, q0);

            assertThat(r.rc()).as("<<%s rc>> %s", q0, r.out()).isEqualTo(plain.rc());
            assertThat(notices(r.out())).as("<<one NOTICE for %s>>", q0).isEqualTo(1);
            assertThat(normalised(f, r.out(), work)).as("<<plan identical for %s>>", q0).isEqualTo(normalised(f, plain.out(), work));
            assertThat(f.snapshot()).as("<<a dry run writes nothing>>").isEqualTo(before);
        }
    }

    private static ProvisionFixture.Out dry(ProvisionFixture f, List<String> q0) throws IOException, InterruptedException {
        var argv = new ArrayList<>(c3a2Argv(f, q0, false));

        argv.remove("--live");

        return run(f, argv);
    }
}
