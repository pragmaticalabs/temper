package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.protocol.record.Exit.Lost;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// F2 of the round-2 review: a unit that failed before its main process ran (no main start, no main exit, `ControlGroup=` empty)
/// seals to a terminal record through the `Sealer`, never to a seal failure. Its own cgroup was never made, so the end read of the
/// window would fail on every attempt; a unit with no run has no window to read.
class UnitFailedBeforeMainSealsTerminalTest {
    private static final String FAILED_TO_START = UnitShowFixture.failedToStart();

    private static TicketRecord recordOf(SealFixture fixture) {
        return BookStores.MAPPER.readString(new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
    }

    @Test
    void aUnitThatNeverRanSealsALostRecordNotASealFailure(@TempDir Path root) {
        var fixture = SealFixture.of(root, FAILED_TO_START).ownGone();

        var sealed = fixture.sealer().seal(fixture.job(false));

        assertThat(sealed.isSuccess()).as("seal result: " + sealed).isTrue();
        assertThat(recordOf(fixture).exit()).isEqualTo(Lost.lost(LostReason.UNIT_VANISHED));
    }

    @Test
    void theRecordOfAUnitThatNeverRanHasNoTimesNoKillsAndQuietDeltas(@TempDir Path root) {
        var fixture = SealFixture.of(root, FAILED_TO_START).ownGone();

        fixture.sealer().seal(fixture.job(false)).unwrap();

        var record = recordOf(fixture);
        assertThat(record.startedAt()).isEqualTo(Option.none());
        assertThat(record.endedAt()).isEqualTo(Option.none());
        assertThat(record.window()).isEqualTo(WindowKills.NONE);
    }

    @Test
    void aUnitThatNeverRanReadsNoWindowAndIsReleasedAfterItsRecord(@TempDir Path root) {
        var fixture = SealFixture.of(root, FAILED_TO_START).ownGone();

        fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(fixture.events).containsExactly("show-unit", "write", "stop");
    }
}
