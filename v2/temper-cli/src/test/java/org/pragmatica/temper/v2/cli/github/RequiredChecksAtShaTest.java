package org.pragmatica.temper.v2.cli.github;

import java.nio.file.Path;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.github.GhWorld.*;

/// Invariant (S7 WP2, G6): required checks are judged at the EXACT sha asked for, newest run per name, a missing run pending, an empty read not green.
/// The adapter is the real one, `gh` is the executable fake on the PATH, so the commit the request names is in the test's reach.
class RequiredChecksAtShaTest {
    @TempDir
    Path tmp;

    private RequiredChecks judgedAt(GhWorld world, String sha) {
        var github = world.github();
        return RequiredChecks.judged(value(github.requiredChecks(BASE)), value(github.checkRuns(sha)));
    }

    @Test
    void runsAreReadAtTheShaArgument_notTheBranchHead() {
        var world = create(tmp).runs(H2, "build completed success " + T0 + " " + T0, "test completed success " + T0 + " " + T0)
                               .runs(H1, "build completed failure " + T0 + " " + T0, "test completed success " + T0 + " " + T0)
                               .set("head", H2);

        assertThat(judgedAt(world, H1)).isEqualTo(new RequiredChecks.Red(java.util.List.of("build:failure")));
        assertThat(judgedAt(world, H2)).isEqualTo(new RequiredChecks.Green(2));
    }

    @Test
    void newerRedRerun_beatsOlderGreen_throughTheAdapter() {
        var world = create(tmp).runs(H1, "build completed success " + T0 + " " + T0, "build completed failure " + T1 + " " + T1,
                                     "test completed success " + T0 + " " + T0);

        assertThat(judgedAt(world, H1)).isEqualTo(new RequiredChecks.Red(java.util.List.of("build:failure")));
    }

    @Test
    void requiredNameWithNoRun_isPending() {
        var world = create(tmp).runs(H1, "build completed success " + T0 + " " + T0);

        assertThat(judgedAt(world, H1)).isEqualTo(new RequiredChecks.Pending(java.util.List.of("test")));
    }

    @Test
    void unfinishedRun_isPending_withNullConclusionAndCompletion() {
        var world = create(tmp).runs(H1, "build completed success " + T0 + " " + T0, "test in_progress - " + T0 + " -");

        assertThat(judgedAt(world, H1)).isEqualTo(new RequiredChecks.Pending(java.util.List.of("test")));
    }

    @Test
    void redNonRequiredCheck_isIgnored() {
        var world = create(tmp).runs(H1, "build completed success " + T0 + " " + T0, "test completed success " + T0 + " " + T0,
                                     "lint completed failure " + T0 + " " + T0);

        assertThat(judgedAt(world, H1)).isEqualTo(new RequiredChecks.Green(2));
    }

    @Test
    void emptyRulesetRead_isASuccessfulEmptyRead_judgedNoneRequired() {
        var world = create(tmp).set("rules." + BASE, "").runs(H1, "build completed success " + T0 + " " + T0);

        assertThat(value(world.github().requiredChecks(BASE))).isEmpty();
        assertThat(judgedAt(world, H1)).isEqualTo(new RequiredChecks.NoneRequired());
    }

    @Test
    void aLongRunList_isReadWhole_notDeadlockedOnThePipe() {
        var rows = IntStream.range(0, 2000).mapToObj(i -> "job" + i + " completed success " + T0 + " " + T0).toArray(String[]::new);
        var world = create(tmp).runs(H1, rows);

        assertThat(value(world.github().checkRuns(H1))).hasSize(2000);
    }
}
