package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// FI38 seam (r2 §1, r3 L-5): --meminfo-file and --terms-file are refused (83 test-seam-at-root) at euid 0, so only a
/// non-root caller can use them. This build runs as non-root, so the suite proves the non-root path directly (every other
/// test uses the seam) and the euid-0 path through a harness that patches os.geteuid before running the same script.
class SeamAtRootTest {
    /// The same program source, run through runpy with os.geteuid patched to 0: the real refusal line runs, with no root.
    /// (A real euid 0 needs `unshare -Ur`, which the build host refuses: "Operation not permitted" on cloudbb-9.)
    private static final List<String> AS_EUID_0 = List.of("python3", "-I", "-c",
            "import os, runpy, sys; os.geteuid = lambda: 0; script = sys.argv[1]; sys.argv = sys.argv[1:]; "
            + "runpy.run_path(script, run_name='__main__')");

    @Test
    void theSuiteRunsAsNonRoot_soTheSeamIsAvailableToIt() {
        assertThat(TermsProgram.runWith(List.of("id", "-u"), List.of()).stdout().strip()).as("euid of the test process").isNotEqualTo("0");
    }

    @Test
    void nonRoot_mayUseBothSeams(@TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.oneInteger(Commands.run("live total", terms, meminfo), "live total");
        Asserts.oneInteger(Commands.run("get L", terms, meminfo), "get L");
        Asserts.oneInteger(Commands.run("derive q", terms, meminfo), "derive q");
    }

    @Test
    void atEuid0_bothSeamsAreRefused83(@TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        for (var command : List.of("live total", "get L", "get disk_floor", "derive q", "check", "sha256")) {
            var line = List.of(Commands.line(command, terms, meminfo));
            Asserts.refused(TermsProgram.runWith(AS_EUID_0, withScript(line)), 83, "test-seam-at-root", command + " at euid 0");
        }
    }

    @Test
    void atEuid0_eachSeamAloneIsRefused83(@TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.refused(TermsProgram.runWith(AS_EUID_0, withScript(List.of("live", "total", "--meminfo-file", meminfo.toString()))), 83, "test-seam-at-root", "--meminfo-file");
        Asserts.refused(TermsProgram.runWith(AS_EUID_0, withScript(List.of("get", "L", "--terms-file", terms.toString()))), 83, "test-seam-at-root", "--terms-file");
        Asserts.refused(TermsProgram.runWith(AS_EUID_0, withScript(List.of("measure", "h", "--root", dir.toString()))), 83, "test-seam-at-root", "--root");
    }

    @Test
    void atEuid0_withoutAnySeam_theProgramStillWorks() {
        assertThat(TermsProgram.runWith(AS_EUID_0, withScript(List.of("schema"))).stdout()).isEqualTo("1\n");
    }

    private static List<String> withScript(List<String> args) {
        var all = new ArrayList<String>();
        all.add(TermsProgram.script().toString());
        all.addAll(args);
        return all;
    }
}
