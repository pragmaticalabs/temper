package org.pragmatica.temper.v2.agent.mutate;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// #457: a JUnit 5 container whose testcases all sit in `@Nested` classes. Surefire reports it as `Tests run: 0` in the outer class;
/// its real `TEST-*.xml` is captured under `src/test/resources/surefire/` so the report reader is pinned to what surefire writes.
class NestedSurefireShapeTest {
    @Nested
    class First {
        @Test
        void passes() {
            assertThat(1 + 1).isEqualTo(2);
        }
    }

    @Nested
    class Second {
        @Test
        void passesToo() {
            assertThat("a").isEqualTo("a");
        }
    }
}
