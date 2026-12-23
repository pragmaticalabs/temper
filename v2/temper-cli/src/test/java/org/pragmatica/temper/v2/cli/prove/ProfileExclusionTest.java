package org.pragmatica.temper.v2.cli.prove;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.cli.prove.adapter.PomXml;

import static org.assertj.core.api.Assertions.assertThat;

/// Tags a profile excludes leave no class out where the command cannot activate the profile.
class ProfileExclusionTest {
    @Test
    void counts_aClassExcludedOnlyByAProfileThatCannotBeActive() {
        var files = ProveFixtures.repository();
        files.put("lib/pom.xml",
                  ScopeTest.child("lib",
                                  "root",
                                  "<profiles><profile><id>fast</id><build><plugins><plugin>"
                                  + "<artifactId>maven-surefire-plugin</artifactId><configuration>"
                                  + "<excludedGroups>Heavy</excludedGroups></configuration></plugin></plugins></build>"
                                  + "</profile></profiles>"));
        var sources = Map.of("lib/src/test/java/p/ATest.java", "@Tag(\"Heavy\")\nclass ATest {\n    @Test\n    void t() {}\n}\n");
        var found = TestReport.testReport(files, ProveFixtures.noFile(), sources, Map.of(), PomXml.pomXml()).unwrap();

        assertThat(found.classes().get("lib")).containsExactly("ATest");
    }
}
