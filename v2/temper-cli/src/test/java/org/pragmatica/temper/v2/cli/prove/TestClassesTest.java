package org.pragmatica.temper.v2.cli.prove;

import java.util.stream.Stream;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.ParameterizedTest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Which sources of `src/test/java` are test classes, their inherited methods and tags included.
class TestClassesTest {
    private static final String TEST_METHOD = "    @Test\n    void t() {}\n";

    private static List<String> found(Map<String, String> sources) {
        return TestClasses.byModule(sources, _ -> List.of("Heavy")).getOrDefault("m", List.of()).stream().sorted().toList();
    }

    private static Map<String, String> sources(String... pairs) {
        var found = new HashMap<String, String>();

        for (var index = 0; index < pairs.length; index += 2) {
            found.put("m/src/test/java/p/" + pairs[index] + ".java", pairs[index + 1]);
        }

        return found;
    }

    @Test
    void methodsInheritedThroughTwoLevelsAndAnInterface_makeATestClass() {
        var files = sources("RedisContractTest", "class RedisContractTest extends AbstractRedis {}",
                            "AbstractRedis", "abstract class AbstractRedis extends Middle<String> {}",
                            "Middle", "abstract class Middle<T extends Object> implements Runnable, p.Contract {}",
                            "Contract", "interface Contract {\n    @Test\n    default void t() {}\n}");

        assertThat(found(files)).containsExactly("RedisContractTest");
    }

    @Test
    void aSkippedTagAnywhereInTheChain_skipsTheClass() {
        var files = sources("Fsm2Test", "class Fsm2Test extends Fsm1Test {\n" + TEST_METHOD + "}",
                            "Fsm1Test", "@Tag(\"Heavy\")\nclass Fsm1Test {\n" + TEST_METHOD + "}",
                            "OtherTest", "class OtherTest {\n" + TEST_METHOD + "}");

        assertThat(found(files)).containsExactly("OtherTest");
    }

