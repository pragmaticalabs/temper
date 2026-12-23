package org.pragmatica.temper.v2.cli.prove;

import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.cli.prove.adapter.ProveJson;

import static org.assertj.core.api.Assertions.assertThat;

/// `prove.json` as a value (temper#553): each refusal names the field.
class ProveFileTest {
    private static String refusal(String text) {
        return ProveJson.proveJson()
                        .read(Option.some(text))
                        .fold(cause -> cause.message(), value -> "accepted: " + value);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
        unknown field                | {"extra": 1}                                                        | extra: unknown field
        unknown memory field         | {"memoryGiB": {"biggest": 1}}                                       | memoryGiB.biggest: unknown field
        using without a module       | {"memoryGiB": {"using:": 1}}                                        | memoryGiB.using:: unknown field
        unknown module field         | {"modules": {"m": {"shard": 2}}}                                    | modules.m.shard: unknown field
        list that is a string        | {"buildFirst": "tool"}                                              | buildFirst: expected a list
        number in a list             | {"arguments": [1]}                                                  | arguments[0]: expected a text
        tag without a text           | {"skippedTags": {"A": ""}}                                          | skippedTags.A: expected a text
        object that is a list        | {"modules": []}                                                     | modules: expected an object
        size as text                 | {"memoryGiB": {"default": "4"}}                                     | memoryGiB.default: expected a positive whole number
        fractional size              | {"memoryGiB": {"default": 4.5}}                                     | memoryGiB.default: expected a positive whole number
        zero size                    | {"memoryGiB": {"severalModules": 0}}                                | memoryGiB.severalModules: expected a positive whole number
        negative size                | {"modules": {"m": {"memoryGiB": -1}}}                               | modules.m.memoryGiB: expected a positive whole number
        null value                   | {"arguments": null}                                                 | arguments: expected a list
        flag as text                 | {"modules": {"m": {"ownJob": "true"}}}                              | modules.m.ownJob: expected true or false
        one shard                    | {"modules": {"m": {"shards": 1, "splitter": "s"}}}                  | modules.m.shards: expected at least 2
        shards without splitter      | {"modules": {"m": {"shards": 2}}}                                   | modules.m.splitter: required with shards
        splitter without shards      | {"modules": {"m": {"splitter": "s"}}}                               | modules.m.shards: required with splitter
        unknown dependent rule       | {"modules": {"m": {"ifOnlyDependent": "skip"}}}                     | modules.m.ifOnlyDependent: expected "leave to CI"
        unknown install rule         | {"modules": {"m": {"ownJob": true, "installFirst": "some"}}}        | modules.m.installFirst: expected "everything"
        goal of a grouped module     | {"modules": {"m": {"goal": "test"}}}                                | modules.m.goal: needs ownJob or shards
        arguments of a grouped module| {"modules": {"m": {"arguments": []}}}                               | modules.m.arguments: needs ownJob or shards
        install of a grouped module  | {"modules": {"m": {"installFirst": "everything"}}}                  | modules.m.installFirst: needs ownJob or shards
        left classes of a sharded one| {"modules": {"m": {"shards": 2, "splitter": "s.py", "goal": "test", "leaveToCI": "r"}}} | modules.m.leaveToCI: no test of the module runs
        shards running integration   | {"modules": {"m": {"shards": 2, "splitter": "s.py"}}}              | modules.m.goal: must be "test" with shards
        left class without a reason  | {"modules": {"m": {"leaveToCI": ""}}}                               | modules.m.leaveToCI: expected a text
        rule target that is a number | {"otherFiles": {"*": 1}}                                            | otherFiles.*: expected a text
        empty reader list            | {"readBy": {"*": []}}                                               | readBy.*: expected at least one module
        empty scanner list           | {"readersLeftToCI": {"*": []}}                                      | readersLeftToCI.*: expected at least one module
        same field twice             | {"arguments": [], "arguments": []}                                  | "arguments"
        same field twice, nested     | {"modules": {"m": {"ownJob": true, "ownJob": true}}}                | "ownJob"
        text after the value         | {} {}                                                               | not JSON
        seconds of zero              | {"modules": {"m": {"seconds": 0}}}                                  | modules.m.seconds: expected a positive whole number
        seconds as a fraction        | {"modules": {"m": {"seconds": 1.5}}}                                | modules.m.seconds: expected a positive whole number
        seconds as a text            | {"modules": {"m": {"seconds": "9"}}}                                | modules.m.seconds: expected a positive whole number
        document target as a number  | {"documents": {"*.md": 1}}                                          | documents.*.md: expected a list
        document target as a text    | {"documents": {"*.md": "m"}}                                        | documents.*.md: expected a list
        documents everything         | {"documents": {"**": []}}                                           | documents.**: expected a pattern
        documents a directory        | {"documents": {"**/changelog.d/**": []}}                            | documents.**/changelog.d/**: expected a pattern
        documents java               | {"documents": {"*.java": []}}                                       | documents.*.java: expected a pattern
        documents a build file       | {"documents": {"jbct.toml": []}}                                    | documents.jbct.toml: expected a pattern
        documents scripts            | {"documents": {"*.sh": []}}                                         | documents.*.sh: expected a pattern
        documents workflows          | {"documents": {"*.yml": []}}                                        | documents.*.yml: expected a pattern
        documents under src          | {"documents": {"**/src/**/*.md": []}}                               | documents.**/src/**/*.md: expected a pattern
        documents under .temper      | {"documents": {".temper/*.md": []}}                                 | documents..temper/*.md: expected a pattern
        documents under .mvn         | {"documents": {".mvn/*.md": []}}                                    | documents..mvn/*.md: expected a pattern
        left module with own job     | {"modules": {"m": {"ownJob": true, "leaveToCI": "r"}}}              | modules.m.leaveToCI: no test of the module runs
        tags of a grouped module     | {"modules": {"m": {"skippedTags": {"A": "r"}}}}                     | modules.m.skippedTags: needs ownJob
        tags as a list               | {"skippedTags": ["A"]}                                              | skippedTags: expected an object
        classes left one by one      | {"modules": {"m": {"leaveToCI": {"A": "r"}}}}                       | modules.m.leaveToCI: expected a text
        goal that runs no test       | {"modules": {"m": {"ownJob": true, "goal": "compile"}}}             | modules.m.goal: expected "test" or "verify"
        groups as an argument        | {"arguments": ["-DexcludedGroups=A"]}                               | arguments: must not select or skip tests
        groups of another property   | {"arguments": ["-Dfoo.excludedGroups=A"]}                           | arguments: must not select or skip tests
        groups after a lone -D       | {"arguments": ["-D", "groups=A"]}                                   | arguments: must not select or skip tests
        test selection               | {"arguments": ["-Dit.test=A"]}                                      | arguments: must not select or skip tests
        skipped tests                | {"arguments": ["-DskipTests"]}                                      | arguments: must not select or skip tests
        skipped test compile         | {"arguments": ["--define=maven.test.skip=true"]}                    | arguments: must not select or skip tests
        ignored failures             | {"arguments": ["--fail-never"]}                                     | arguments: must not select or skip tests
        ignored failures at the end  | {"modules": {"m": {"ownJob": true, "arguments": ["-fae"]}}}         | modules.m.arguments: must not select or skip tests
        skipped integration tests     | {"arguments": ["-DskipITs"]}                                       | arguments: must not select or skip tests
        integration tests, long form  | {"arguments": ["--define=skipITs=true"]}                           | arguments: must not select or skip tests
        a module's skip property      | {"arguments": ["-D", "postgres-async.skipTests=true"]}             | arguments: must not select or skip tests
        a module's skip of ITs        | {"modules": {"m": {"ownJob": true, "arguments": ["-Dx.skipITs"]}}}  | modules.m.arguments: must not select or skip tests
        skipITs where goal is verify  | {"modules": {"m": {"ownJob": true, "goal": "verify", "arguments": ["-DskipITs"]}}} | modules.m.arguments: must not select or skip tests
        surefire excludes            | {"arguments": ["-Dsurefire.excludes=**/A*"]}                        | arguments: must not select or skip tests
        surefire includes            | {"arguments": ["-Dsurefire.includes=**/A*"]}                        | arguments: must not select or skip tests
        surefire excludes file       | {"arguments": ["-Dsurefire.excludesFile=x"]}                        | arguments: must not select or skip tests
        failsafe includes file       | {"arguments": ["-Dfailsafe.includesFile=x"]}                        | arguments: must not select or skip tests
        failsafe excludes            | {"arguments": ["-Dfailsafe.excludes=**/A*"]}                        | arguments: must not select or skip tests
        failsafe includes            | {"arguments": ["-Dfailsafe.includes=**/A*"]}                        | arguments: must not select or skip tests
        test failures ignored        | {"arguments": ["-Dmaven.test.failure.ignore=true"]}                 | arguments: must not select or skip tests
        failsafe failures ignored    | {"arguments": ["-Dfailsafe.testFailureIgnore"]}                     | arguments: must not select or skip tests
        surefire failures ignored    | {"arguments": ["-Dsurefire.testFailureIgnore=true"]}                | arguments: must not select or skip tests
        not an object                | []                                                                  | prove.json: expected an object
        """)
    void refuses_namingTheField(String name, String text, String expected) {
        assertThat(refusal(text)).startsWith("prove.json").contains(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"arguments\": [\"-DskipITs=false\", \"-Dpostgres-async.skipTests=false\"]}",
                            "{\"arguments\": [\"-DskipTests=false\", \"-Dmaven.test.skip=false\"]}",
                            "{\"arguments\": [\"-Dmaven.test.failure.ignore=false\"]}",
                            "{\"modules\": {\"m\": {\"ownJob\": true, \"goal\": \"test\", \"arguments\": [\"-DskipITs\"]}}}"})
    void reads_aSkipThatIsOffOrNeverReached(String text) {
        assertThat(ProveJson.proveJson().read(Option.some(text)).isSuccess()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  \n"})
    void refuses_anEmptyFile_byName(String text) {
        assertThat(refusal(text)).isEqualTo("prove.json: the file is empty");
    }

    @Test
    void refuses_twoFaults_asOneRefusalWithALineEach() {
        assertThat(refusal("{\"extra\": 1, \"other\": 2}")).isEqualTo("prove.json: extra: unknown field\nprove.json: other: unknown field");
    }

    @Test
    void reads_noFile_asTheEmptyValue() {
        assertThat(ProveJson.proveJson().read(Option.none()).unwrap()).isEqualTo(ProveFile.empty());
        assertThat(ProveJson.proveJson().read(Option.some("{}")).unwrap()).isEqualTo(ProveFile.empty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"*.md", "*.adoc", "docs/**/*.rst", "CHANGELOG.md"})
    void reads_aDocumentPattern_ofADocumentSuffix(String glob) {
        assertThat(ProveFixtures.file("{\"documents\": {\"" + glob + "\": []}}").documents()).extracting(Scope.DocumentRule::glob)
                                                                                         .containsExactly(glob);
    }

    @Test
    void reads_theRulesInFileOrder_andTheTagsOfAModule() {
        var file = ProveFixtures.file(ProveFixtures.FILE);

        assertThat(file.otherFiles()).extracting(ProveFile.Rule::glob).containsExactly("site/**", "*");
        assertThat(file.skippedTags()).containsExactly(Map.entry("Slow", "nightly.yml"));
        assertThat(file.rule("e2e").map(rule -> rule.skippedTags()).or(new TreeMap<>())).containsExactly(Map.entry("Heavy", "heavy.yml"));
        assertThat(file.rule("split").flatMap(ProveFile.ModuleRule::splitter)).isEqualTo(Option.some("bin/split.py"));
    }
}
