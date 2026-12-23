package org.pragmatica.temper.v2.cli.prove;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.cli.prove.adapter.PomXml;

import static org.assertj.core.api.Assertions.assertThat;

/// Tags a profile excludes: they leave no class out where the command cannot activate the profile, and the line says so where it is
/// not known.
class ProfileExclusionTest {
    private static final Map<String, String> HEAVY = Map.of("lib/src/test/java/p/ATest.java",
                                                            "@Tag(\"Heavy\")\nclass ATest {\n    @Test\n    void t() {}\n}\n");

    private static TestReport report(String activation, String... config) {
        var files = ProveFixtures.repository();
        files.put("lib/pom.xml",
                  ScopeTest.child("lib",
                                  "root",
                                  "<profiles><profile><id>fast</id>" + activation + "<build><plugins><plugin>"
                                  + "<artifactId>maven-surefire-plugin</artifactId><configuration>"
                                  + "<excludedGroups>Heavy</excludedGroups></configuration></plugin></plugins></build>"
                                  + "</profile></profiles>"));

        if (config.length > 0) {
            files.put(".mvn/maven.config", String.join("\n", config));
        }

        return TestReport.testReport(files, ProveFixtures.noFile(), HEAVY, Map.of(), PomXml.pomXml()).unwrap();
    }

    @Test
    void counts_aClassExcludedOnlyByAProfileThatCannotBeActive() {
        assertThat(report("").classes().get("lib")).containsExactly("ATest");
    }

    @Test
    void names_theProfile_whoseActivationIsNotKnown() {
        var found = report("<activation><property><name>q</name></property></activation>");

        assertThat(found.classes()).doesNotContainKey("lib");
        assertThat(found.notRun().get("lib"))
            .containsExactly("ATest: skipped by tag Heavy (no text in prove.json) of profile fast, not known whether active");
    }

    @Test
    void saysNothingOfTheProfile_thatTheCommandActivates() {
        assertThat(report("", "-Pfast").notRun().get("lib"))
            .containsExactly("ATest: skipped by tag Heavy (no text in prove.json)");
    }
}
