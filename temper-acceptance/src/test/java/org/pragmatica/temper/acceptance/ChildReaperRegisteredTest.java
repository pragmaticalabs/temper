package org.pragmatica.temper.acceptance;

import java.io.IOException;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.pragmatica.temper.testsupport.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;


/// The acceptance module registers `ReapChildrenExtension` (service file + `junit-platform.properties`), as temper-dist does (#178).
/// The first test leaves a child running on purpose; the extension runs after it, so the second finds it gone.
/// Mutation: delete `src/test/resources/META-INF/services/org.junit.jupiter.api.extension.Extension` of this module -> the child
/// lives -> `theChildOfTheTestBefore_isGone` is red. (The child is killed by its recorded pid at the end, so the mutant leaks nothing.)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ChildReaperRegisteredTest {
    private static volatile long left;

    @Test
    @Order(1)
    void leavesAChildRunning() throws IOException {
        var child = HermeticProcess.builder("sleep", "600").start();

        left = child.pid();
        assertThat(child.isAlive()).as("control: the child runs at the end of this test").isTrue();
    }

    @Test
    @Order(2)
    void theChildOfTheTestBefore_isGone() {
        assertThat(left).as("test 1 ran first").isPositive();
        assertThat(ProcessHandle.of(left).filter(ProcessHandle::isAlive)).as("reaped after the test that left it").isEmpty();
    }

    @AfterAll
    static void killByRecordedPid() {
        ProcessHandle.of(left).ifPresent(ProcessHandle::destroyForcibly);
    }
}
