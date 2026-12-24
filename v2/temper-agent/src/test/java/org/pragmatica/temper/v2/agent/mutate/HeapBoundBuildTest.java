package org.pragmatica.temper.v2.agent.mutate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.mutate.MutantBuild.BuildEnd;
import org.pragmatica.temper.v2.agent.mutate.adapter.HeapBoundBuild;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;

import static org.assertj.core.api.Assertions.assertThat;

/// C-T-MEMBOOK am2 (CTO): below what the lane asked, a mutant whose build is red and whose own part of the log holds a JVM's OutOfMemoryError is not checked (`OOM`), never RED.
class HeapBoundBuildTest {
    private static final String OOME = "java.lang.OutOfMemoryError: Java heap space\n";
    private static final Option<Bound> BOUND = Option.some(Bound.bound(1_000_000, 1_000).unwrap());
    private static final OwnRun RED = OwnRun.ownRun(1, Map.of("a.ATest", 1), List.of("a.ATest#x"), false);
    private static final OwnRun GREEN = OwnRun.ownRun(0, Map.of("a.ATest", 1), List.of(), false);
    private static final OwnRun IGNORED = OwnRun.ownRun(0, Map.of("a.ATest", 1), List.of("a.ATest#x"), false);
    private static final OwnRun NO_COMPILE = OwnRun.ownRun(1, Map.of(), List.of(), true);

    @TempDir
    Path root;

    private Path log() {
        return root.resolve("mutate.log");
    }

    private void say(String text) {
        Result.lift(Causes::fromThrowable, () -> Files.write(log(), text.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND)).unwrap();
    }

    private BuildEnd built(String mid, String said, OwnRun run, Option<Bound> bound) {
        return HeapBoundBuild.heapBoundBuild((_, _, _) -> {
                                                 say(said);
                                                 return Result.success(BuildEnd.buildEnd(run, false, 1, 1));
                                             },
                                             log())
                             .build(mid, List.of("mvn"), bound)
                             .unwrap();
    }

    private static MutantOutcome outcome(BuildEnd end) {
        return MutantOutcomes.classify(end.run(), List.of("a.ATest#x"), end.oom(), Bound.Reading.WITHIN);
    }

    @Test
    void aRedMutantWhoseOwnLogHoldsTheJvmOome_isNotChecked_andTheMarkerNamesIt() {
        say("[INFO] control\n");

        assertThat(outcome(built("m1", OOME, RED, BOUND))).isEqualTo(MutantOutcome.OOM);
        assertThat(root.resolve("oom-jvm")).hasContent("m1\n");
    }

    @Test
    void failuresMavenIgnored_andACompilerOutOfHeap_areNotCheckedEither() {
        assertThat(built("m1", OOME, IGNORED, BOUND).oom()).isTrue();
        assertThat(built("m2", OOME, NO_COMPILE, BOUND).oom()).isTrue();
        assertThat(root.resolve("oom-jvm")).hasContent("m1\nm2\n");
    }

    @Test
    void theOomeOfAnEarlierBuild_isNotThisMutants() {
        say(OOME);

        assertThat(outcome(built("m2", "[ERROR] ATest.x expected 1\n", RED, BOUND))).isEqualTo(MutantOutcome.RED);
        assertThat(root.resolve("oom-jvm")).doesNotExist();
    }

    @Test
    void aGreenMutantThatPrintsTheText_survives() {
        assertThat(built("m1", OOME, GREEN, BOUND).oom()).isFalse();
        assertThat(root.resolve("oom-jvm")).doesNotExist();
    }

    @Test
    void theControlIsLeftAsItIs() {
        assertThat(built("control", OOME, RED, Option.none()).oom()).isFalse();
        assertThat(root.resolve("oom-jvm")).doesNotExist();
    }
}
