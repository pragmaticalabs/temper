package org.pragmatica.temper.v2.cli.prove;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.cli.prove.adapter.PomXml;

import static org.assertj.core.api.Assertions.assertThat;

/// A host reports a class by the package it declares. A source in another folder than its package says is named by its package
/// line; by its folder its job could never pass. pragmatica has four such tests in integrations/cluster.
class DeclaredPackageTest {
    private static final String BODY = "class ATest {\n    @Test\n    void t() {}\n}\n";

    private static TestReport report(String surefire, Map<String, String> sources) {
        var files = ProveFixtures.repository();
        files.put("lib/pom.xml",
                  ScopeTest.child("lib",
                                  "root",
                                  "<build><plugins><plugin><artifactId>maven-surefire-plugin</artifactId><configuration>"
                                  + surefire + "</configuration></plugin></plugins></build>"));

        return TestReport.testReport(files, ProveFixtures.noFile(), sources, Map.of(), PomXml.pomXml()).unwrap();
    }

    @Test
    void names_aClass_byItsPackageLine_notByItsFolder() {
        var found = report("", Map.of("lib/src/test/java/a/b/ATest.java", "/*\n * licence\n */package a.c.d;\n\n" + BODY));

        assertThat(found.names().get("lib")).containsExactly("a.c.d.ATest");
        assertThat(found.standing().get("lib")).containsExactly("a.c.d.ATest");
    }

    @Test
    void leavesOut_byWhereTheClassFileIs_notItsSource() {
        var sources = Map.of("lib/src/test/java/a/ATest.java", "package b;\n" + BODY);

        assertThat(report("<excludes><exclude>b/*.java</exclude></excludes>", sources).names()).doesNotContainKey("lib");
        assertThat(report("<excludes><exclude>a/*.java</exclude></excludes>", sources).names().get("lib")).containsExactly("b.ATest");
    }

    @Test
    void takesATag_fromASupertypeOfTheSameDeclaredPackage() {
        var sources = new HashMap<>(Map.of("m/src/test/java/a/Base.java", "package b;\n@Tag(\"Slow\")\nclass Base {}\n",
                                           "m/src/test/java/b/ATest.java",
                                           "package b;\n" + BODY.replace("ATest", "ATest extends Base")));

        assertThat(TestClasses.read(sources, (_, _) -> List.of("Slow"))).extracting(test -> test.tag().or("")).containsExactly("Slow");
    }
}
