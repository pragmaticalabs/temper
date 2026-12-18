package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.window.JobMemory;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;

import static org.assertj.core.api.Assertions.assertThat;

/// #470: the seal writes the job cgroup's end readings into the record, as `mem_peak_bytes` and `mem_anon_end_bytes`, figure by figure; a figure the unit's copies did not give is absent in the record (`null` on the wire), never 0,
/// and a unit that never ran claims none.
class JobMemoryReachesTheRecordTest {
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);

    private static TicketRecord sealed(SealFixture fixture) {
        assertThat(fixture.sealer().seal(fixture.job(false)).isSuccess()).as("the seal").isTrue();
        return BookStores.MAPPER.readString(new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
    }

    @Test
    void theReadings_areInTheRecord_peakAndAnonApart(@TempDir Path root) {
        var record = sealed(SealFixture.of(root, ENDED).memory(JobMemory.jobMemory(Option.some(3_000_000_000L), Option.some(1_200_000_000L))));

        assertThat(record.memPeakBytes()).isEqualTo(Option.some(3_000_000_000L));
        assertThat(record.memAnonEndBytes()).isEqualTo(Option.some(1_200_000_000L));
    }

    @Test
    void aFigureNotRead_isAbsentInTheRecord_andTheOtherStays(@TempDir Path root) {
        var record = sealed(SealFixture.of(root, ENDED).memory(JobMemory.jobMemory(Option.none(), Option.some(7L))));

        assertThat(record.memPeakBytes()).isEqualTo(Option.none());
        assertThat(record.memAnonEndBytes()).isEqualTo(Option.some(7L));
    }

    @Test
    void noReadings_areNoFigures_neverZero(@TempDir Path root) {
        var record = sealed(SealFixture.of(root, ENDED));

        assertThat(record.memPeakBytes()).isEqualTo(Option.none());
        assertThat(record.memAnonEndBytes()).isEqualTo(Option.none());
    }

    @Test
    void aUnitThatNeverRan_claimsNoFigures_whateverTheWindowHolds(@TempDir Path root) {
        var fixture = SealFixture.of(root, UnitShowFixture.failedToStart()).ownGone().memory(JobMemory.jobMemory(Option.some(9L), Option.some(9L)));
        var record = sealed(fixture);

        assertThat(record.memPeakBytes()).isEqualTo(Option.none());
        assertThat(record.memAnonEndBytes()).isEqualTo(Option.none());
    }
}
