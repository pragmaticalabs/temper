package org.pragmatica.temper.dist.gate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.testsupport.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;


/// `derive.py` refuses a frozen input that is not the frozen shape: its counts (a dropped id exactly once, three `first-act:` lines,
/// three `map:` lines, thirteen `from <stage>` parts, the three moved script paths and the two C7 acts) are the guard that keeps the derivation from
/// silently dropping the wrong thing (C-V224-R1 4: the mutants that loosened each count survived until these cases).
class RowsDeriveGuardsTest {
    static final String FROZEN_GATES = GateData.read("frozen-r13j/host-gates.rows");
    static final String FROZEN_ENTRY = GateData.read("frozen-r13j/entry-points.rows");
    @TempDir
    static Path shared;

    @Test
    void theUnmodifiedFrozenInput_derives(@TempDir Path dir) throws Exception {
        assertThat(derive(dir, FROZEN_GATES, FROZEN_ENTRY)).isZero();
    }

    @TestFactory
    Stream<DynamicTest> aFrozenInputOffItsShape_isRefused() {
        return Stream.of(dynamicTest("a dropped row twice", () -> assertThat(derive(shared.resolve("a"), duplicated("kiln-stop"), FROZEN_ENTRY)).isNotZero()),
                         dynamicTest("the dropped seed-host row twice", () -> assertThat(derive(shared.resolve("e"), duplicated("seed-host"), FROZEN_ENTRY)).isNotZero()),
                         dynamicTest("the c7-on act line changed", () -> assertThat(derive(shared.resolve("f"), FROZEN_GATES.replace("seed-host c7-on", "seed-host c7-onX"), FROZEN_ENTRY)).isNotZero()),
                         dynamicTest("a fourth first-act line", () -> assertThat(derive(shared.resolve("b"), FROZEN_GATES, FROZEN_ENTRY.replaceFirst("(?m)^first-act: ", "first-act: x | y | 1 | z | w\nfirst-act: "))).isNotZero()),
                         dynamicTest("a fourteenth from-stage part", () -> assertThat(derive(shared.resolve("c"), FROZEN_GATES, FROZEN_ENTRY + "\nid: zz\nhosts: bigboy from S3A\n")).isNotZero()),
                         dynamicTest("a moved path one fewer", () -> assertThat(derive(shared.resolve("d"), FROZEN_GATES.replaceFirst("/usr/local/lib/temper-gate/alloc", "/x/alloc"), FROZEN_ENTRY)).isNotZero()));
    }

    /// The frozen rows with the block of `id` repeated right after itself.
    private static String duplicated(String id) {
        var blocks = FROZEN_GATES.split("\n\n", -1);
        var out = new StringBuilder();

        for (var block : blocks) {
            out.append(block).append("\n\n");
            if (("\n" + block + "\n").contains("\nid: " + id + "\n")) {
                out.append(block).append("\n\n");
            }
        }

        return out.substring(0, out.length() - 2);
    }

    private static int derive(Path dir, String gates, String entry) throws IOException, InterruptedException {
        var in = Files.createDirectories(dir.resolve("in"));

        Files.writeString(in.resolve("host-gates.rows"), gates, StandardCharsets.UTF_8);
        Files.writeString(in.resolve("entry-points.rows"), entry, StandardCharsets.UTF_8);

        var run = HermeticProcess.builder("python3", "-I", GateData.ROWS_DIR.resolve("derive.py").toString(), in.toString(), dir.resolve("out").toString())
                                 .redirectErrorStream(true)
                                 .start();
        var log = new String(run.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(run.waitFor(60, TimeUnit.SECONDS)).as(log).isTrue();

        return run.exitValue();
    }
}
