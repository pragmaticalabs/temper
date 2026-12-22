package org.pragmatica.temper.v2.cli.prove;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.cli.prove.adapter.PomXml;

import static org.assertj.core.api.Assertions.assertThat;

/// The pure scope rules of `temper prove` (temper#553) on small invented poms. `lib` is depended on by `app` (directly) and through
/// `app` by `top` (indirectly); `alone` is the control that is never selected by a change to `lib`. Every computed scope also checks
/// that each changed path is accounted for exactly once.
class ScopeTest {
    static String coordinates(String artifact) {
        return "<groupId>g</groupId><artifactId>" + artifact + "</artifactId>";
    }

    static String dep(String artifact) {
        return "<dependency>" + coordinates(artifact) + "</dependency>";
    }

    static String pom(String artifact, String body) {
        return "<project xmlns=\"http://maven.apache.org/POM/4.0.0\">" + coordinates(artifact) + body + "</project>";
    }

    static String child(String artifact, String parent, String body) {
        return pom(artifact, "<parent>" + coordinates(parent) + "</parent>" + body);
    }

    static String deps(String... artifacts) {
        return "<dependencies>" + String.join("", Stream.of(artifacts).map(ScopeTest::dep).toList()) + "</dependencies>";
    }

    static String modules(String... entries) {
        return "<modules>" + String.join("", Stream.of(entries).map(e -> "<module>" + e + "</module>").toList()) + "</modules>";
    }

    static Map<String, String> repository() {
        var files = new HashMap<String, String>();
        files.put("pom.xml", pom("root", modules("lib", "app", "top", "alone")));
        files.put("lib/pom.xml", child("lib", "root", ""));
        files.put("app/pom.xml", child("app", "root", deps("lib")));
        files.put("top/pom.xml", child("top", "root", deps("app")));
        files.put("alone/pom.xml", child("alone", "root", ""));
        return files;
    }

    static Scope scopeOf(Map<String, String> before, Map<String, String> after, String... changed) {
        var scope = Scope.scope(ScopeInput.scopeInput(before, after, List.of(changed)), PomXml.pomXml()).unwrap();

        assertThat(scope.fates().keySet()).as("every changed path is accounted for").containsExactlyInAnyOrder(changed);
        scope.fates().forEach((path, fate) -> assertAccounted(scope, path, fate));
        return scope;
    }

    private static void assertAccounted(Scope scope, String path, Fate fate) {
        assertThat(scope.otherFiles().contains(path)).as(path + " listed as other").isEqualTo(fate instanceof Fate.Other);
        if (fate instanceof Fate.Selects selects) {
            assertThat(selects.modules()).as(path).isNotEmpty();
            assertThat(scope.changed()).as(path).containsAll(selects.modules());
        }
        if (fate instanceof Fate.Everything) {
            assertThat(scope.everything().isPresent()).as(path).isTrue();
        }
    }

    static Scope touching(Map<String, String> files, String... changed) {
        return scopeOf(files, files, changed);
    }

    static String refusal(Map<String, String> before, Map<String, String> after, String... changed) {
        return Scope.scope(ScopeInput.scopeInput(before, after, List.of(changed)), PomXml.pomXml()).fold(cause -> cause.message(), scope -> "not refused: " + scope);
    }

    static Map<String, String> with(Map<String, String> files, String path, String text) {
        var copy = new HashMap<>(files);
        copy.put(path, text);
        return copy;
    }

    @Test
    void changedFile_selectsItsModuleAndDirectDependentsOnly() {
        var scope = touching(repository(), "lib/src/main/java/A.java");

        assertThat(scope.changed()).containsExactly("lib");
        assertThat(scope.dependents()).containsExactly("app");
        assertThat(scope.everything()).isEqualTo(Option.none());
    }

