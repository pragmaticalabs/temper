package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.cli.prove.adapter.PomXml;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.FILE;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.file;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.input;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.plan;

/// What each job of a plan hands to the verdict.
class RequiredTest {
    private static final String METHOD = " {\n    @Test\n    void t() {}\n}\n";

    private static Plan.Required of(Plan plan, String module, int index) {
        return plan.required()
                   .stream()
                   .filter(required -> required.job().modules().contains(module))
                   .toList()
                   .get(index);
    }

    private static PlanInput read(String... paths) {
        var given = input(file(FILE), "lib/src/L.java");
        var sources = Stream.of(paths)
                            .collect(Collectors.toMap(path -> path,
                                                      path -> "class " + path.substring(path.lastIndexOf('/') + 1, path.length() - 5)
                                                              + METHOD));
        var report = TestReport.testReport(given.head(), file(FILE), sources, Map.of(), PomXml.pomXml()).unwrap();

        return given.read(report);
    }

    @Test
    void carries_theJobsOfThePlanInOrder() {
        var planned = plan(input(file(FILE), "lib/src/L.java"));

        assertThat(planned.required()).extracting(Plan.Required::job).containsExactlyElementsOf(planned.jobs());
    }

    @Test
    void names_theCountedClassesInFull_byModule() {
        var planned = plan(read("lib/src/test/java/a/b/LibTest.java", "app/src/test/java/AppTest.java"));

        assertThat(of(planned, "lib", 0).counted()).containsEntry("lib", List.of("a.b.LibTest"))
                                                  .containsEntry("app", List.of("AppTest"));
    }

    @Test
    void gives_aShardOnlyItsOwnClasses() {
        var planned = plan(input(file(FILE), "split/src/S.java"));

        assertThat(of(planned, "split", 0).counted()).containsExactly(Map.entry("split", List.of("ATest", "BTest")));
        assertThat(of(planned, "split", 1).counted()).containsExactly(Map.entry("split", List.of("CTest")));
    }

    @Test
    void counts_nothing_inAJobThatOnlyCompiles() {
        var planned = plan(input(file("{\"modules\": {\"lib\": {\"leaveToCI\": \"r\"}}}"), "lib/src/L.java"));

        assertThat(planned.required())
            .filteredOn(required -> required.job().arguments().contains("test-compile"))
            .isNotEmpty()
            .allSatisfy(required -> assertThat(required.counted()).isEmpty());
    }

    @Test
    void carries_theModulesWithANotUnderstoodLine() {
        var files = ProveFixtures.repository();
        files.put("lib/pom.xml",
                  ScopeTest.child("lib",
                                  "root",
                                  "<build><plugins><plugin><artifactId>maven-surefire-plugin</artifactId><configuration>"
                                  + "<groups>Heavy</groups></configuration></plugin></plugins></build>"));
        var given = input(file(FILE), "lib/src/L.java");
        var report = TestReport.testReport(files,
                                           file(FILE),
                                           Map.of("lib/src/test/java/LibTest.java", "class LibTest" + METHOD),
                                           Map.of(),
                                           PomXml.pomXml())
                               .unwrap();
        var planned = plan(PlanInput.planInput(given.scope(), files, given.file(), report.classes(), given.shardLists(), given.seconds())
                                    .read(report));

        assertThat(of(planned, "lib", 0).unread()).containsExactly("lib");
    }

    @Test
    void prints_nothingOfWhatTheVerdictCompares() {
        var given = read("lib/src/test/java/a/b/LibTest.java");
        var planned = plan(given);

        assertThat(of(planned, "lib", 0).counted().get("lib")).containsExactly("a.b.LibTest");
        assertThat(ProofText.proofText(Proving.proving("c0",
                                                       "b0",
                                                       given.scope(),
                                                       planned,
                                                       List.of(),
                                                       List.of(),
                                                       Option.none()),
                                       "d",
                                       "main"))
            .contains("temper build")
            .doesNotContain("a.b.LibTest");
    }
}
