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

/// The settings of a test plugin that change which classes run: those read name what they leave out, any other is said.
class SelectionSettingsTest {
    private static final String METHOD = " {\n    @Test\n    void t() {}\n}\n";

    private static Map<String, String> classes(String... names) {
        return Stream.of(names)
                     .collect(java.util.stream.Collectors.toMap(name -> "lib/src/test/java/p/" + name + ".java",
                                                                name -> "class " + name + METHOD));
    }

    private static String plugin(String name, String inside) {
        return "<plugin><artifactId>maven-" + name + "-plugin</artifactId>" + inside + "</plugin>";
    }

    private static String config(String name, String inside) {
        return plugin(name, "<configuration>" + inside + "</configuration>");
    }

    private static String build(String... plugins) {
        return "<build><plugins>" + String.join("", plugins) + "</plugins></build>";
    }

    private static String properties(String inside) {
        return "<properties>" + inside + "</properties>";
    }

    private static TestReport report(String lib, String arguments, String... names) {
        var files = ProveFixtures.repository();
        files.put("lib/pom.xml", ScopeTest.child("lib", "root", lib));

        return TestReport.testReport(files,
                                     file("{\"arguments\": [" + arguments + "]}"),
                                     classes(names),
                                     Map.of(),
                                     PomXml.pomXml())
                         .unwrap();
    }

