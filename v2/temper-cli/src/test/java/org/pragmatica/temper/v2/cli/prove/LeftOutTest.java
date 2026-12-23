package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.cli.prove.adapter.PomXml;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.FILE;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.file;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.input;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.plan;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.refusal;

/// What a plan leaves out: exclusions read from build files, the arguments for a module's own tags, and the lines that name it.
class LeftOutTest {
    private static final String METHOD = " {\n    @Test\n    void t() {}\n}\n";

    private static TestReport report(Map<String, String> head, Map<String, String> before) {
        return TestReport.testReport(ProveFixtures.repository(), file(FILE), head, before, PomXml.pomXml()).unwrap();
    }

    private static Map<String, String> classIn(String module, String name, String annotation) {
        return Map.of(module + "/src/test/java/" + name + ".java", annotation + "class " + name + METHOD);
    }

    @Test
    void skips_byTheBuildFiles_forThePluginThatRunsTheClass() {
        assertThat(report(classIn("lib", "BigTest", "@Tag(\"Slow\")\n"), Map.of()).notRun().get("lib"))
            .containsExactly("BigTest: skipped by tag Slow (nightly.yml)");
        assertThat(report(classIn("lib", "BigIT", "@Tag(\"Slow\")\n"), Map.of()).classes().get("lib")).containsExactly("BigIT");
        assertThat(report(classIn("lib", "BigIT", "@Tag(\"quarantine\")\n"), Map.of()).notRun().get("lib"))
            .containsExactly("BigIT: skipped by tag quarantine (no text in prove.json)");
    }

    @Test
    void counts_aTaggedClass_whereTheBuildDoesNotExcludeTheTag() {
        var files = ProveFixtures.repository();
        files.put("pom.xml", files.get("pom.xml").replace(ProveFixtures.TESTS, ""));
        var found = TestReport.testReport(files, file(FILE), classIn("lib", "BigTest", "@Tag(\"Slow\")\n"), Map.of(), PomXml.pomXml())
                              .unwrap();

        assertThat(found.classes().get("lib")).containsExactly("BigTest");
    }

    @Test
    void skips_byTheOwnTagsOfTheModule() {
        assertThat(report(classIn("e2e", "BigIT", "@Tag(\"Heavy\")\n"), Map.of()).notRun().get("e2e"))
            .containsExactly("BigIT: skipped by tag Heavy (heavy.yml)");
    }

    @Test
    void names_aClassThatIsGone() {
        assertThat(report(Map.of(), classIn("lib", "OldTest", "")).gone().get("lib"))
            .containsExactly("OldTest: deleted or renamed");
    }

    @Test
    void refuses_ownTags_whereThePluginDoesNotReadTheProperty() {
        var files = ProveFixtures.repository();
        files.put("pom.xml", files.get("pom.xml").replace("${failsafe.excludedGroups}", "quarantine"));
        var given = input(file(FILE), "e2e/src/E.java");
        var deaf = PlanInput.planInput(given.scope(), files, given.file(), given.testClasses(), given.shardLists(), given.seconds());

        assertThat(refusal(deaf)).contains("modules.e2e.skippedTags").contains("failsafe");
    }

    @Test
    void addsOwnTags_toEveryTagOfTheBuildFile() {
        var files = ProveFixtures.repository();
        files.put("pom.xml", files.get("pom.xml").replace("<surefire.excludedGroups>Slow<", "<surefire.excludedGroups>Slow,Flaky<"));
        var reactor = Reactor.load(files, PomXml.pomXml()).unwrap();

        assertThat(Arguments.skipping(reactor, file(FILE), "e2e").unwrap()).contains("-Dsurefire.excludedGroups=Slow,Flaky,Heavy");
    }

    @Test
    void listsAsUnused_aTextNoModuleNeeds() {
        var planned = plan(input(file("{\"skippedTags\": {\"Slow\": \"a\", \"Nobody\": \"b\"}}"), "lib/src/L.java"));

        assertThat(planned.unusedEntries()).containsExactly("skippedTags.Nobody");
    }

    @Test
    void leaves_noTestOfALeftModule_inAJobThatRunsTests() {
        var planned = plan(input(file("{\"modules\": {\"lib\": {\"leaveToCI\": \"r\"}}}"), "lib/src/L.java"));

        assertThat(planned.jobs())
            .filteredOn(job -> job.modules().contains("lib"))
            .allSatisfy(job -> assertThat(job.arguments()).contains("test-compile").doesNotContain("verify"));
        assertThat(planned.leftToCi().keySet()).containsExactly("lib");
        assertThat(planned.jobs()).extracting(job -> job.modules().contains("app")).contains(true);
    }

    @Test
    void excludesNothing_byAValueThatDoesNotResolve_andSaysSo() {
        var files = ProveFixtures.repository();
        files.put("pom.xml", files.get("pom.xml").replace("<surefire.excludedGroups>Slow<", "<surefire.excludedGroups>${nowhere}<"));
        var found = TestReport.testReport(files, file(FILE), classIn("lib", "BigTest", "@Tag(\"Slow\")\n"), Map.of(), PomXml.pomXml())
                              .unwrap();

        assertThat(found.classes().get("lib")).containsExactly("BigTest");
        assertThat(found.notRun().get("lib")).containsExactly("excludedGroups ${surefire.excludedGroups} does not resolve: nothing is excluded");
    }

    @Test
    void gives_everyClass_toFailsafe_whereSurefireIsSkipped() {
        var files = ProveFixtures.repository();
        files.put("lib/pom.xml",
                  ScopeTest.child("lib",
                                  "root",
                                  "<build><plugins><plugin><artifactId>maven-surefire-plugin</artifactId><configuration><skip>true</skip>"
                                  + "</configuration></plugin></plugins></build>"));
        var found = TestReport.testReport(files, file(FILE), classIn("lib", "BigTest", "@Tag(\"quarantine\")\n"), Map.of(), PomXml.pomXml())
                              .unwrap();

        assertThat(found.classes().get("lib")).isNull();
    }
}
