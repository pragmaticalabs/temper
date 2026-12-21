package org.pragmatica.temper.v2.ops.ci;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;


/// v2/ci/ops-shard.sh tiers (owner 2026-12-21: the heavy ops tests are a pre-merge gate, every PR push runs the fast tier). The real
/// script is copied beside a synthetic ops-tests tree and a synthetic ops-heavy.txt, so the arms pin the rule, not today's class list:
/// (a) the fast tier (also the default) places every class NOT listed in ops-heavy.txt; (b) the heavy tier places only listed classes;
/// (c) per tier every class lands in exactly one shard, and fast + heavy together are every class; (d) a listed class with no test source
/// fails the script and is named.
class OpsShardTierTest {
    private static final Path SCRIPT = Path.of("..", "ci", "ops-shard.sh").toAbsolutePath().normalize();
    private static final List<String> ALL = List.of("AlphaTest", "BetaIT", "GammaTest", "DeltaTest", "EpsilonIT", "ZetaTest");
    private static final List<String> HEAVY = List.of("BetaIT", "DeltaTest");

    record Out(int rc, String out, String err) {}

    @TempDir
    Path root;

    @BeforeEach
    void aTreeWithItsHeavyList() throws IOException {
        Files.createDirectories(root.resolve("ci"));
        Files.createDirectories(root.resolve("ops-tests/src/test/java/x/y"));
        Files.copy(SCRIPT, root.resolve("ci/ops-shard.sh"));
        Files.writeString(root.resolve("ci/ops-shard-times.txt"), "# times\n500 BetaIT\n400 DeltaTest\n50 AlphaTest\n");
        writeHeavy(HEAVY);

        for (var c : ALL) {
            Files.writeString(root.resolve("ops-tests/src/test/java/x/y/" + c + ".java"), "class " + c + " {}\n");
        }
    }

    private void writeHeavy(List<String> classes) throws IOException {
        Files.writeString(root.resolve("ci/ops-heavy.txt"), "# heavy\n" + String.join("\n", classes) + "\n");
    }

    private Out shard(String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of("bash", root.resolve("ci/ops-shard.sh").toString()));
        command.addAll(List.of(args));
        var builder = HermeticProcess.builder(command);
        var stdout = Files.createTempFile(root, "out", ".txt");
        var stderr = Files.createTempFile(root, "err", ".txt");

        builder.redirectOutput(stdout.toFile());
        builder.redirectError(stderr.toFile());
        var process = builder.start();

        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("timed out: " + command);
        }
        return new Out(process.exitValue(), Files.readString(stdout), Files.readString(stderr));
    }

    /// Every class the tier places across the shards 1..n, one entry per placement (so a duplicate shows).
    private List<String> placed(int n, String... tier) throws Exception {
        var classes = new ArrayList<String>();

        for (var k = 1; k <= n; k++) {
            var args = new ArrayList<String>(List.of(String.valueOf(k), String.valueOf(n)));
            args.addAll(List.of(tier));
            var out = shard(args.toArray(String[]::new));
            assertThat(out.rc()).as("shard %d of %d %s: %s", k, n, List.of(tier), out.err()).isEqualTo(0);
            out.out().lines().map(l -> l.substring(l.indexOf('=') + 1)).filter(v -> !v.equals("NONE")).forEach(v -> classes.addAll(List.of(v.split(","))));
        }
        return classes;
    }

    @Test
    void fastPlacesEveryClassNotListedAsHeavy() throws Exception {
        var expected = ALL.stream().filter(c -> !HEAVY.contains(c)).sorted().toList();

        assertThat(placed(3, "fast")).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void fastIsTheDefaultTier() throws Exception {
        assertThat(placed(3)).doesNotContainAnyElementsOf(HEAVY).hasSize(ALL.size() - HEAVY.size());
    }

    @Test
    void heavyPlacesOnlyTheListedClasses() throws Exception {
        assertThat(placed(3, "heavy")).containsExactlyInAnyOrderElementsOf(HEAVY);
    }

    @Test
    void fastAndHeavyTogetherAreEveryClassExactlyOnce() throws Exception {
        var both = new ArrayList<>(placed(2, "fast"));

        both.addAll(placed(2, "heavy"));
        assertThat(both).containsExactlyInAnyOrderElementsOf(new TreeSet<>(ALL));
    }

    @Test
    void aListedClassWithNoTestSourceFailsAndIsNamed() throws Exception {
        writeHeavy(List.of("BetaIT", "GhostTest"));

        for (var tier : List.of("heavy", "fast")) {
            var out = shard("1", "2", tier);

            assertThat(out.rc()).as("tier %s", tier).isNotEqualTo(0);
            assertThat(out.err() + out.out()).as("tier %s names the class", tier).contains("GhostTest");
        }
    }

    @Test
    void anUnknownTierIsRefused() throws Exception {
        assertThat(shard("1", "2", "medium").rc()).isNotEqualTo(0);
    }

    // C-HEAVY-REQ F1: v2/ci/touches-code.sh short-circuits the heavy tier for a PR that changes only docs/, *.md or ops/v2/provision/terms/*.toml.
    // That is sound only while no heavy class reads such a path (OomdEffectiveValueTest reads provision/REHEARSAL.md; it is fast). The scan reads
    // each listed class's own source for the not-code path forms; a helper class that copies committed files is not traced.
    private static final Path REAL_HEAVY = Path.of("..", "ci", "ops-heavy.txt").toAbsolutePath().normalize();
    private static final Path TEST_SOURCES = Path.of("src", "test", "java").toAbsolutePath().normalize();
    private static final Pattern NOT_CODE_PATH = Pattern.compile("\\.md\"|\"docs/|provision/terms|\"terms\"");

    private static List<String> readersOfNotCodePaths(List<String> classes) throws IOException {
        var offenders = new ArrayList<String>();

        for (var c : classes) {
            List<Path> sources;
            try (Stream<Path> files = Files.walk(TEST_SOURCES)) {
                sources = files.filter(f -> f.getFileName().toString().equals(c + ".java")).toList();
            }
            assertThat(sources).as("<<test source of heavy class %s>>", c).hasSize(1);
            if (NOT_CODE_PATH.matcher(Files.readString(sources.getFirst())).find()) {
                offenders.add(c);
            }
        }
        return offenders;
    }

    @Test
    void noHeavyClassReadsAPathTheHeavyShortCircuitCallsNotCode() throws IOException {
        var heavy = Files.readAllLines(REAL_HEAVY).stream().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).toList();

        assertThat(heavy).as("<<the real heavy list>>").isNotEmpty();
        assertThat(readersOfNotCodePaths(heavy)).as("<<heavy classes that read docs/, *.md or provision/terms: a docs-only PR would skip them>>").isEmpty();
    }

    @Test
    void theGuardNamesAClassThatReadsMarkdown() throws IOException {
        assertThat(readersOfNotCodePaths(List.of("OomdEffectiveValueTest", "UpdateDrainTest"))).containsExactly("OomdEffectiveValueTest");
    }
}
