package org.pragmatica.temper.v2.agent.manifest;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;

/// temper#567: the heap git's limit leaves the agent holds the class scan of a seal. The real manifest read runs in a JVM of its own, under the `-Xmx` temper-terms derives and the unit's
/// flags, over 50,000 class files (10,000 test classes of 10 tests each, 40,000 others), once, and twice at the same time.
///
/// `-Dtemper.measure.ladder=<MiB>,<MiB>` runs the same at those heaps too and only prints them (`SEAL-HEAP`), for finding the smallest that works.
class AgentSealHeapTest {
    private static final long MIB = 1L << 20;
    private static final int TEST_CLASSES = 10_000;
    private static final int OTHER_CLASSES = 40_000;

    private record Run(int exit, String output) {}

    private static void workspace(Path workspace, Path out) {
        var classes = workspace.resolve("target/test-classes");

        for (var c = 0; c < TEST_CLASSES + OTHER_CLASSES; c++) {
            var type = SyntheticClass.type("p" + c % 100 + ".Sealed" + c + (c < TEST_CLASSES ? "Test" : ""));

            for (var m = 0; m < 10; m++) {
                type.method("method" + m, c < TEST_CLASSES ? SyntheticClass.TEST : "java.lang.Deprecated");
            }
            CollectorFixture.testClass(classes, type);
        }
        CollectorFixture.pomStep(workspace, out, 0, Option.some(CollectorFixture.pom(workspace)));
    }

    private static Run seal(Path root, long xmx, int reads) throws Exception {
        var command = new ArrayList<String>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-XX:+ExitOnOutOfMemoryError"));

        command.addAll(AgentNonHeapPeakTest.unitFlags());
        command.addAll(List.of("-Xmx" + xmx, "-cp", System.getProperty("java.class.path"), ManifestSealChild.class.getName(),
                               root.resolve("ws").toString(), root.resolve("out").toString(), "" + reads));
        var started = System.nanoTime();
        var child = new ProcessBuilder(command).redirectErrorStream(true).start();
        var output = new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(child.waitFor(2, TimeUnit.MINUTES)).isTrue();
        System.out.println("SEAL-HEAP xmx-MiB=" + xmx / MIB + " reads=" + reads + " exit=" + child.exitValue() + " seconds=" + (System.nanoTime() - started) / 1_000_000_000L
                           + " " + output.strip().replace('\n', ' '));

        return new Run(child.exitValue(), output);
    }

    @Test
    void theSealReadOfFiftyThousandClasses_fitsTheDerivedHeap_onceAndTwiceAtOnce(@TempDir Path root) throws Exception {
        var xmx = AgentNonHeapPeakTest.derived(root, "xmx");

        assertThat(xmx).as("the heap git's 512 MiB leaves").isEqualTo(448 * MIB);
        workspace(root.resolve("ws"), root.resolve("out"));
        for (var other : Stream.of(System.getProperty("temper.measure.ladder", "").split(",")).filter(word -> !word.isBlank()).toList()) {
            seal(root, Long.parseLong(other.strip()) * MIB, 1);
            seal(root, Long.parseLong(other.strip()) * MIB, 2);
        }
        for (var reads = 1; reads <= 2; reads++) {
            var run = seal(root, xmx, reads);

            assertThat(run.exit()).as(run.output()).isZero();
        }
    }
}
