package org.pragmatica.temper.v2.protocol;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Option.some;

/// AD5a/VR1 rules 3 and 4: a kill the run's own limit does not explain never reads FAILED. One case per WindowKills value
/// with a passing and a non-passing run, plus `exit=oom` under each window.
class OomWindowVerdictTest {
    private static final Map<WindowKills, String> LOST_TEXT = Map.of(WindowKills.DOCKER_RESTART,
                                                                     "LOST(docker-restart)",
                                                                     WindowKills.HOST_OOM,
                                                                     "LOST(host-oom)",
                                                                     WindowKills.OOMD,
                                                                     "LOST(oomd)",
                                                                     WindowKills.STANDING_OOM,
                                                                     "LOST(standing-oom)",
                                                                     WindowKills.QUEUE_OOM,
                                                                     "LOST(queue-oom)");

    private static String verdictOf(Rec rec) {
        return VerdictRules.verdict(rec.build()).unwrap().text();
    }

    @Test
    void passingRun_isNeverReclassified_underAnyWindow() {
        for (var window : WindowKills.values()) {
            assertThat(verdictOf(Rec.rec().window(window))).as("passing run, window " + window.text()).isEqualTo("PASSED");
        }
    }

    @Test
    void failedTestsRun_readsLostInAnExplainedWindow_elseKeepsItsOwnVerdict() {
        for (var window : WindowKills.values()) {
            var expected = LOST_TEXT.getOrDefault(window, "FAILED(tests)");

            assertThat(verdictOf(Rec.rec().exited(1).testcases(2, 1).window(window))).as("failed tests, window " + window.text())
                                                                                     .isEqualTo(expected);
        }
    }

    @Test
    void nonZeroRcRun_readsLostInAnExplainedWindow_elseFailedRc() {
        for (var window : WindowKills.values()) {
            var expected = LOST_TEXT.getOrDefault(window, "FAILED(rc)");

            assertThat(verdictOf(Rec.rec().exited(1).window(window))).as("rc=1, window " + window.text()).isEqualTo(expected);
        }
    }

    @Test
    void oomExit_underEachWindow() {
        for (var window : WindowKills.values()) {
            var expected = switch (window) {
                case OWN -> "FAILED(oom)";
                case NONE, OTHER -> "LOST(host-oom)";
                default -> LOST_TEXT.get(window);
            };

            assertThat(verdictOf(Rec.rec().exit(Exit.Oom.oom()).rc(some(137)).window(window))).as("oom, window " + window.text())
                                                                                              .isEqualTo(expected);
        }
    }

    @Test
    void oomExit_withOtherOrNoneWindow_readsLostHostOom_neverFailed() {
        assertThat(verdictOf(Rec.rec().exit(Exit.Oom.oom()).window(WindowKills.OTHER))).isEqualTo("LOST(host-oom)");
        assertThat(verdictOf(Rec.rec().exit(Exit.Oom.oom()).window(WindowKills.NONE))).isEqualTo("LOST(host-oom)");
    }

    @Test
    void timeoutExit_underAnExplainedWindow_readsLost_elseFailedTimeout() {
        assertThat(verdictOf(Rec.rec().exit(Exit.Timeout.timeout()).window(WindowKills.NONE))).isEqualTo("FAILED(timeout)");
        assertThat(verdictOf(Rec.rec().exit(Exit.Timeout.timeout()).window(WindowKills.OOMD))).isEqualTo("LOST(oomd)");
    }
}
