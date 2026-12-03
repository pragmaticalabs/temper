package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// FI38 seam (r2 §1, r3 L-5): --meminfo-file and --terms-file are refused (83 test-seam-at-root) at euid 0, so only a
/// non-root caller can use them. This build runs as non-root, so the suite proves the non-root path directly (every other
/// test uses the seam). The root path is reached only by `unshare -Ur` (a user namespace that maps the caller to uid 0):
/// when the build host forbids it the test is SKIPPED, and the mutant "refusal removed" is then NOT-RUN, not RED.
class SeamAtRootTest {
    private static final List<String> AS_ROOT = List.of("unshare", "-Ur");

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
        var probe = TermsProgram.runWith(List.of("unshare", "-Ur", "id", "-u"), List.of());
        Assumptions.assumeTrue(probe.exit() == 0 && probe.stdout().strip().equals("0"), "unshare -Ur gives no euid 0 here: " + probe.stderr());
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());
        var prefix = List.of("unshare", "-Ur", "python3", "-I", TermsProgram.script().toString());

        for (var command : List.of("live total", "get L", "derive q", "check")) {
            var line = List.of(Commands.line(command, terms, meminfo));
            Asserts.refused(TermsProgram.runWith(prefix, line), 83, "test-seam-at-root", command + " at euid 0");
        }
    }

    @Test
    void atEuid0_withoutAnySeam_theProgramStillWorks(@TempDir Path dir) {
        var probe = TermsProgram.runWith(List.of("unshare", "-Ur", "id", "-u"), List.of());
        Assumptions.assumeTrue(probe.exit() == 0 && probe.stdout().strip().equals("0"), "unshare -Ur gives no euid 0 here: " + probe.stderr());
        var prefix = List.of("unshare", "-Ur", "python3", "-I", TermsProgram.script().toString());

        assertThat(TermsProgram.runWith(prefix, List.of("schema")).stdout()).isEqualTo("1\n");
    }
}
