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


/// The CI workflow: every job always runs and reports, on a pull request and in the merge queue; a change that touches no code skips steps, never jobs;
/// and `ci-ok`, the required check, needs every job that tests something.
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

    /// the lines of the top-level `on:` block
    private static List<String> triggers() throws Exception {
        var lines = Files.readAllLines(CI);
        var start = lines.indexOf("on:");
        var block = new ArrayList<String>();

        for (var line : lines.subList(start + 1, lines.size())) {
            if (!line.isEmpty() && !line.startsWith(" ")) {
                break;
            }
            block.add(line);
        }
        return block;
    }

    private static String ifLine(List<String> job) {
        return job.stream().filter(l -> l.startsWith("    if:")).findFirst().orElse("");
    }

    private static String needs(List<String> job) {
        return job.stream().filter(l -> l.startsWith("    needs:")).findFirst().orElse("");
    }

    @Test
    void noJobIsFilteredByPathAndEveryTestJobAsksTheScope() throws Exception {
        var jobs = jobs();

        assertThat(Files.readString(CI)).doesNotContainPattern("(?m)^\\s+paths(-ignore)?:");
        assertThat(jobs.get("scope")).anyMatch(l -> l.contains("v2/ci/touches-code.sh"));
        for (var job : List.of("v2-part", "v2", "v2-ops", "setup")) {
            assertThat(needs(jobs.get(job))).as(job).contains("scope");
        }
    }

    @Test
    void everyStepPastTheScopeLineGatesOnCode() throws Exception {
        for (var job : List.of("v2-part", "v2", "v2-ops")) {
            var steps = steps(jobs().get(job));

            assertThat(steps.get(0)).as(job).contains("actions/checkout");
            assertThat(steps.get(1)).as(job).contains("not code").doesNotContain("if:");
            assertThat(steps.subList(2, steps.size())).as(job).isNotEmpty().allSatisfy(s -> assertThat(s).containsPattern("if: (needs\\.scope\\.outputs\\.code == 'true'|failure\\(\\))"));
        }
    }

    @Test
    void theMergeQueueTriggersTheWorkflow() throws Exception {
        var on = String.join("\n", triggers());

        assertThat(on).contains("  merge_group:\n    types: [checks_requested]").contains("  pull_request:").contains("  workflow_dispatch:");
    }

    @Test
    void everyJobRunsOnEveryTriggerAndTheRequiredCheckNeedsEachOfThem() throws Exception {
        var jobs = jobs();

        for (var job : jobs.keySet()) {
            assertThat(ifLine(jobs.get(job))).as(job).isEqualTo(job.equals("ci-ok") ? "    if: always()" : "");
        }
        assertThat(needs(jobs.get("v2"))).contains("v2-part");
        for (var job : List.of("v2", "v2-ops", "setup")) {
            assertThat(needs(jobs.get("ci-ok"))).as(job).contains(job);
        }
    }

    @Test
    void scopeDiffsTheMergeGroupShasInTheQueue() throws Exception {
        var scope = String.join("\n", jobs().get("scope"));

        assertThat(scope).contains("github.event.merge_group.base_sha")
                         .contains("github.event.merge_group.head_sha")
                         .contains("pull_request|merge_group)");
    }
}
