package org.pragmatica.temper.v2.terms;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The program as an installed artifact (r2 §1.3): shebang `#!/usr/bin/python3 -I` (the kernel passes -I as the one
/// interpreter argument; no env, no PATH lookup), executable, stdlib only, and a python3 that has tomllib (3.11+) on the
/// host that builds it [r2: python3 >= 3.11 on the hosts is unverified, so the first build shows it].
class ProgramFileTest {
    private static final List<String> ALLOWED_IMPORTS = List.of("decimal", "hashlib", "os", "re", "sys", "tomllib");

    @Test
    void shebang_isTheFrozenInterpreterLineWithIsolatedMode() throws IOException {
        var first = Files.readAllLines(TermsProgram.script()).getFirst();

        assertThat(first).isEqualTo("#!/usr/bin/python3 -I");
    }

    @Test
    void program_isExecutable() {
        assertThat(Files.isExecutable(TermsProgram.script())).isTrue();
    }

    @Test
    void program_importsOnlyTheStandardLibraryItNeeds() throws IOException {
        var imports = Files.readAllLines(TermsProgram.script()).stream()
                           .map(String::strip)
                           .filter(l -> Pattern.matches("(import|from) .*", l))
                           .map(l -> l.split("[ ,]+")[1])
                           .distinct()
                           .toList();

        assertThat(imports).isNotEmpty().isSubsetOf(ALLOWED_IMPORTS);
    }

    @Test
    void python3_isAtLeast311_forTomllib() {
        var outcome = TermsProgram.runWith(List.of("python3", "-c", "import sys; print('%d.%d' % sys.version_info[:2]); import tomllib"), List.of());

        assertThat(outcome.exit()).as("python3 with tomllib, stderr=" + outcome.stderr()).isZero();
        var parts = outcome.stdout().strip().split("\\.");
        assertThat(Integer.parseInt(parts[0]) * 100 + Integer.parseInt(parts[1])).as("python " + outcome.stdout().strip()).isGreaterThanOrEqualTo(311);
    }
}
