package org.pragmatica.temper.v2.ops.ci;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;


/// v2/ci/v2-shard.sh: part k's excludes file leaves out exactly the classes of the other parts, so every class runs in exactly one part, and it keeps surefire's own
/// default exclude. The real script is copied beside a synthetic v2 tree; ops-tests is not its module.
class V2ShardTest {
    private static final Path SCRIPT = Path.of("..", "ci", "v2-shard.sh").toAbsolutePath().normalize();
    private static final List<String> ALL = List.of("a.x.AlphaTest", "a.x.BetaTest", "b.y.AlphaTest", "b.y.GammaTest", "b.y.z.DeltaTest");

    record Out(int rc, String out) {}

    @TempDir
    Path root;

    @BeforeEach
    void aTree() throws IOException {
        Files.createDirectories(root.resolve("ci"));
        Files.copy(SCRIPT, root.resolve("ci/v2-shard.sh"));
        Files.writeString(root.resolve("ci/v2-shard-times.txt"), "# times\n500 a.x.BetaTest\n40 b.y.GammaTest\n9 gone.OldTest\n");
        for (var c : ALL) {
            plant(c.startsWith("a.") ? "temper-a" : "temper-b", c);
        }
        plant("temper-b", "b.y.Helper");
        plant("ops-tests", "o.OpsTest");
    }

    private void plant(String module, String name) throws IOException {
        var file = root.resolve(module + "/src/test/java/" + name.replace('.', '/') + ".java");

        Files.createDirectories(file.getParent());
        Files.writeString(file, "class X {}\n");
    }

    private Out shard(String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of("bash", root.resolve("ci/v2-shard.sh").toString()));

        command.addAll(List.of(args));

        var out = Files.createTempFile(root, "out", ".txt");
        var process = HermeticProcess.start(HermeticProcess.builder(command).redirectErrorStream(true).redirectOutput(out.toFile()));

        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        return new Out(process.exitValue(), Files.readString(out));
    }

    @Test
    void everyClassIsLeftOutOfEveryPartButOne() throws Exception {
        for (var n : List.of(1, 2, 3, 7)) {
            var ran = new ArrayList<String>();

            for (var k = 1; k <= n; k++) {
                var out = shard(String.valueOf(k), String.valueOf(n));
                var lines = out.out().lines().toList();
                var left = lines.stream().skip(1).map(l -> l.replaceAll("\\.java$", "").replace('/', '.')).toList();

                assertThat(out.rc()).as(out.out()).isZero();
                assertThat(lines.getFirst()).as("surefire's default exclude, which the file replaces").isEqualTo("**/*$*");
                assertThat(ALL).containsAll(left);
                ALL.stream().filter(c -> !left.contains(c)).forEach(ran::add);
            }
            assertThat(ran).as("%d parts", n).containsExactlyInAnyOrderElementsOf(ALL);
        }
    }

    @Test
    void classesListsEveryTestClassOutsideOpsTests() throws Exception {
        assertThat(shard("classes").out().lines().toList()).containsExactlyElementsOf(new TreeSet<>(ALL));
    }

    @Test
    void aPartThatDoesNotExistIsRefused() throws Exception {
        for (var args : List.of(new String[] {"3", "2"}, new String[] {"0", "2"}, new String[] {"x", "2"}, new String[] {"1", "0"})) {
            assertThat(shard(args).rc()).as(String.join(" ", args)).isEqualTo(2);
        }
    }
}
