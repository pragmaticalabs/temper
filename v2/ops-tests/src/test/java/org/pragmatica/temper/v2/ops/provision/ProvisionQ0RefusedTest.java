package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;


/// The #426 one-release acceptance of the retired `--q0` is over: bigboy's installed temper-update (12-19) no longer passes it. `--q0` is now an unknown flag like any
/// other: a usage error (rc 2) before any read, the root untouched, seed-host never called.
class ProvisionQ0RefusedTest {
    @TempDir
    Path work;

    static List<List<String>> spellings() {
        return List.of(List.of("--q0", "1"), List.of("--q0=1"), List.of("--q0"));
    }

    @ParameterizedTest
    @MethodSource("spellings")
    void theRetiredFlagIsRefusedAsUsageAndNothingChanges(List<String> q0) throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var before = f.snapshot();
        var r = f.provision(ProvisionFixture.SCRIPT, q0.toArray(String[]::new));

        assertThat(r.rc()).as("<<%s is usage>> %s", q0, r.out()).isEqualTo(2);
        assertThat(r.out()).as("<<%s: argparse names it>>", q0).contains("unrecognized arguments: --q0");
        assertThat(r.out()).as("<<%s: no retired-flag notice>>", q0).doesNotContain("is retired and ignored");
        assertThat(f.snapshot()).as("<<%s: root unchanged>>", q0).isEqualTo(before);
        assertThat(Files.exists(work.resolve("seed-argv.log"))).as("<<%s: seed-host not called>>", q0).isFalse();
    }
}