    @Test
    void changedRootPom_selectsEveryModule() {
        var before = repository();
        var scope = scopeOf(before, with(before, "pom.xml", pom("root", modules("lib", "app", "top", "alone") + "<name>x</name>")), "pom.xml");

        assertThat(scope.changed()).containsExactly("", "alone", "app", "lib", "top");
        assertThat(scope.everything().isPresent()).isTrue();
    }

    @Test
    void anythingUnderDotMvn_selectsEveryModule() {
        var scope = touching(repository(), ".mvn/maven.config");

        assertThat(scope.changed()).containsExactly("", "alone", "app", "lib", "top");
        assertThat(scope.fates().get(".mvn/maven.config")).isEqualTo(Fate.Everything.everything());
    }

    @Test
    void changedParentPom_selectsChildrenAndGrandchildren() {
        var before = with(with(with(repository(), "pom.xml", pom("root", modules("mid", "alone"))),
                               "mid/pom.xml", child("mid", "root", modules("kid"))),
                          "mid/kid/pom.xml", child("kid", "mid", modules("grandkid")));
        before = with(before, "mid/kid/grandkid/pom.xml", child("grandkid", "kid", ""));
        var after = with(before, "mid/pom.xml", child("mid", "root", modules("kid") + "<name>x</name>"));

        var scope = scopeOf(before, after, "mid/pom.xml");

        assertThat(scope.changed()).containsExactly("mid", "mid/kid", "mid/kid/grandkid");
    }

