package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.temper.v2.cli.prove.adapter.PomXml;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.file;

/// A setting that stands only in a profile excuses a silent class only if the job's own command can activate the profile.
class ProfileActivationTest {
    private static final String SOURCE = "class ATest {\n    @Test\n    void t() {}\n}\n";
    private static final String GROUPS = "<build><plugins><plugin><artifactId>maven-surefire-plugin</artifactId><configuration>"
                                         + "<groups>FrayTest</groups></configuration></plugin></plugins></build>";
    private static final String LINE = "surefire <groups> in profile fray";
    private static final String UNKNOWN = " (not known whether the command activates it)";

    private static String fray(String activation, String inside) {
        return "<profiles><profile><id>fray</id>" + activation + inside + "</profile></profiles>";
    }

    private static String activation(String inside) {
        return "<activation>" + inside + "</activation>";
    }

    private static String property(String name, String value) {
        return "<property><name>" + name + "</name>" + (value.isEmpty() ? "" : "<value>" + value + "</value>") + "</property>";
    }

    private static TestReport report(String lib, String arguments, String config) {
        var files = ProveFixtures.repository();
        files.put("lib/pom.xml", ScopeTest.child("lib", "root", lib));
        files.put(".mvn/maven.config", config);

        return TestReport.testReport(files,
                                     file("{\"arguments\": [" + arguments + "]}"),
                                     Map.of("lib/src/test/java/p/ATest.java", SOURCE),
                                     Map.of(),
                                     PomXml.pomXml())
                         .unwrap();
    }

    static Stream<Arguments> kinds() {
        var q = activation(property("q", ""));
        var v = activation(property("q", "1"));

        return Stream.of(Arguments.of("no activation, not named", "", "", "", ""),
                         Arguments.of("named by -P", "", "\"-Pfray\"", "", LINE),
                         Arguments.of("named in a list with +", "", "\"-P\", \"x,+fray\"", "", LINE),
                         Arguments.of("named in .mvn/maven.config", "", "", "-T 1C\n-Pfray\n", LINE),
                         Arguments.of("switched off by -P", activation("<activeByDefault>true</activeByDefault>"),
                                      "\"-P!fray\"", "", ""),
                         Arguments.of("property met by -D", q, "\"-Dq\"", "", LINE),
                         Arguments.of("property met in .mvn/maven.config", v, "", "-Dq=1\n", LINE),
                         Arguments.of("property with another value", v, "\"-Dq=2\"", "", ""),
                         Arguments.of("property the command does not set", q, "", "", LINE + UNKNOWN),
                         Arguments.of("property that must be unset and is set",
                                      activation(property("!q", "")), "\"-Dq\"", "", ""),
                         Arguments.of("activeByDefault",
                                      activation("<activeByDefault>true</activeByDefault>"), "", "", LINE + UNKNOWN),
                         Arguments.of("jdk", activation("<jdk>25</jdk>"), "", "", LINE + UNKNOWN),
                         Arguments.of("os", activation("<os><family>unix</family></os>"), "", "", LINE + UNKNOWN),
                         Arguments.of("file",
                                      activation("<file><exists>src/test</exists></file>"), "", "", LINE + UNKNOWN),
                         Arguments.of("one condition of two contradicted",
                                      activation("<jdk>25</jdk>" + property("q", "1")), "\"-Dq=2\"", "", ""));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void says_theLineOnlyWhereTheCommandCanActivate(String kind, String activation, String arguments, String config,
                                                    String line) {
        var found = report(fray(activation, GROUPS), arguments, config);

        assertThat(found.unread().getOrDefault("lib", List.of()))
            .containsExactlyElementsOf(line.isEmpty() ? List.of() : List.of(line));
    }

    @Test
    void drops_aPropertyLineOfAProfileThatCannotBeActive() {
        var found = report(fray("", "<properties><groups>Fast</groups><skipTests>true</skipTests></properties>"), "", "");

        assertThat(found.unread()).doesNotContainKey("lib");
    }

    @Test
    void marks_aPropertyLineOfAProfileThatMayBeActive() {
        var found = report(fray(activation("<jdk>25</jdk>"),
                                "<properties><groups>Fast</groups><skipTests>true</skipTests></properties>"),
                           "",
                           "");

        assertThat(found.unread().get("lib"))
            .containsExactly("property groups in profile fray" + UNKNOWN,
                             "property skipTests in profile fray" + UNKNOWN);
    }
}
