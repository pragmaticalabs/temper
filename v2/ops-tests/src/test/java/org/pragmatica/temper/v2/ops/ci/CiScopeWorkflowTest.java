package org.pragmatica.temper.v2.ops.ci;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// O-1221-PROC item 3 in .github/workflows/ci.yml: one `scope` job (touches-code.sh) feeds both tiers; every job still runs and reports (no
/// workflow `paths` filter, `scope` has no `if`); on a not-code change only steps are skipped: the v2 job's steps gate on scope's `code`, the
/// ops shards run only the classes `readers` names, and the sums check exactly that set.
class CiScopeWorkflowTest {
    private static final Path CI = Path.of("..", "..", ".github", "workflows", "ci.yml").toAbsolutePath().normalize();
    private static final Pattern JOB = Pattern.compile("^  ([A-Za-z0-9_-]+):\\s*$");

    private static Map<String, List<String>> jobs() throws Exception {
        var blocks = new LinkedHashMap<String, List<String>>();
        var inJobs = false;
        List<String> current = null;

        for (var line : Files.readAllLines(CI)) {
            if (line.equals("jobs:")) {
                inJobs = true;
            } else if (inJobs && JOB.matcher(line).matches()) {
                var m = JOB.matcher(line);

                m.matches();
                current = new ArrayList<>();
                blocks.put(m.group(1), current);
            } else if (current != null) {
                current.add(line);
            }
        }
        return blocks;
    }

    /// the steps of a job, each as its lines joined
    private static List<String> steps(List<String> job) {
        var steps = new ArrayList<String>();
        var inSteps = false;

        for (var line : job) {
            if (line.equals("    steps:")) {
                inSteps = true;
            } else if (inSteps && line.startsWith("      - ")) {
                steps.add(line);
            } else if (inSteps && !steps.isEmpty() && (line.startsWith("        ") || line.isBlank())) {
                steps.set(steps.size() - 1, steps.getLast() + "\n" + line);
            }
        }
        return steps;
    }

    private static String needs(List<String> job) {
        return job.stream().filter(l -> l.startsWith("    needs:")).findFirst().orElse("");
    }

    @Test
    void noJobIsFilteredByPathAndScopeAlwaysRuns() throws Exception {
        var text = Files.readString(CI);
        var jobs = jobs();

        assertThat(text).doesNotContainPattern("(?m)^\\s+paths(-ignore)?:").doesNotContain("heavy-scope").contains("O-1221-PROC item 3");
        assertThat(jobs).containsKey("scope");
        assertThat(jobs.get("scope")).noneMatch(l -> l.startsWith("    if:")).anyMatch(l -> l.contains("v2/ci/touches-code.sh"));
        for (var job : List.of("v2", "v2-ops", "v2-ops-sum", "v2-ops-heavy", "v2-ops-heavy-sum", "heavy-ok")) {
            assertThat(needs(jobs.get(job))).as(job).contains("scope");
        }
    }

    @Test
    void everyV2StepPastTheScopeLineGatesOnCode() throws Exception {
        var steps = steps(jobs().get("v2"));

        assertThat(steps.get(0)).contains("actions/checkout");
        assertThat(steps.get(1)).contains("not code").doesNotContain("if:");
        assertThat(steps.subList(2, steps.size())).isNotEmpty().allSatisfy(s -> assertThat(s).contains("if: needs.scope.outputs.code == 'true'"));
    }

    @Test
    void theShardsRunOnlyTheReadersAndSkipTheBuildWhenTheyHaveNone() throws Exception {
        for (var job : List.of("v2-ops", "v2-ops-heavy")) {
            var steps = steps(jobs().get(job));
            var shard = steps.stream().filter(s -> s.contains("v2/ci/ops-shard.sh")).findFirst().orElseThrow();

            assertThat(shard).as(job).contains("needs.scope.outputs.readers");
            for (var s : steps.stream().filter(s -> s.contains("setup-java") || s.contains("terra") || s.contains("mvn ")).toList()) {
                assertThat(s).as("%s: %s", job, s.lines().findFirst().orElse("")).contains("steps.shard.outputs.test != 'NONE' || steps.shard.outputs.it != 'NONE'");
            }
        }
    }

    @Test
    void theSumsCheckExactlyTheReaders() throws Exception {
        for (var job : List.of("v2-ops-sum", "v2-ops-heavy-sum")) {
            assertThat(String.join("\n", jobs().get(job))).as(job).contains("needs.scope.outputs.readers").contains("not code");
        }
    }
}
