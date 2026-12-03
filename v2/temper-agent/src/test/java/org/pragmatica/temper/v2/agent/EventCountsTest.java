package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.Grammar;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.agent.window.EventCounts;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;


/// `memory.events` read by name: `oom` and `oom_kill`, any other key ignored, a missing key a failure (never zero).
class EventCountsTest {
    private static Result<EventCounts> eventCounts(String text) {
        return HostText.table(Grammar.MEMORY_EVENTS, text).flatMap(EventCounts::eventCounts);
    }

    @Test
    void oomAndOomKillAreReadByNameAmongOtherKeys() {
        var text = "low 0\nhigh 0\nmax 4\noom 3\noom_kill 2\noom_group_kill 0\n";

        assertThat(eventCounts(text).unwrap()).isEqualTo(EventCounts.eventCounts(2, 3));
    }

    @Test
    void aMissingKeyIsAFailure() {
        assertThat(eventCounts("oom 3\n").isFailure()).isTrue();
        assertThat(eventCounts("oom_kill 3\n").isFailure()).isTrue();
    }

    @Test
    void aLineThatIsNotAKeyAndANumberIsAFailure() {
        assertThat(eventCounts("oom x\noom_kill 1\n").isFailure()).isTrue();
        assertThat(eventCounts("oom 1 2\noom_kill 1\n").isFailure()).isTrue();
    }

    @Test
    void aTextCutShortIsUnreadableAndNamesTheFile() {
        var cut = eventCounts("oom 3\noom_kill 2");

        assertThat(cut.isFailure()).isTrue();
        assertThat(DeniedHost.message(cut)).startsWith("Cannot read memory.events");
    }

    @Test
    void plusAddsBothCounters() {
        assertThat(EventCounts.eventCounts(1, 2).plus(EventCounts.eventCounts(3, 4))).isEqualTo(EventCounts.eventCounts(4,
                                                                                                                        6));
    }

    /// Each events file is read against its own grammar: a file cut short names the file it is, not its sibling.
    @ParameterizedTest
    @CsvSource({"CGROUP_MEMORY_EVENTS,memory.events", "CGROUP_MEMORY_EVENTS_LOCAL,memory.events.local"})
    void eachEventsFileIsReadAgainstItsOwnGrammar(HostPath entry, String file, @TempDir Path root) {
        var files = FakeHost.under(root).file(entry.in(Cgroups.QUEUE).unwrap(),
                                              "oom 3\noom_kill 2").files();

        assertThat(DeniedHost.message(EventCounts.eventCounts(files, entry, Cgroups.QUEUE))).startsWith("Cannot read " + file
                                                                                                       + ": ");
    }
}