    @Test
    void aCycleEnds_andAnUnknownSupertypeOrACommentIsNotFollowed() {
        var files = sources("ATest", "class ATest extends B {}",
                            "B", "class B extends ATest {}",
                            "CTest", "class CTest extends Unknown {\n    // extends Base\n    String s = \"extends Base\";\n}",
                            "Base", "class Base {\n" + TEST_METHOD + "}",
                            "DTest", "class DTest extends B implements Base {}");

        assertThat(found(files)).containsExactly("DTest");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("uncertain")
    void counts_aClass_whoseSuperclassIsNotCertainlyTheTaggedOne(String name, String header) {
        var files = sources("ATest", header + " {\n" + TEST_METHOD + "}",
                            "Base", "@Tag(\"Heavy\")\nclass Base {}");

        assertThat(found(files)).containsExactly("ATest");
    }

    static Stream<Arguments> uncertain() {
        return Stream.of(Arguments.of("imported from elsewhere", "import x.y.Base;\nclass ATest extends Base"),
                         Arguments.of("nested in another type", "class ATest extends Outer.Base"),
                         Arguments.of("fully qualified", "class ATest extends x.y.Base"));
    }

    @Test
    void skips_aClass_thatImportsTheTaggedSuperclass() {
        var files = sources("q/Base", "package p.q;\n@Tag(\"Heavy\")\nclass Base {}",
                            "ATest", "package p;\nimport p.q.Base;\nclass ATest extends Base {\n" + TEST_METHOD + "}");

        assertThat(found(files)).isEmpty();
    }

    @Test
    void anAbstractClassOrAnInterface_isNoTestClass() {
        var files = sources("AbstractTest", "public abstract class AbstractTest {\n" + TEST_METHOD + "}",
                            "ContractTest", "interface ContractTest {\n" + TEST_METHOD + "}");

        assertThat(found(files)).isEmpty();
    }

    @Test
    void theOwnModulesSupertype_comesFirst_elseAnyWithATestMethodCounts() {
        var files = new HashMap<>(Map.of("m/src/test/java/XTest.java", "class XTest extends Base {}",
                                         "m/src/test/java/Base.java", "class Base {}",
                                         "a/src/test/java/Base.java", "class Base {}",
                                         "b/src/test/java/Base.java", "class Base {\n" + TEST_METHOD + "}",
                                         "c/src/test/java/YTest.java", "class YTest extends Base {}"));
        var classes = TestClasses.byModule(files, _ -> List.of());

        assertThat(classes.keySet()).containsExactly("c");
    }

    private static List<TestClasses.Found> read(Map<String, String> sources) {
        return TestClasses.read(sources, (_, _) -> List.of("Slow"));
    }

    private static List<String> counted(Map<String, String> sources) {
        return read(sources).stream().filter(TestClasses.Found::counted).map(TestClasses.Found::name).toList();
    }

    /// Text that must not hide a class: each of these is counted.
    @ParameterizedTest(name = "{0}")
    @MethodSource("notTagged")
    void counts_aClass_thatCarriesNoTagItself(String name, Map<String, String> sources) {
        assertThat(counted(sources)).contains("BigTest");
    }

    static Stream<Arguments> notTagged() {
        var method = "{\n    @Test\n    void t() {}\n}\n";
        var path = "m/src/test/java/BigTest.java";

        return Stream.of(Arguments.of("tag on a second top-level class",
                                      Map.of(path, "class BigTest " + method + "@Tag(\"Slow\")\nclass Other {}\n")),
                         Arguments.of("nested helper extending a tagged class",
                                      Map.of(path, "class BigTest {\n    class Helper extends Heavy {}\n    @Test\n    void t() {}\n}\n",
                                             "m/src/test/java/Heavy.java", "@Tag(\"Slow\")\nclass Heavy {}\n")),
                         Arguments.of("supertype name tagged in one of two other modules",
                                      Map.of(path, "class BigTest implements Contract " + method,
                                             "a/src/test/java/Contract.java", "interface Contract {}\n",
                                             "b/src/test/java/Contract.java", "@Tag(\"Slow\")\ninterface Contract {}\n")),
                         Arguments.of("escaped quotes in a text block",
                                      Map.of(path, "class BigTest {\n    String s = \"\"\"\n        \\\"\"\"\n        abstract class BigTest\n"
                                                   + "        \"\"\";\n    @Test\n    void t() {}\n}\n")),
                         Arguments.of("qualified test annotation",
                                      Map.of(path, "class BigTest {\n    @org.junit.jupiter.api.Test\n    void t() {}\n}\n")),
                         Arguments.of("tag at column 1 in a block comment",
                                      Map.of(path, "/*\n@Tag(\"Slow\")\n*/\nclass BigTest " + method)),
                         Arguments.of("tag at column 1 in a text block",
                                      Map.of(path, "class BigTest {\n    String s = \"\"\"\n@Tag(\"Slow\")\n\"\"\";\n    @Test\n    void t() {}\n}\n")));
    }

    @Test
    void skips_aQualifiedOrIndentedClassTag_andNamesIt() {
        var found = read(Map.of("m/src/test/java/BigTest.java",
                                "import x;\n  @org.junit.jupiter.api.Tag(\"Slow\") class BigTest {\n    @Test\n    void t() {}\n}\n"));

        assertThat(found).extracting(test -> test.tag().or("")).containsExactly("Slow");
    }

    @Test
    void reports_everySourceNamedAsATest_thatIsNotCounted() {
        var found = read(Map.of("m/src/test/java/BaseTest.java", "abstract class BaseTest {}\n",
                                "m/src/test/java/EmptyTest.java", "class EmptyTest {}\n"));

        assertThat(found).extracting(test -> test.name() + " " + test.why().map(Enum::name).or(""))
                         .containsExactly("BaseTest ABSTRACT", "EmptyTest NO_METHOD");
    }
}

