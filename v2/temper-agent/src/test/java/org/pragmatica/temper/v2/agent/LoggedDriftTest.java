package org.pragmatica.temper.v2.agent;

import java.util.ArrayList;
import java.util.List;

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
    void aReadThatWorksJournalsNothingAndIsPassedThrough() {
        var journal = new ArrayList<String>();
        var reading = DriftReading.driftReading(List.of("temper-docker root is not /var/lib/temper-docker"), List.of());
        var read = LoggedDrift.loggedDrift(() -> Result.success(reading), journal::add).read();

        DriftReading found = read.fold(_ -> null, value -> value);

        assertThat(found).isEqualTo(reading);
        assertThat(journal).isEmpty();
    }
}
