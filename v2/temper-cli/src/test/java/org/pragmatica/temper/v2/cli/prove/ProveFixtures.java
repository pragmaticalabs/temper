package org.pragmatica.temper.v2.cli.prove;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.cli.prove.adapter.PomXml;
import org.pragmatica.temper.v2.cli.prove.adapter.ProveJson;

/// A small invented repository for the plan of `temper prove`: `tool` builds first, `app` and `split` depend on `lib`, `top` on `app`
/// (indirectly on `lib`), the profile `extra` adds `e2e`, and `checks` is the module other files are tested by.
final class ProveFixtures {
    static final String FILE = """
        {"buildFirst": ["tool"],
         "arguments": ["-Dx=1"],
         "skippedTags": {"Slow": "nightly.yml"},
         "memoryGiB": {"default": 4, "severalModules": 6, "manyModules": 16, "using:lib": 8},
         "modules": {
           "split": {"shards": 2, "splitter": "bin/split.py", "goal": "test", "arguments": [], "memoryGiB": 5,
                     "ifOnlyDependent": "leave to CI"},
           "e2e": {"ownJob": true, "installFirst": "everything", "arguments": ["-De=1"], "skippedTags": {"Heavy": "heavy.yml"}}},
         "otherFiles": {"site/**": "app", "*": "checks"},
         "readBy": {"*.md": "checks", "site/data/**": "e2e"}}
        """;

    /// Both test plugins take their exclusions from their own property; `Slow` is excluded from unit tests.
    static final String TESTS = "<properties><surefire.excludedGroups>Slow</surefire.excludedGroups>"
                                + "<failsafe.excludedGroups>quarantine</failsafe.excludedGroups></properties><build><plugins>"
                                + plugin("surefire") + plugin("failsafe") + "</plugins></build>";

    private ProveFixtures() {}

    static String plugin(String name) {
        return "<plugin><artifactId>maven-" + name + "-plugin</artifactId><configuration><excludedGroups>${" + name
               + ".excludedGroups}</excludedGroups></configuration></plugin>";
    }

    static Map<String, String> repository() {
        var files = new HashMap<String, String>();
        files.put("pom.xml",
                  ScopeTest.pom("root",
                                TESTS + ScopeTest.modules("tool", "lib", "app", "top", "split", "checks")
                                + "<profiles><profile><id>extra</id>" + ScopeTest.modules("e2e") + "</profile></profiles>"));
        files.put("tool/pom.xml", ScopeTest.child("tool", "root", ""));
        files.put("lib/pom.xml", ScopeTest.child("lib", "root", ""));
        files.put("app/pom.xml", ScopeTest.child("app", "root", ScopeTest.deps("lib")));
        files.put("top/pom.xml", ScopeTest.child("top", "root", ScopeTest.deps("app")));
        files.put("split/pom.xml", ScopeTest.child("split", "root", ScopeTest.deps("lib")));
        files.put("checks/pom.xml", ScopeTest.child("checks", "root", ""));
        files.put("e2e/pom.xml", ScopeTest.child("e2e", "root", ScopeTest.deps("app")));
        return files;
    }

    static Map<String, List<String>> classes() {
        return new HashMap<>(Map.of("lib", List.of("LibTest"),
                                    "app", List.of("AppTest"),
                                    "top", List.of("TopTest"),
                                    "split", List.of("ATest", "BTest", "CTest"),
                                    "checks", List.of("CheckTest"),
                                    "e2e", List.of("ViewIT", "BlueIT")));
    }

    static Map<String, List<List<String>>> lists() {
        return new HashMap<>(Map.of("split", List.of(List.of("BTest", "ATest"), List.of("CTest"))));
    }

    static ProveFile file(String text) {
        return ProveJson.proveJson().read(Option.some(text)).unwrap();
    }

    static ProveFile noFile() {
        return ProveJson.proveJson().read(Option.none()).unwrap();
    }

    static PlanInput input(ProveFile file,
                           Map<String, List<String>> classes,
                           Map<String, List<List<String>>> lists,
                           Map<String, Double> seconds,
                           String... changed) {
        var files = repository();
        var scope = Scope.scope(ScopeInput.scopeInput(files, files, List.of(changed)), file.documents(), PomXml.pomXml()).unwrap();

        return PlanInput.planInput(scope, files, file, classes, lists, seconds);
    }

    static PlanInput input(ProveFile file, String... changed) {
        return input(file, classes(), lists(), Map.of(), changed);
    }

    static Plan plan(PlanInput input) {
        return BuildChecks.accepted(input.head(), Plan.plan(input, PomXml.pomXml()).unwrap());
    }

    static String refusal(PlanInput input) {
        return Plan.plan(input, PomXml.pomXml()).fold(cause -> cause.message(), plan -> "planned: " + plan);
    }
}
