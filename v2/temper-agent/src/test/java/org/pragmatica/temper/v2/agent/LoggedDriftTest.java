package org.pragmatica.temper.v2.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.LoggedDrift;
import org.pragmatica.temper.v2.agent.drift.DriftReading;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// #314's minimal slice (R-DRIFT-1): a failed drift read stays a failure (fail-closed: `H=0`) and its cause reaches the journal.
class LoggedDriftTest {
    @Test
    void aFailedReadStaysAFailureAndItsCauseIsJournaledOnOneLine() {
        var journal = new ArrayList<String>();
        var read = LoggedDrift.loggedDrift(() -> Causes.cause("Composite:\n  Cannot read min_free_kbytes: the last line is cut short").<DriftReading> result(),
                                           journal::add)
                              .read();

        assertThat(read.isFailure()).isTrue();
        assertThat(journal).containsExactly("temper-agent drift read failed: Composite:   Cannot read min_free_kbytes: the last line is cut short");
    }

    @Test
    void aCleanReadJournalsNothingAndIsPassedThrough() {
        var journal = new ArrayList<String>();
        var reading = DriftReading.driftReading(List.of(), List.of());
        var read = LoggedDrift.loggedDrift(() -> Result.success(reading), journal::add).read();

        DriftReading found = read.fold(_ -> null, value -> value);

        assertThat(found).isEqualTo(reading);
        assertThat(journal).isEmpty();
    }

    /// Breaking input: cloudbb-18, 2026-12-24: `partition-drift` in one poll, clean in the next, and nothing on the host said what had differed.
    @Test
    void eachDifferenceIsJournaledOnceWhenItAppears_andTheEndOnce() {
        var journal = new ArrayList<String>();
        var read = new AtomicReference<>(List.<String> of());
        var drift = LoggedDrift.loggedDrift(() -> Result.success(DriftReading.driftReading(read.get(), List.of())), journal::add);

        for (var differences : List.of(List.<String> of(), List.of("a is 1\nnot 2"), List.of("a is 1\nnot 2"), List.of("a is 1\nnot 2", "b is 3, not 4"), List.<String> of(), List.<String> of())) {
            read.set(differences);
            assertThat(drift.read().isSuccess()).isTrue();
        }

        assertThat(journal).containsExactly("temper-agent drift: a is 1 not 2",
                                            "temper-agent drift: a is 1 not 2",
                                            "temper-agent drift: b is 3, not 4",
                                            "temper-agent drift: none any more");
    }

    @Test
    void aReadThatKeepsFailingIsJournaledWhenTheCauseChanges_andItsEndOnce() {
        var journal = new ArrayList<String>();
        var read = new AtomicReference<>(Result.success(DriftReading.driftReading(List.of(), List.of())));
        var drift = LoggedDrift.loggedDrift(read::get, journal::add);
        Result<DriftReading> first = Causes.cause("unreadable a").result();
        Result<DriftReading> second = Causes.cause("unreadable b").result();

        for (var next : List.of(first, first, second, second, read.get(), read.get(), first)) {
            read.set(next);
            drift.read();
        }

        assertThat(journal).containsExactly("temper-agent drift read failed: unreadable a",
                                            "temper-agent drift read failed: unreadable b",
                                            "temper-agent drift: none any more",
                                            "temper-agent drift read failed: unreadable a");
    }

    @Test
    void theSameDifferencesInAnotherOrderAreNotJournaledAgain() {
        var journal = new ArrayList<String>();
        var read = new AtomicReference<>(List.of("a", "b"));
        var drift = LoggedDrift.loggedDrift(() -> Result.success(DriftReading.driftReading(read.get(), List.of())), journal::add);

        drift.read();
        read.set(List.of("b", "a"));
        drift.read();

        assertThat(journal).containsExactly("temper-agent drift: a", "temper-agent drift: b");
    }
}
