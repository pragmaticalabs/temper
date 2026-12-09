package org.pragmatica.temper.v2.ops.release;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// C-RELEASE-R1 (a): the jobs temper-release requires are the `needs` of `ci-ok` in .github/workflows/ci.yml, each matrix job expanded to the names
/// GitHub gives its shards, plus `ci-ok` itself. The script pins that list (`--required-jobs`); this test derives it from ci.yml, so a job added
/// to or dropped from ci-ok, or a shard count changed, fails here until the script's list is edited in the same change.
class ReleaseJobsTest {
    static final Path CI = Path.of("..", "..", ".github", "workflows", "ci.yml").toAbsolutePath().normalize();
    static final Pattern JOB = Pattern.compile("^  ([A-Za-z0-9_-]+):\\s*$");

    /// Each top-level job of ci.yml (two-space indent under `jobs:`) and the lines of its block.
    static Map<String, List<String>> blocks(List<String> lines) {
        var blocks = new java.util.LinkedHashMap<String, List<String>>();
        var inJobs = false;
        List<String> current = null;

        for (var line : lines) {
            if (line.equals("jobs:")) {
                inJobs = true;
                continue;
            }
            if (!inJobs) {
                continue;
            }

            var job = JOB.matcher(line);

            if (job.matches()) {
                current = new ArrayList<>();
                blocks.put(job.group(1), current);
            } else if (current != null) {
                current.add(line);
            }
        }
        return blocks;
    }

    static List<String> listValue(List<String> block, String key) {
        var pattern = Pattern.compile("^\\s+" + Pattern.quote(key) + ":\\s*\\[(.*)]\\s*$");

        return block.stream()
                    .map(pattern::matcher)
                    .filter(java.util.regex.Matcher::matches)
                    .findFirst()
                    .map(m -> Arrays.stream(m.group(1).split(",")).map(String::trim).toList())
                    .orElseThrow(() -> new AssertionError("no " + key + ": [..] in the block"));
    }

    static List<String> derived() throws Exception {
        var blocks = blocks(Files.readAllLines(CI));
        var names = new ArrayList<String>();

        for (var need : listValue(blocks.get("ci-ok"), "needs")) {
            var block = blocks.get(need);

            assertThat(block).as("<<ci-ok needs %s, a job of ci.yml>>", need).isNotNull();

            var name = block.stream().filter(l -> l.startsWith("    name: ")).map(l -> l.substring("    name: ".length()).trim()).findFirst();

            if (name.isPresent() && name.get().contains("${{ matrix.shard }}")) {
                for (var shard : listValue(block, "shard")) {
                    names.add(name.get().replace("${{ matrix.shard }}", shard));
                }
            } else {
                assertThat(name).as("<<%s: a display name other than the key would be what the run lists>>", need).isEmpty();
                names.add(need);
            }
        }
        names.add("ci-ok");
        return names;
    }

    @TempDir
    Path work;

    @Test
    void theScriptRequiresExactlyCiOkAndItsNeeds_shardsExpanded() throws Exception {
        var f = new ReleaseFixture(work);
        var r = f.release("--required-jobs");

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out().lines().toList()).isEqualTo(derived());
    }

    @Test
    void theDerivationReadsTodaysCiYml() throws Exception {
        assertThat(derived()).isEqualTo(ReleaseFixture.REQUIRED);
    }
}
