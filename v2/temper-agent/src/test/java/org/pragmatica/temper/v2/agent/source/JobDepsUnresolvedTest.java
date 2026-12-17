package org.pragmatica.temper.v2.agent.source;

import java.nio.file.Path;
import java.util.Map;


import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// #460: the one reader of the Maven log is the agent's (`MavenLog`, pinned by `MavenLogReaderTest`); `job.sh` carries no scan of its own for a resolution failure (#438's shell scan was removed), so a log that names one
/// still ends exit 6 or 9 with `<out>/maven-reported-failure` holding only what the script itself knows: the FAILURE modules, or what Maven reported under exit 0.
class JobDepsUnresolvedTest {
    private static final String PLUGIN_LOG = """
        [INFO] Reactor Summary for parent 1.0:
        [INFO] core ............................................... SUCCESS [  1.2 s]
        [INFO] temper v2 controller daemon (S3 Terra app) ......... FAILURE [  0.5 s]
        [INFO] BUILD FAILURE
        [ERROR] Plugin org.pragmatica-lite:terra-maven-plugin:1.0.0-rc5 or one of its dependencies could not be resolved:
        [ERROR] Could not find artifact org.pragmatica-lite:terra-maven-plugin:jar:1.0.0-rc5 in central""";

    private record Ended(int exit, String output, String file) {}

    @TempDir
    Path root;
    private int cases;

    private Ended failing(String log, String failOn, String... args) throws Exception {
        var fx = new JobFixture(root.resolve("case" + cases++), Map.of()).bundled();
        var all = new String[args.length + 3];

        all[0] = "--bundle";
        all[1] = fx.bundle.toString();
        all[2] = "--";
        System.arraycopy(args, 0, all, 3, args.length);
        var done = fx.job(failOn == null
                          ? Map.of("STUB_LOG", log)
                          : Map.of("STUB_LOG", log, "STUB_FAIL_ON", failOn),
                          all);

        return new Ended(done.exit(), done.output(), fx.file("maven-reported-failure"));
    }

    @Test
    void exit6NamesOnlyTheFailureModules_aResolutionLineInTheLogIsNotScannedHere() throws Exception {
        var done = failing(PLUGIN_LOG, "verify", "verify");

        assertThat(done.exit()).as(done.output()).isEqualTo(6);
        assertThat(done.file()).isEqualTo("Maven exited non-zero; FAILURE modules: temper v2 controller daemon (S3 Terra app)\n");
    }

    @Test
    void exit9UnderFaeNamesOnlyWhatMavenReported_aResolutionLineInTheLogIsNotScannedHere() throws Exception {
        var done = failing(PLUGIN_LOG, null, "-fae", "verify");

        assertThat(done.exit()).as(done.output()).isEqualTo(9);
        assertThat(done.file()).startsWith("Maven reported ").doesNotContain("deps-unresolved");
    }
}