    static Stream<Arguments> dependencyPlaces() {
        var lib = coordinates("lib");

        return Stream.of(
            Arguments.of("dependency", deps("lib")),
            Arguments.of("test scope", "<dependencies><dependency>" + lib + "<scope>test</scope></dependency></dependencies>"),
            Arguments.of("provided scope", "<dependencies><dependency>" + lib + "<scope>provided</scope></dependency></dependencies>"),
            Arguments.of("profile dependency", "<profiles><profile><id>p</id>" + deps("lib") + "</profile></profiles>"),
            Arguments.of("build plugin", "<build><plugins><plugin>" + lib + "</plugin></plugins></build>"),
            Arguments.of("plugin dependency", "<build><plugins><plugin><artifactId>other</artifactId>" + deps("lib") + "</plugin></plugins></build>"),
            Arguments.of("profile plugin", "<profiles><profile><id>p</id><build><plugins><plugin>" + lib + "</plugin></plugins></build></profile></profiles>"),
            Arguments.of("annotation processor path", "<build><plugins><plugin><artifactId>maven-compiler-plugin</artifactId><configuration>"
                         + "<annotationProcessorPaths><path>" + lib + "</path></annotationProcessorPaths></configuration></plugin></plugins></build>"),
            Arguments.of("processor path in an execution", "<build><plugins><plugin><artifactId>maven-compiler-plugin</artifactId><executions><execution><configuration>"
                         + "<annotationProcessorPaths><annotationProcessorPath>" + lib + "</annotationProcessorPath></annotationProcessorPaths></configuration></execution></executions></plugin></plugins></build>"),
            Arguments.of("managed compiler processor path", "<build><pluginManagement><plugins><plugin><artifactId>maven-compiler-plugin</artifactId><configuration>"
                         + "<annotationProcessorPaths><path>" + lib + "</path></annotationProcessorPaths></configuration></plugin></plugins></pluginManagement></build>"),
            Arguments.of("imported BOM", "<dependencyManagement><dependencies><dependency>" + lib + "<type>pom</type><scope>import</scope></dependency></dependencies></dependencyManagement>"),
            Arguments.of("unresolved groupId property", "<dependencies><dependency><groupId>${some.group}</groupId><artifactId>lib</artifactId></dependency></dependencies>"),
            Arguments.of("unresolved artifactId property", "<dependencies><dependency><groupId>g</groupId><artifactId>${some.artifact}</artifactId></dependency></dependencies>"),
            Arguments.of("project.groupId", "<dependencies><dependency><groupId>${project.groupId}</groupId><artifactId>lib</artifactId></dependency></dependencies>"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("dependencyPlaces")
    void everyDependencyPlace_makesADirectDependent(String place, String body) {
        var files = with(repository(), "alone/pom.xml", child("alone", "root", body));

        assertThat(touching(files, "lib/src/A.java").dependents()).contains("alone");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("dependencyPlaces")
    void everyDependencyPlace_isPassedDownByAParent(String place, String body) {
        var files = with(with(repository(), "pom.xml", pom("root", modules("lib", "app", "top", "alone", "par"))),
                         "par/pom.xml", child("par", "root", body));
        files = with(files, "alone/pom.xml", child("alone", "par", ""));

        assertThat(touching(files, "lib/src/A.java").dependents()).contains("alone", "par");
    }

    @Test
    void managedEntriesAlone_areNotDependencies() {
        var files = with(repository(), "alone/pom.xml", child("alone", "root",
            "<dependencyManagement>" + deps("lib") + "</dependencyManagement>"
            + "<build><pluginManagement><plugins><plugin>" + coordinates("lib") + "</plugin></plugins></pluginManagement></build>"));

        assertThat(touching(files, "lib/src/A.java").dependents()).containsExactly("app");
    }

    @Test
    void anotherGroupsSameArtifactId_isNotADependency() {
        var files = with(repository(), "alone/pom.xml", child("alone", "root",
            "<dependencies><dependency><groupId>elsewhere</groupId><artifactId>lib</artifactId></dependency></dependencies>"));

        assertThat(touching(files, "lib/src/A.java").dependents()).containsExactly("app");
    }

    @Test
    void changedBom_selectsItsImporters() {
        var importing = "<dependencyManagement><dependencies><dependency>" + coordinates("lib") + "<type>pom</type><scope>import</scope></dependency></dependencies></dependencyManagement>";
        var before = with(repository(), "alone/pom.xml", child("alone", "root", importing));
        var after = with(before, "lib/pom.xml", child("lib", "root", "<dependencyManagement/>"));

        var scope = scopeOf(before, after, "lib/pom.xml");

        assertThat(scope.changed()).containsExactly("lib");
        assertThat(scope.dependents()).containsExactly("alone", "app");
    }

    @Test
    void commentLayoutAndModuleListChanges_selectNothing() {
        var before = repository();
        var after = with(before, "lib/pom.xml", "<?xml version=\"1.0\"?>\n<!-- note -->\n" + child("lib", "root", "").replace("><", ">\n  <"));
        after = with(after, "pom.xml", pom("root", modules("alone", "top", "app", "lib")));

        var scope = scopeOf(before, after, "lib/pom.xml", "pom.xml");

        assertThat(scope.changed()).isEmpty();
        assertThat(scope.dependents()).isEmpty();
        assertThat(scope.fates().values()).containsOnly(Fate.NoEffect.noEffect());
    }

    @Test
    void unownedAndAggregatorLooseFiles_areListed() {
        var scope = touching(repository(), "README.md", "docs/x.txt");

        assertThat(scope.otherFiles()).containsExactly("README.md", "docs/x.txt");
        assertThat(scope.changed()).isEmpty();
    }

    @Test
    void aLooseFileOfAPlainModule_belongsToIt_andItsSourcesToAnAggregator() {
        var files = with(with(repository(), "pom.xml", pom("root", modules("lib", "app", "top", "alone", "agg"))),
                         "agg/pom.xml", child("agg", "root", modules("kid")));
        files = with(files, "agg/kid/pom.xml", child("kid", "agg", ""));

        var scope = touching(files, "lib/notes.txt", "agg/notes.txt", "agg/src/A.java");

        assertThat(scope.changed()).containsExactly("agg", "lib");
        assertThat(scope.otherFiles()).containsExactly("agg/notes.txt");
    }

    @Test
    void modulesOfProfiles_pomFileEntries_andParentDirectories_areInTheReactor() {
        var files = with(repository(), "pom.xml", pom("root", modules("lib/pom.xml", "app")
            + "<profiles><profile><id>p</id>" + modules("extra") + "</profile></profiles>"));
        files = with(files, "extra/pom.xml", child("extra", "root", modules("../top", "../alone/custom.xml")));
        files = with(files, "alone/custom.xml", child("alone", "root", deps("extra")));

        var scope = touching(files, "extra/src/A.java", "top/src/B.java", "lib/src/C.java");

        assertThat(scope.changed()).containsExactly("extra", "lib", "top");
        assertThat(scope.dependents()).containsExactly("alone", "app");
    }

    @Test
    void aParentPomOutsideTheModuleList_selectsItsDescendants() {
        var before = with(repository(), "build/pom.xml", child("base", "root", ""));
        before = with(before, "lib/pom.xml", pom("lib", "<parent>" + coordinates("base") + "<relativePath>../build/pom.xml</relativePath></parent>"));
        var after = with(before, "build/pom.xml", child("base", "root", "<name>x</name>"));

        assertThat(scopeOf(before, after, "build/pom.xml").changed()).containsExactly("lib");
    }

    @Test
    void aRemovedModule_stillSelectsWhoeverDeclaresIt() {
        var before = repository();
        var after = new HashMap<>(with(before, "pom.xml", pom("root", modules("app", "top", "alone"))));
        after.remove("lib/pom.xml");

        var scope = scopeOf(before, after, "pom.xml", "lib/pom.xml");

        assertThat(scope.dependents()).containsExactly("app");
    }

    /// Its files are old, but no build of the branch point ever built or tested it.
    @Test
    void aModuleNewlyListed_isSelected_withWhoeverDeclaresIt() {
        var after = repository();
        var before = with(after, "pom.xml", pom("root", modules("app", "top", "alone")));

        var scope = scopeOf(before, after, "pom.xml");

        assertThat(scope.changed()).containsExactly("lib");
        assertThat(scope.dependents()).containsExactly("app");
        assertThat(scope.everything().isPresent()).isFalse();
    }

    @Test
    void aRemovedParentPom_stillSelectsItsFormerChildren() {
        var after = repository();
        after = with(after, "lib/pom.xml", pom("lib", "<parent>" + coordinates("base") + "<relativePath>../build/pom.xml</relativePath></parent>"));
        var before = with(after, "build/pom.xml", pom("base", ""));

        var scope = scopeOf(before, after, "build/pom.xml");

        assertThat(scope.changed()).containsExactly("lib");
        assertThat(scope.dependents()).containsExactly("app");
    }

    @Test
    void brokenPom_refusesNamingTheFile() {
        var files = with(repository(), "app/pom.xml", "<project><artifactId>app</project>");

        assertThat(refusal(files, files, "lib/src/A.java")).contains("app/pom.xml");
    }

    @Test
    void doctype_isRefused() {
        var files = with(repository(), "app/pom.xml", "<!DOCTYPE project [<!ENTITY x SYSTEM \"file:///etc/hosts\">]>" + child("app", "root", "<name>&x;</name>"));

        assertThat(refusal(files, files, "lib/src/A.java")).contains("app/pom.xml").contains("DOCTYPE");
    }

    @Test
    void missingModuleDirectory_refusesNamingTheFile() {
        var files = with(repository(), "pom.xml", pom("root", modules("lib", "ghost")));

        assertThat(refusal(files, files, "lib/src/A.java")).contains("ghost/pom.xml");
    }

    @Test
    void unrelatedModule_isNotSelected() {
        var scope = touching(repository(), "lib/src/A.java");

        assertThat(new ArrayList<>(scope.changed())).doesNotContain("alone");
        assertThat(scope.dependents()).doesNotContain("alone");
    }
}
