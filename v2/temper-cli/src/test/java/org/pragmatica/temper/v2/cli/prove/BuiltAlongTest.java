package org.pragmatica.temper.v2.cli.prove;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.cli.prove.adapter.PomXml;
import org.pragmatica.temper.v2.cli.prove.adapter.ProveJson;

import static org.assertj.core.api.Assertions.assertThat;

/// A job runs the tests of the modules it names and of no other, or the plan is refused (temper#553).
class BuiltAlongTest {
    private static PlanInput input(Map<String, String> files) {
        return input(files, ProveFixtures.classes(), "lib/src/main/java/A.java");
    }

    private static PlanInput input(Map<String, String> files, Map<String, List<String>> classes, String... changed) {
        var file = ProveFixtures.file(ProveFixtures.FILE);
        var scope = Scope.scope(ScopeInput.scopeInput(files, files, List.of(changed)), file.documents(), PomXml.pomXml())
                         .unwrap();

        return PlanInput.planInput(scope, files, file, classes, ProveFixtures.lists(), Map.of());
    }

    private static List<String> words(Plan plan, String module) {
        return plan.jobs()
                   .stream()
                   .filter(job -> job.modules().equals(List.of(module)))
                   .findFirst()
                   .orElseThrow()
                   .arguments();
    }

    @Test
    void keeps_anAggregatingProfileModuleFromItsChildren() {
        var files = ProveFixtures.repository();
        files.put("e2e/pom.xml", ScopeTest.child("e2e", "root", ScopeTest.deps("app") + ScopeTest.modules("child")));
        files.put("e2e/child/pom.xml", ScopeTest.child("child", "root", ""));

        var classes = new HashMap<>(ProveFixtures.classes());
        classes.put("e2e/child", List.of("ChildIT"));
        files.put("e2e/child/src/test/java/ChildIT.java", "");

        var plan = ProveFixtures.plan(input(files, classes, "lib/src/main/java/A.java", "e2e/src/main/java/A.java",
                                            "e2e/child/src/main/java/A.java"));

        assertThat(words(plan, "e2e")).containsSequence("-f", "e2e/pom.xml", "-N");
        assertThat(words(plan, "e2e/child")).containsSequence("-f", "e2e/child/pom.xml")
                                            .doesNotContain("-N");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"-am\"", "\"--also-make\"", "\"-amd\"", "\"--also-make-dependents\"", "\"-pl\", \"lib\"",
        "\"-pllib\"", "\"--projects=lib\"", "\"-f\", \"lib/pom.xml\"", "\"-flib/pom.xml\"", "\"--file\", \"pom.xml\""})
    void refuses_anArgumentOfProveJsonThatChoosesModules(String words) {
        var read = ProveJson.proveJson().read(Option.some("{\"arguments\": [" + words + "]}"));

        String said = read.fold(cause -> cause.message(), _ -> "read");

        assertThat(said).contains("must not choose modules");
    }

    @ParameterizedTest
    @ValueSource(strings = {"-am", "--also-make-dependents", "-pl lib", "-f lib/pom.xml"})
    void refuses_mavenConfigThatChoosesModules(String words) {
        var files = ProveFixtures.repository();
        files.put(".mvn/maven.config", "-T\n1C\n" + words + "\n");

        assertThat(ProveFixtures.refusal(input(files))).contains(".mvn/maven.config: must not choose modules");
    }

    @Test
    void takes_mavenConfigThatChoosesNone() {
        var files = ProveFixtures.repository();
        files.put(".mvn/maven.config", "-T 1C\n--no-transfer-progress\n-ff\n-Da.b=1\n");

        assertThat(ProveFixtures.refusal(input(files))).startsWith("planned: ");
    }
}
