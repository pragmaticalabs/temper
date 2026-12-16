package org.pragmatica.temper.v2.ops.provision;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// #426 (C-426-1): bigboy's installed temper-update (c3a2, its :615) always passes the retired `--q0 <n>` to the target's temper-provision. #393 removed the flag and the update died with
/// UPD-RC=3, so the provisioner accepts it for one release, ignores it, and says so once on stderr. The value is never parsed: it reaches no file, no ledger line, no plan line.
class ProvisionRetiredQ0Test {
    private static final String LEGAL_BEFORE_393 = "13828734976";
    private static final String NOTICE = "NOTICE: --q0 is retired and ignored";

    @TempDir
    Path work;

    /// c3a2's `provision_args` for a conf with only the required keys, in c3a2's order, then the fixture's seam flags; `q0` null leaves the pair out.
    private static List<String> c3a2Argv(ProvisionFixture f, String q0) throws IOException, InterruptedException {
        var argv = new ArrayList<String>(List.of("--src", f.src.toString(), "--tip", f.tip(), "--host", ProvisionFixture.HOST));

        if (q0 != null) {
            argv.addAll(List.of("--q0", q0));
        }

        argv.addAll(List.of("--digest", ProvisionFixture.DIGEST, "--login-key", ProvisionFixture.KEY_ARG, "--live"));
        argv.addAll(List.of("--root", f.root.toString(), "--tools", f.tools.toString()));
        argv.addAll(f.seam());
        argv.addAll(List.of("--ci-api", ProvisionFixture.ciOkBase()));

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
                   // the fixture's toolchain tarballs are built per fixture (their mtimes differ), so the toolchain rows' digests differ between the two fixtures whatever the flag
                   .replaceAll("(sha256|sha512):[0-9a-f]{64,128}", "$1:HEX")
                   .lines().filter(l -> !l.startsWith(NOTICE)).collect(Collectors.joining("\n"));
    }

    private static String snapshotText(ProvisionFixture f, Path dir) throws IOException, InterruptedException {
        return normalised(f, f.snapshot().entrySet().stream().map(e -> e.getKey() + " => " + e.getValue()).collect(Collectors.joining("\n")), dir);
    }

    private static long notices(String out) {
        return out.lines().filter(l -> l.startsWith(NOTICE)).count();
    }

    /// The enforcer: c3a2's exact argv succeeds with exactly one NOTICE and is otherwise identical (output, every file written, the ledger line) to the same run without the flag.
    @Test
    void c3a2sExactArgvSucceedsWithOneNoticeAndTheSameResultAsWithoutTheFlag() throws Exception {
        var dirA = Files.createDirectory(work.resolve("with"));
        var dirB = Files.createDirectory(work.resolve("without"));
        var a = ProvisionScenarios.fresh(dirA);
        var b = ProvisionScenarios.fresh(dirB);
        var withFlag = run(a, c3a2Argv(a, LEGAL_BEFORE_393));
        var without = run(b, c3a2Argv(b, null));

        assertThat(withFlag.rc()).as("<<c3a2 argv rc>> %s", withFlag.out()).isZero();
        assertThat(without.rc()).as("<<same run without the flag rc>> %s", without.out()).isZero();
        assertThat(notices(withFlag.out())).as("<<exactly one NOTICE>> %s", withFlag.out()).isEqualTo(1);
        assertThat(notices(without.out())).as("<<no NOTICE without the flag>>").isZero();
        assertThat(normalised(a, withFlag.out(), dirA)).as("<<output identical but for the NOTICE>>").isEqualTo(normalised(b, without.out(), dirB));
        assertThat(snapshotText(a, dirA)).as("<<files written and ledger identical>>").isEqualTo(snapshotText(b, dirB));
        assertThat(a.filesHolding(LEGAL_BEFORE_393)).as("<<the value reaches no file>>").isEmpty();
        assertThat(withFlag.out()).as("<<the value reaches no output>>").doesNotContain(LEGAL_BEFORE_393);
    }

    /// Failure inputs: a value legal before #393 and a malformed one are both ignored, never parsed; a dry run writes nothing and plans exactly as without the flag.
    @Test
    void anyValueIsIgnoredNeverParsed() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var before = f.snapshot();
        var plain = dry(f, null);

        for (var value : List.of(LEGAL_BEFORE_393, "notanumber", "", "8G")) {
            var r = dry(f, value);

            assertThat(r.rc()).as("<<--q0 '%s' rc>> %s", value, r.out()).isEqualTo(plain.rc());
            assertThat(notices(r.out())).as("<<one NOTICE for '%s'>>", value).isEqualTo(1);
            assertThat(normalised(f, r.out(), work)).as("<<plan identical for '%s'>>", value).isEqualTo(normalised(f, plain.out(), work));
            assertThat(f.snapshot()).as("<<a dry run writes nothing>>").isEqualTo(before);
        }
    }

    /// A bare trailing flag is argparse's usage error, as before the shim: rc 2, no NOTICE (nothing was accepted).
    @Test
    void aBareTrailingFlagIsAUsageError() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var argv = new ArrayList<>(c3a2Argv(f, null));

        argv.remove("--live");
        argv.add("--q0");

        var r = run(f, argv);

        assertThat(r.rc()).as(r.out()).isEqualTo(2);
        assertThat(r.out()).contains("expected one argument");
        assertThat(notices(r.out())).isZero();
    }

    private static ProvisionFixture.Out dry(ProvisionFixture f, String q0) throws IOException, InterruptedException {
        var argv = new ArrayList<>(c3a2Argv(f, q0));

        argv.remove("--live");

        return run(f, argv);
    }
}
