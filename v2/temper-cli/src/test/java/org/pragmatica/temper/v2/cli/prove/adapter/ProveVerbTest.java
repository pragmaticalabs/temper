package org.pragmatica.temper.v2.cli.prove.adapter;

import org.pragmatica.temper.v2.cli.Cli;
import org.pragmatica.temper.v2.cli.Env;
import org.pragmatica.temper.v2.cli.Fallback;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.prove.ProofSources;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper prove <dir> --plan` (temper#553, slice 3b) on invented git repositories: the verb as a person runs it, with no
/// controller. Modules: `app` depends on `lib`; `other` stands alone.
class ProveVerbTest {
    private static final Duration LIMIT = Duration.ofSeconds(5);
    private static final String ROOT = "<project><groupId>g</groupId><artifactId>root</artifactId><version>1</version><modules>"
                                       + "<module>lib</module><module>app</module><module>other</module></modules></project>";
    private static final String SPLITTER = """
            import pathlib, sys
            a = dict(zip(sys.argv[1::2], sys.argv[2::2]))
            n, i = int(a["--shards"]), int(a["--index"])
            here = pathlib.Path(__file__).resolve().parent.parent
            names = sorted(p.stem for p in (here / "lib/src/test/java").rglob("*.java"))
            print(",".join(names[i - 1::n]))
            """;
    private static final String SHARDED = "{\"modules\":{\"lib\":{\"shards\":2,\"splitter\":\"tools/split.py\",\"goal\":\"test\"}}}";

    @TempDir
    Path repo;

    @TempDir
    Path outside;

    private final ProofSources proofs = ProveSources.proveSources(LIMIT);

    // ---- what the branch point says

    @Test
    void aChangeToProveJson_isNotUsed_theBranchPointsFileIs() throws IOException, InterruptedException {
        start("{\"arguments\":[\"-Dfrom=point\"]}");
        branch();
        write(".temper/prove.json", "{\"arguments\":[\"-Dfrom=change\"]}");
        write("lib/src/main/java/L.java", "class L {}");
        commit();

        var text = planned(0);

        assertThat(text).contains("-Dfrom=point").doesNotContain("-Dfrom=change");
    }

    @Test
    void aChangeToTheSplitter_isNotUsed_theBranchPointsSplitterIs() throws IOException, InterruptedException {
        start(SHARDED);
        branch();
        write("tools/split.py", "raise SystemExit('changed splitter')");
        testClass("lib", "ThirdTest");
        commit();

        var text = planned(0);

        assertThat(text).contains("lib shard 1").contains("lib shard 2").contains("ThirdTest");
    }

    @Test
    void aChangeToATimingFile_isNotUsed_theBranchPointsTimingsAre() throws IOException, InterruptedException {
        start("{\"timings\":{\"tools/times.txt\":\"^(?<name>\\\\S+) (?<seconds>\\\\d+)$\"}}",
              "tools/times.txt", "lib 3000\n");
        branch();
        write("tools/times.txt", "lib 6000\n");
        write("lib/src/main/java/L.java", "class L {}");
        commit();

        // lib 3000 s alone: 2 * (8 + 50) = 116 minutes; the change's 6000 would give 216
        assertThat(planned(0)).contains("--deadline 116");
    }

    @Test
    void uncommittedEditsOfTheFileTheSplitterAndTheTimings_changeNothing() throws IOException, InterruptedException {
        start("{\"modules\":{\"lib\":{\"shards\":2,\"splitter\":\"tools/split.py\",\"goal\":\"test\"}},"
              + "\"timings\":{\"tools/times.txt\":\"^(?<name>\\\\S+) (?<seconds>\\\\d+)$\"}}", "tools/times.txt", "lib 3000\n");
        branch();
        write("lib/src/main/java/L.java", "class L {}");
        commit();
        var clean = planned(0);

        write(".temper/prove.json", "not json");
        write("tools/split.py", "raise SystemExit('dirty')");
        write("tools/times.txt", "lib 9000\n");
        testClass("lib", "UncommittedTest");

        assertThat(planned(0)).isEqualTo(clean);
    }

    @Test
    void aBadTimingPattern_isARefusal_andAMissingTimingFileIsListed() throws IOException, InterruptedException {
        start("{\"timings\":{\"tools/none.txt\":\"(?<name>a)(?<seconds>1)\"}}");
        branch();
        write("lib/src/main/java/L.java", "class L {}");
        commit();

        assertThat(planned(0)).contains("tools/none.txt");

        for (var pattern : List.of("(", "(?<name>\\\\S+)", "(?<seconds>\\\\d+)")) {
            restart("{\"timings\":{\"t\":\"" + pattern + "\"}}");
            branch();
            write("lib/src/main/java/L.java", "class L {}");
            commit();

            var answer = run("--plan", "--base", "main");

            assertThat(answer.code()).as(pattern).isEqualTo(2);
            assertThat(answer.err()).contains("timings");
        }
    }

    // ---- the splitter

    @Test
    void aSplitterThatFails_isARefusalWithItsLastLine_andNothingIsLeft() throws IOException, InterruptedException {
        assertThat(splitterRefusal("sys.stderr.write('first line\\nthe reason\\n\\n  \\n'); sys.exit(3)")).contains("the reason")
                                                                                                      .doesNotContain("first line");
    }

    @Test
    void aSplitterThatPrintsAClassPerLine_isARefusalOnOneLine() throws IOException, InterruptedException {
        assertThat(splitterRefusal("print('OneTest\\nTwoTest')").strip()).contains("commas").doesNotContain("\n");
    }

    @Test
    void aSplitterThatHangs_isARefusal_andNothingIsLeft() throws IOException, InterruptedException {
        assertThat(splitterRefusal("import time; time.sleep(600)")).contains("did not end");
    }

    @Test
    void aSplitterThatPrintsNothing_isARefusal_andNothingIsLeft() throws IOException, InterruptedException {
        assertThat(splitterRefusal("pass")).contains("printed no class");
    }

    @Test
    void aSplitterThatDropsAClass_isARefusal_andNothingIsLeft() throws IOException, InterruptedException {
        assertThat(splitterRefusal("print('OneTest')")).contains("missing").contains("TwoTest");
    }

    private String splitterRefusal(String body) throws IOException, InterruptedException {
        var marker = outside.resolve("cwd");

        start(SHARDED, "tools/split.py",
              "import os, sys\nopen(r'" + marker + "', 'w').write(os.getcwd())\n" + body + "\n");
        branch();
        write("lib/src/main/java/L.java", "class L {}");
        commit();

        var answer = run("--plan", "--base", "main");

        assertThat(answer.code()).as(answer.err()).isEqualTo(2);
        assertThat(Path.of(Files.readString(marker)).getParent()).doesNotExist();
        assertThat(answer.err()).doesNotContain("Composite");
        return answer.err();
    }

    @Test
    void twoTestClassesWithOneSimpleName_inAShardedModule_areRefused_whenTheSplitterListsBoth() throws IOException, InterruptedException {
        assertNamesakesRefused(SPLITTER);
    }

    @Test
    void twoTestClassesWithOneSimpleName_inAShardedModule_areRefused_whenTheSplitterListsOne() throws IOException, InterruptedException {
        assertNamesakesRefused(SPLITTER.replace("sorted(p.stem", "sorted({p.stem").replace("rglob(\"*.java\"))", "rglob(\"*.java\")})"));
    }

    private void assertNamesakesRefused(String splitter) throws IOException, InterruptedException {
        start(SHARDED, "tools/split.py", splitter, "lib/src/test/java/more/OneTest.java",
              "class OneTest {\n    @Test\n    void t() {}\n}\n");
        branch();
        write("lib/src/main/java/L.java", "class L {}");
        commit();

        var answer = run("--plan", "--base", "main");

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(2);
        assertThat(answer.err()).contains("lib/src/test/java/OneTest.java").contains("lib/src/test/java/more/OneTest.java");
    }

    // ---- test classes

    @Test
    void aSkippedTagOnTheClass_isNotATestClass_onAMethodItIs() throws IOException, InterruptedException {
        start("{\"skippedTags\":{\"Slow\":\"nightly.yml\"}}");
        write("other/pom.xml", "<project><groupId>g</groupId><artifactId>other</artifactId><version>1</version>"
                               + "<build><plugins><plugin><artifactId>maven-surefire-plugin</artifactId><configuration>"
                               + "<excludedGroups>Slow</excludedGroups></configuration></plugin></plugins></build></project>");
        commit();
        branch();
        write("other/src/test/java/TaggedTest.java", "import x;\n@Tag(\"Slow\")\nclass TaggedTest {\n    @Test\n    void t() {}\n}\n");
        commit();

        var tagged = planned(0);

        assertThat(tagged).contains("TaggedTest: skipped by tag Slow (nightly.yml)").doesNotContain("built, has no tests");

        write("other/src/test/java/MethodTest.java", "class MethodTest {\n    @Tag(\"Slow\")\n    @Test\n    void t() {}\n}\n");
        commit();

        assertThat(planned(0)).doesNotContain("MethodTest:");
    }

    @Test
    void aClassTheBuildFileLeavesOut_andASettingNotUnderstood_arePrinted() throws IOException, InterruptedException {
        start("{}");
        testClass("other", "SlowTest");
        testClass("other", "StayTest");
        write("other/pom.xml", "<project><groupId>g</groupId><artifactId>other</artifactId><version>1</version>"
                               + "<build><plugins><plugin><artifactId>maven-surefire-plugin</artifactId><configuration>"
                               + "<groups>Fast</groups><excludes><exclude>**/SlowTest.java</exclude></excludes>"
                               + "</configuration></plugin></plugins></build></project>");
        commit();
        branch();
        testClass("other", "OneMoreTest");
        commit();

        assertThat(planned(0)).contains("SlowTest: left out by surefire <excludes> **/SlowTest.java")
                              .contains("other: test selection in the pom not understood: surefire <groups> Fast; "
                                        + "only the result shows which classes ran")
                              .doesNotContain("StayTest:");
    }

    @Test
    void aClassCountedAtTheBranchPoint_andNotAtHead_isPrintedWithWhy() throws IOException, InterruptedException {
        start("{}");
        testClass("other", "GoneTest");
        testClass("other", "NowAbstractTest");
        testClass("other", "NowEmptyTest");
        testClass("other", "StayTest");
        commit();
        branch();
        Files.delete(repo.resolve("other/src/test/java/GoneTest.java"));
        write("other/src/test/java/NowAbstractTest.java", "abstract class NowAbstractTest {\n    @Test\n    void t() {}\n}\n");
        write("other/src/test/java/NowEmptyTest.java", "class NowEmptyTest {}\n");
        commit();

        assertThat(planned(0)).contains("GoneTest: deleted or renamed")
                              .contains("NowAbstractTest: counted at the branch point, now abstract class or interface")
                              .contains("NowEmptyTest: counted at the branch point, now no test method recognised")
                              .doesNotContain("StayTest:");
    }

    // ---- documents

    @Test
    void aDocument_isPrintedWithItsReader_andNeitherItsModuleNorItsDependentsRun() throws IOException, InterruptedException {
        start("{\"documents\":{\"*.md\":[\"other\"]}}");
        testClass("other", "OtherTest");
        commit();
        branch();
        write("lib/README.md", "x");
        commit();

        var text = planned(0);

        assertThat(text).contains("document, changes no module: lib/README.md (read by other)").contains("-pl other")
                        .doesNotContain("lib,").doesNotContain("-pl lib");
    }

    @Test
    void aModuleThatOnlyDependsOnTheChange_andIsLeftToCi_isNamedAfterTheHeader() throws IOException, InterruptedException {
        start("{\"modules\":{\"app\":{\"ownJob\":true,\"ifOnlyDependent\":\"leave to CI\"}}}");
        branch();
        write("lib/src/main/java/L.java", "class L {}");
        commit();

        assertThat(planned(0)).contains("left to CI: app (");
    }

    @Test
    void aDocumentNobodyReads_isPrinted_andSelectsNothing() throws IOException, InterruptedException {
        start("{\"documents\":{\"*.md\":[]}}");
        branch();
        write("lib/README.md", "x");
        commit();

        assertThat(planned(20)).contains("document, changes no module: lib/README.md (read by none)").doesNotContain("temper build");
    }

    @Test
    void aScannerLeftToCi_andAnUnreadDocument_arePrinted() throws IOException, InterruptedException {
        start("{\"documents\":{\"*.md\":[\"nope\"]},\"readersLeftToCI\":{\"*.java\":\"other\"}}");
        branch();
        write("lib/README.md", "x");
        write("lib/src/main/java/L.java", "class L {}");
        commit();

        assertThat(planned(0)).contains("left to CI: other (scans sources outside itself; left to CI)")
                              .contains("document, changes no module: lib/README.md (no listed reader is in the reactor)");
    }

    @Test
    void aDocumentAPomNames_selectsThatModule() throws IOException, InterruptedException {
        start("{\"documents\":{\"*.md\":[]}}", "other/pom.xml",
              "<project><groupId>g</groupId><artifactId>other</artifactId><version>1</version><build><resources><resource>"
              + "<directory>../shared</directory></resource></resources></build></project>");
        testClass("other", "OtherTest");
        commit();
        branch();
        write("shared/a.md", "x");
        commit();

        assertThat(planned(0)).contains("-pl other").contains("shared/a.md");
    }

    @Test
    void aChangeToDocuments_isNotUsed_theBranchPointsAre() throws IOException, InterruptedException {
        start("{}");
        branch();
        write(".temper/prove.json", "{\"documents\":{\"*.md\":[]}}");
        write("lib/README.md", "x");
        commit();

        assertThat(planned(0)).contains("temper build").doesNotContain("document,");
    }

    // ---- inherited test methods

    @Test
    void aModuleWhoseOnlyTestsAreInherited_isTested() throws IOException, InterruptedException {
        start("{}");
        branch();
        write("other/src/test/java/AbstractContract.java", "abstract class AbstractContract {\n    @Test\n    void t() {}\n}\n");
        write("other/src/test/java/RedisContractTest.java", "class RedisContractTest extends AbstractContract {}\n");
        commit();

        assertThat(planned(0)).doesNotContain("built, has no tests");
    }

    // ---- leaveToCI

    @Test
    void aModuleLeftToCi_isCompiledAndListedWithTheReason() throws IOException, InterruptedException {
        start("{\"modules\":{\"other\":{\"leaveToCI\":\"needs a database\"}}}");
        branch();
        testClass("other", "OneTest");
        commit();

        var text = planned(20);

        assertThat(text).contains("test-compile").contains("left to CI").contains("needs a database")
                        .doesNotContain("--its");
    }

    // ---- the base moved

    @Test
    void theBaseChangingABuiltModule_isWarnedAbout() throws IOException, InterruptedException {
        assertThat(movedBase("lib/src/main/java/Base.java")).contains("WARN").contains("the base changed: lib");
    }

    @Test
    void theBaseChangingAModuleNoJobBuilds_isNot() throws IOException, InterruptedException {
        assertThat(movedBase("other/src/main/java/Base.java")).doesNotContain("WARN");
    }

    @Test
    void theBaseMovingOnlyADocumentOfABuiltModule_isNot() throws IOException, InterruptedException {
        assertThat(movedBase("lib/NOTES.md", "{\"documents\":{\"*.md\":[]}}")).doesNotContain("WARN");
    }

    @Test
    void theBaseChangingAnUnrelatedFile_isNot() throws IOException, InterruptedException {
        assertThat(movedBase("notes.txt")).doesNotContain("WARN");
    }

    private String movedBase(String path) throws IOException, InterruptedException {
        return movedBase(path, "{}");
    }

    private String movedBase(String path, String proveJson) throws IOException, InterruptedException {
        start(proveJson);
        branch();
        write("app/src/main/java/A.java", "class A {}");
        commit();
        git("switch", "-q", "main");
        write(path, "class Base {}");
        commit();
        git("switch", "-q", "work");

        return planned(0);
    }

    // ---- the verb

    @Test
    void noTestSelected_endsOn20_sayingWhy() throws IOException, InterruptedException {
        start("{}");
        branch();
        write("notes.txt", "x");
        commit();

        assertThat(planned(20)).contains("no test is selected").contains("notes.txt");
    }

    @Test
    void theRootModule_printsAsADot_andTheCommandIsQuotedForAShell() throws IOException, InterruptedException {
        start("{\"arguments\":[\"-Dname=two words\"]}");
        git("config", "remote.origin.url", "git@github.com:acme/tool.git");
        branch();
        write("src/main/java/R.java", "class R {}");
        write("src/test/java/RootTest.java", "class RootTest {\n    @Test\n    void t() {}\n}\n");
        commit();

        var text = planned(0);

        assertThat(text).contains("modules .").contains("'-Dname=two words'").contains("--repo acme/tool")
                        .contains("--base main").contains("--mem 4");
    }

    @Test
    void withoutPlan_itIsRefused_andSoIsAnUnknownRef() throws IOException, InterruptedException {
        start("{}");

        var sending = run("--base", "main");
        var unknown = run("--plan", "--base", "nowhere");

        assertThat(sending.code()).isEqualTo(2);
        assertThat(sending.err()).contains("usage: temper prove");
        assertThat(unknown.code()).isEqualTo(2);
        assertThat(unknown.err()).contains("nowhere");
    }

    // ---- helpers

    private Cli.Answer run(String... flags) {
        var args = new ArrayList<String>(List.of("prove", repo.toString()));

        args.addAll(List.of(flags));

        return Cli.run(args, Refusal.usage("no controller").<Env> result(), Fallback.NONE, proofs);
    }

    /// Runs the plan and checks, for every plan a test makes, that no selected module is left out of the lines after the header,
    /// which names every module by itself.
    private String planned(int code) {
        var answer = run("--plan", "--base", "main");

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(code);

        var proving = proofs.read(repo.toString(), "main", "HEAD").unwrap();
        var words = List.of(afterHeader(answer.out()).split("[\\s,:]+"));

        Stream.of(proving.scope().changed(), proving.scope().dependents())
              .flatMap(List::stream)
              .forEach(module -> assertThat(words).as("selected module " + module + " in\n" + answer.out())
                                                  .contains(module.isEmpty() ? "." : module));

        return answer.out();
    }

    private static String afterHeader(String text) {
        return text.lines()
                   .dropWhile(line -> !line.startsWith("dependents ("))
                   .skip(1)
                   .collect(Collectors.joining("\n"));
    }

    private void start(String proveJson, String... extra) throws IOException, InterruptedException {
        git("init", "-q", "-b", "main");
        write("pom.xml", ROOT);
        write("lib/pom.xml", "<project><groupId>g</groupId><artifactId>lib</artifactId><version>1</version></project>");
        write("app/pom.xml", "<project><groupId>g</groupId><artifactId>app</artifactId><version>1</version><dependencies><dependency>"
                             + "<groupId>g</groupId><artifactId>lib</artifactId><version>1</version></dependency></dependencies></project>");
        write("other/pom.xml", "<project><groupId>g</groupId><artifactId>other</artifactId><version>1</version></project>");
        testClass("lib", "OneTest");
        testClass("lib", "TwoTest");
        testClass("app", "AppTest");
        write(".temper/prove.json", proveJson);
        write("tools/split.py", SPLITTER);

        for (var index = 0; index < extra.length; index += 2) {
            write(extra[index], extra[index + 1]);
        }

        commit();
    }

    private void restart(String proveJson) throws IOException, InterruptedException {
        git("switch", "-q", "main");
        write(".temper/prove.json", proveJson);
        commit();
        git("branch", "-q", "-D", "work");
    }

    private void branch() throws IOException, InterruptedException {
        git("switch", "-q", "-c", "work");
    }

    private void testClass(String module, String name) throws IOException {
        write(module + "/src/test/java/" + name + ".java", "class " + name + " {\n    @Test\n    void t() {}\n}\n");
    }

    private void write(String path, String text) throws IOException {
        var file = repo.resolve(path);

        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private void commit() throws IOException, InterruptedException {
        git("add", "-A");
        git("commit", "-q", "--allow-empty", "-m", "c");
    }

    private void git(String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of("git", "-C", repo.toString(), "-c", "gc.auto=0", "-c", "maintenance.auto=false",
                                                    "-c", "gc.autoDetach=false", "-c", "user.name=t", "-c", "user.email=t@example.invalid",
                                                    "-c", "commit.gpgsign=false"));

        command.addAll(List.of(args));

        var builder = new ProcessBuilder(command).redirectErrorStream(true);

        builder.environment().keySet().removeIf(name -> name.startsWith("GIT_"));

        var process = builder.start();
        var output = new String(process.getInputStream().readAllBytes());

        assertThat(process.waitFor()).as(String.join(" ", command) + ": " + output).isZero();
    }
}
