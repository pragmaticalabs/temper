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
/// C-TEMPER-MQ (merge-queue trial): the fast tier and ci-ok run on pull_request and merge_group; the heavy tier runs on merge_group, push to main
/// and workflow_dispatch, never on pull_request, with no label path; heavy-ok on a pull_request only reports "deferred", and `scope` diffs the
/// merge_group base...head shas in the queue.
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
    void noJobIsFilteredByPathAndScopeAlwaysRuns() throws Exception {
        var text = Files.readString(CI);
        var jobs = jobs();

        assertThat(text).doesNotContainPattern("(?m)^\\s+paths(-ignore)?:").doesNotContain("heavy-scope").contains("O-1221-PROC item 3");
        assertThat(jobs).containsKey("scope");
        assertThat(jobs.get("scope")).noneMatch(l -> l.startsWith("    if:")).anyMatch(l -> l.contains("v2/ci/touches-code.sh"));
        for (var job : List.of("v2-part", "v2", "v2-ops", "v2-ops-sum", "v2-ops-heavy", "v2-ops-heavy-sum", "heavy-ok")) {
            assertThat(needs(jobs.get(job))).as(job).contains("scope");
        }
    }

    @Test
    void everyV2StepPastTheScopeLineGatesOnCode() throws Exception {
        for (var job : List.of("v2-part", "v2")) {
            var steps = steps(jobs().get(job));

            assertThat(steps.get(0)).as(job).contains("actions/checkout");
            assertThat(steps.get(1)).as(job).contains("not code").doesNotContain("if:");
            assertThat(steps.subList(2, steps.size())).as(job).isNotEmpty().allSatisfy(s -> assertThat(s).contains("if: needs.scope.outputs.code == 'true'"));
        }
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

    @Test
    void theMergeQueueTriggersTheWorkflow() throws Exception {
        var on = String.join("\n", triggers());

        assertThat(on).contains("  merge_group:\n    types: [checks_requested]").contains("  pull_request:").contains("  workflow_dispatch:");
    }

    @Test
    void theHeavyTierRunsInTheQueueAndNeverOnAPullRequest() throws Exception {
        var jobs = jobs();

        for (var job : List.of("v2-ops-heavy", "v2-ops-heavy-sum")) {
            assertThat(ifLine(jobs.get(job))).as(job)
                                             .contains("github.event_name == 'merge_group'")
                                             .contains("github.event_name == 'workflow_dispatch'")
                                             .contains("github.event_name == 'push' && github.ref == 'refs/heads/main'")
                                             .doesNotContain("pull_request");
        }
        for (var job : List.of("v2-part", "v2", "v2-ops", "v2-ops-sum", "scope")) {
            assertThat(ifLine(jobs.get(job))).as("%s runs on every trigger, the queue included", job).isEmpty();
        }
        assertThat(ifLine(jobs.get("ci-ok"))).isEqualTo("    if: always()");
    }

    @Test
    void heavyOkDefersOnlyOnAPullRequestAndStaysStrictElsewhere() throws Exception {
        var job = jobs().get("heavy-ok");
        var text = String.join("\n", job);
        var deferral = job.stream().filter(l -> l.contains("heavy gate deferred to the merge queue (C-TEMPER-MQ)")).toList();

        assertThat(ifLine(job)).isEqualTo("    if: always()");
        assertThat(deferral).singleElement().satisfies(l -> assertThat(l).contains("[ \"$EVENT\" = pull_request ]").contains("exit 0"));
        assertThat(text).contains("EVENT: ${{ github.event_name }}").contains("heavy gate not run at this head");
        assertThat(job.stream().filter(l -> l.contains("exit 0"))).as("the deferral is the one early success").hasSize(1);
    }

    @Test
    void scopeDiffsTheMergeGroupShasInTheQueue() throws Exception {
        var scope = String.join("\n", jobs().get("scope"));

        assertThat(scope).contains("github.event.merge_group.base_sha")
                         .contains("github.event.merge_group.head_sha")
                         .contains("pull_request|merge_group)");
    }

    @Test
    void noLabelConditionRemains() throws Exception {
        var text = Files.readString(CI);
        var code = String.join("\n", Files.readAllLines(CI).stream().filter(l -> !l.stripLeading().startsWith("#")).toList());

        assertThat(code).doesNotContain("labels").doesNotContain("github.event.label").doesNotContain("labeled");
        assertThat(text).contains("C-TEMPER-MQ");
    }
}
