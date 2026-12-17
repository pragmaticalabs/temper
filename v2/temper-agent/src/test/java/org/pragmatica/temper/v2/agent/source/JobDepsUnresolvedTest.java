package org.pragmatica.temper.v2.agent.source;

import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Collectors;

import org.pragmatica.temper.v2.agent.adapter.UnresolvedArtifact;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// #438 (C-438-1): a build whose outer Maven log names an unresolved dependency or plugin ends exit 6 (Maven exited non-zero) or exit 9 (exit 0 under `-fae` over a reported failure) with `<out>/maven-reported-failure` LEADING
/// with `deps-unresolved; <first coordinate>; <served text>`; the same logs without such a line read as before. The text is the one `UnresolvedArtifact` serves for a mutate control.
class JobDepsUnresolvedTest {
    private static final String LINE = "deps-unresolved; org.pragmatica-lite:terra-maven-plugin:jar:1.0.0-rc5; " + UnresolvedArtifact.SERVED;

    private static final String PLUGIN_LOG = """
        [INFO] Reactor Summary for parent 1.0:
        [INFO] core ............................................... SUCCESS [  1.2 s]
        [INFO] temper v2 controller daemon (S3 Terra app) ......... FAILURE [  0.5 s]
        [INFO] BUILD FAILURE
        [ERROR] Plugin org.pragmatica-lite:terra-maven-plugin:1.0.0-rc5 or one of its dependencies could not be resolved:
        [ERROR] Could not find artifact org.pragmatica-lite:terra-maven-plugin:jar:1.0.0-rc5 in central""";

    private static final String SAME_WITHOUT = """
        [INFO] Reactor Summary for parent 1.0:
        [INFO] core ............................................... SUCCESS [  1.2 s]
        [INFO] temper v2 controller daemon (S3 Terra app) ......... FAILURE [  0.5 s]
        [INFO] BUILD FAILURE""";

    private record Ended(int exit, String output, String file) {}

    @TempDir
    Path root;

    private Ended failing(String log, String failOn, String... args) throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();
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
    void servedTextIsTheOneTheMutatePathServes() {
        assertThat(UnresolvedArtifact.SERVED).isEqualTo("artifact unresolved: missing host seed OR the change names an artifact that does not exist");
    }

    @Test
    void exit6WithCouldNotFindArtifactLeadsWithDepsUnresolvedAndTheCoordinateThenTheModules() throws Exception {
        var done = failing(PLUGIN_LOG, "verify", "verify");

        assertThat(done.exit()).as(done.output()).isEqualTo(6);
        assertThat(done.file()).isEqualTo(LINE
                                         + "; Maven exited non-zero; FAILURE modules: temper v2 controller daemon (S3 Terra app)\n");
    }

    @Test
    void exit9UnderFaeWithCouldNotFindArtifactLeadsWithDepsUnresolved() throws Exception {
        var done = failing(PLUGIN_LOG, null, "-fae", "verify");

        assertThat(done.exit()).as(done.output()).isEqualTo(9);
        assertThat(done.file()).startsWith(LINE + "; FAILURE modules:");
    }

    @Test
    void aPluginLineAloneNamesThePluginCoordinate() throws Exception {
        var log = PLUGIN_LOG.lines().filter(l -> !l.contains("Could not find")).collect(Collectors.joining("\n"));
        var done = failing(log, "verify", "verify");

        assertThat(done.exit()).isEqualTo(6);
        assertThat(done.file()).startsWith("deps-unresolved; org.pragmatica-lite:terra-maven-plugin:1.0.0-rc5; ");
    }

    @Test
    void theSameLogsWithoutTheLineCarryNoDepsCause() throws Exception {
        var six = failing(SAME_WITHOUT, "verify", "verify");
        var nine = failing(SAME_WITHOUT, null, "-fae", "verify");

        assertThat(six.exit()).isEqualTo(6);
        assertThat(six.file()).isEqualTo("Maven exited non-zero; FAILURE modules: temper v2 controller daemon (S3 Terra app)\n");
        assertThat(nine.exit()).isEqualTo(9);
        assertThat(nine.file()).doesNotContain("deps-unresolved");
    }

    @Test
    void aResolutionLineInANestedBuildBeforeTheOuterSummaryIsNotTheCause() throws Exception {
        var log = "[ERROR] Could not find artifact nested:thing:jar:1 in central\n" + SAME_WITHOUT;
        var done = failing(log, "verify", "verify");

        assertThat(done.exit()).isEqualTo(6);
        assertThat(done.file()).doesNotContain("deps-unresolved");
    }
}