    static Stream<Arguments> leftOut() {
        return Stream.of(Arguments.of("skip", build(config("surefire", "<skip>true</skip>")), "", "ATest", "BIT", "surefire <skip>true</skip>"),
                         Arguments.of("skipTests",
                                      build(config("surefire", "<skipTests>true</skipTests>")),
                                      "",
                                      "ATest",
                                      "BIT",
                                      "surefire <skipTests>true</skipTests>"),
                         Arguments.of("skipITs",
                                      build(config("failsafe", "<skipITs>true</skipITs>")),
                                      "",
                                      "BIT",
                                      "ATest",
                                      "failsafe <skipITs>true</skipITs>"),
                         Arguments.of("skipTests by a property of the pom",
                                      properties("<x>true</x>") + build(config("surefire", "<skipTests>${x}</skipTests>")),
                                      "",
                                      "ATest",
                                      "BIT",
                                      "surefire <skipTests>true</skipTests>"),
                         Arguments.of("skipTests by an argument over the pom",
                                      properties("<x>false</x>") + build(config("surefire", "<skipTests>${x}</skipTests>")),
                                      "\"-Dx=true\"",
                                      "ATest",
                                      "BIT",
                                      "surefire <skipTests>true</skipTests>"),
                         Arguments.of("skipTests as a property",
                                      properties("<maven.test.skip>true</maven.test.skip>"),
                                      "",
                                      "ATest",
                                      "",
                                      "surefire maven.test.skip=true"),
                         Arguments.of("skipTests by a profile the arguments name",
                                      "<profiles><profile><id>q</id>" + properties("<x>true</x>") + "</profile></profiles>"
                                      + properties("<x>false</x>") + build(config("surefire", "<skipTests>${x}</skipTests>")),
                                      "\"-Pq\"",
                                      "ATest",
                                      "BIT",
                                      "surefire <skipTests>true</skipTests>"),
                         Arguments.of("excludes",
                                      build(config("surefire", "<excludes><exclude>**/ATest.java</exclude></excludes>")),
                                      "",
                                      "ATest",
                                      "CTest",
                                      "surefire <excludes> **/ATest.java"),
                         Arguments.of("excludes appended to the parent's",
                                      build(config("surefire",
                                                   "<excludes combine.children=\"append\"><exclude>**/CTest.java</exclude></excludes>")),
                                      "",
                                      "CTest",
                                      "ATest",
                                      "surefire <excludes> **/CTest.java"),
                         Arguments.of("includes",
                                      build(config("surefire", "<includes><include>**/C*.java</include></includes>")),
                                      "",
                                      "ATest",
                                      "CTest",
                                      "surefire <includes>"),
                         Arguments.of("failsafe excludes in its one execution",
                                      build(plugin("failsafe",
                                                   "<executions><execution><configuration><excludes><exclude>**/BIT.java</exclude>"
                                                   + "</excludes></configuration></execution></executions>")),
                                      "",
                                      "BIT",
                                      "DIT",
                                      "failsafe <excludes> **/BIT.java"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("leftOut")
    void names_theClassASettingLeavesOut(String name, String lib, String arguments, String left, String kept, String setting) {
        var names = Stream.of(left, kept).filter(found -> !found.isEmpty()).toArray(String[]::new);
        var found = report(lib, arguments, names);

        assertThat(found.notRun().get("lib")).containsExactly(left + ": left out by " + setting);
        assertThat(found.classes().getOrDefault("lib", List.of())).containsExactlyElementsOf(kept.isEmpty() ? List.of() : List.of(kept));
    }

    static Stream<Arguments> unreached() {
        var goal = "{\"modules\": {\"lib\": {\"ownJob\": true, \"goal\": \"test\"}}}";

        return Stream.of(Arguments.of("goal test", goal, ProveFixtures.TESTS, "failsafe: goal test does not reach it"),
                         Arguments.of("no failsafe",
                                      "{}",
                                      ProveFixtures.TESTS.replace(ProveFixtures.plugin("failsafe"), ""),
                                      "failsafe: not declared"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unreached")
    void leaves_anIntegrationTestTheBuildNeverReaches(String name, String prove, String root, String why) {
        var files = ProveFixtures.repository();
        files.put("pom.xml", files.get("pom.xml").replace(ProveFixtures.TESTS, root));
        var found = TestReport.testReport(files, file(prove), classes("ATest", "BIT"), Map.of(), PomXml.pomXml())
                              .unwrap();

        assertThat(found.notRun().get("lib")).containsExactly("BIT: left out by " + why);
        assertThat(found.classes().get("lib")).containsExactly("ATest");
    }

    @Test
    void matches_aPatternFromTheFirstSourceRoot() {
        var files = ProveFixtures.repository();
        files.put("lib/pom.xml",
                  ScopeTest.child("lib", "root", build(config("surefire", "<excludes><exclude>p/**/*.java</exclude></excludes>"))));
        var found = TestReport.testReport(files,
                                          file("{}"),
                                          Map.of("lib/src/test/java/p/src/test/java/ATest.java", "class ATest" + METHOD),
                                          Map.of(),
                                          PomXml.pomXml())
                              .unwrap();

        assertThat(found.classes().get("lib")).isNull();
    }

    static Stream<Arguments> runs() {
        return Stream.of(Arguments.of("surefire excludes what failsafe runs by its name",
                                      build(config("surefire", "<excludes><exclude>**/*IT.java</exclude></excludes>")),
                                      "",
                                      "BIT"),
                         Arguments.of("surefire excludes what failsafe includes",
                                      build(config("surefire", "<excludes><exclude>**/ATest.java</exclude></excludes>"),
                                            config("failsafe", "<includes><include>**/ATest.java</include></includes>")),
                                      "",
                                      "ATest"),
                         Arguments.of("an argument over the pom's skip",
                                      properties("<x>true</x>") + build(config("surefire", "<skipTests>${x}</skipTests>")),
                                      "\"-Dx=false\"",
                                      "ATest"),
                         Arguments.of("empty values",
                                      build(config("surefire", "<skipTests></skipTests><excludes/><groups>${x}</groups>")),
                                      "",
                                      "ATest"),
                         Arguments.of("a property no pom sets",
                                      build(config("surefire", "<skipTests>${nowhere}</skipTests>")),
                                      "",
                                      "ATest"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("runs")
    void counts_aClassThatStillRuns_andSaysNothing(String name, String lib, String arguments, String kept) {
        var found = report(lib, arguments, kept);

        assertThat(found.classes().get("lib")).containsExactly(kept);
        assertThat(found.notRun()).doesNotContainKey("lib");
        assertThat(found.unread()).doesNotContainKey("lib");
    }

    static Stream<Arguments> notUnderstood() {
        var execution = "<executions><execution><id>default-test</id><configuration>%s</configuration></execution></executions>";

        return Stream.of(Arguments.of("groups", build(config("surefire", "<groups>Heavy</groups>")), "surefire <groups> Heavy"),
                         Arguments.of("tag expression",
                                      properties("<surefire.excludedGroups>Slow | Heavy</surefire.excludedGroups>"),
                                      "surefire <excludedGroups> Slow | Heavy"),
                         Arguments.of("pattern",
                                      build(config("surefire", "<excludes><exclude>*CloudIT</exclude></excludes>")),
                                      "surefire <excludes> *CloudIT"),
                         Arguments.of("regex",
                                      build(config("surefire", "<includes><include>%regex[.*A.*]</include></includes>")),
                                      "surefire <includes> %regex[.*A.*]"),
                         Arguments.of("execution that differs",
                                      build(plugin("surefire",
                                                   "<configuration><excludedGroups>Slow</excludedGroups></configuration>"
                                                   + execution.formatted("<excludedGroups>Heavy</excludedGroups>"))),
                                      "surefire <excludedGroups> differs between executions"),
                         Arguments.of("user property",
                                      properties("<excludedGroups>Heavy</excludedGroups>"),
                                      "property excludedGroups"),
                         Arguments.of("profile",
                                      "<profiles><profile><id>fray</id><activation><jdk>25</jdk></activation>" + build(config("surefire", "<groups>FrayTest</groups>"))
                                      + "</profile></profiles>",
                                      "surefire <groups> in profile fray (not known whether the command activates it)"),
                         Arguments.of("test", build(config("surefire", "<test>ATest</test>")), "surefire <test> ATest"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("notUnderstood")
    void says_whatItDoesNotUnderstand(String name, String lib, String setting) {
        var found = report(lib, "", "ATest");

        assertThat(found.unread().get("lib")).containsExactly(setting);
        assertThat(found.classes().get("lib")).containsExactly("ATest");
    }

    @Test
    void prints_oneLinePerModuleAndSetting() {
        var files = ProveFixtures.repository();
        files.put("lib/pom.xml", ScopeTest.child("lib", "root", build(config("surefire", "<groups>Heavy</groups>"))));
        var head = classes("ATest");
        var given = ProveFixtures.input(ProveFixtures.noFile(), "lib/src/L.java");
        var report = TestReport.testReport(files, ProveFixtures.noFile(), head, Map.of(), PomXml.pomXml()).unwrap();
        var input = PlanInput.planInput(given.scope(), files, given.file(), given.testClasses(), given.shardLists(), given.seconds())
                             .read(report);

        assertThat(ProofText.unread(ProveFixtures.plan(input))).containsExactly(
            "lib: test selection in the pom not understood: surefire <groups> Heavy; only the result shows which classes ran");
    }

    /// Maven puts a profile's settings into its own pom before inheritance, so what a nearer pom writes wins over them.
    @ParameterizedTest(name = "{0}")
    @MethodSource("parentProfile")
    void says_aParentProfileSetting_onlyWhereTheModuleDoesNotWriteItsOwn(String name, String lib, List<String> lines) {
        var files = ProveFixtures.repository();
        var profile = "<profile><id>tags</id><activation><jdk>25</jdk></activation>" + build(config("surefire", "<excludedGroups>Slow</excludedGroups>")) + "</profile>";
        files.put("pom.xml", files.get("pom.xml").replace("<profiles>", "<profiles>" + profile));
        files.put("lib/pom.xml", ScopeTest.child("lib", "root", lib));

        var found = TestReport.testReport(files, file("{}"), classes("ATest"), Map.of(), PomXml.pomXml()).unwrap();

        assertThat(found.unread().getOrDefault("lib", List.of())).containsExactlyElementsOf(lines);
    }

    static Stream<Arguments> parentProfile() {
        return Stream.of(Arguments.of("its own wins", build(config("surefire", "<excludedGroups>Heavy</excludedGroups>")), List.of()),
                         Arguments.of("none of its own", "", List.of()),
                         Arguments.of("appends to the parent's",
                                      build(config("surefire",
                                                   "<excludedGroups combine.children=\"append\">Heavy</excludedGroups>")),
                                      List.of("surefire <excludedGroups> in profile tags (not known whether the command activates it)")));
    }
}
