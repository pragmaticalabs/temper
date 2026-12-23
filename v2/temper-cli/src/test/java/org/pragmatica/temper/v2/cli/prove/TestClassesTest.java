package org.pragmatica.temper.v2.cli.prove;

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
}
