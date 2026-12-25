package org.pragmatica.temper.v2.temperd.rows;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;

/// A `hosts` row written before `Report.reserving` existed (its `report` JSON has no such key) still decodes, with `reserving`
/// false: a live upgrade never turns an existing row into a corrupt one (C-V277-R2, round 4). The row text is the stored
/// encoding of that time, not built through the record.
class StoredReportBeforeReservingDecodesTest {
    private static final String OLD_REPORT = "{\"h\":1000,\"free\":1000,\"local_alarms\":[],\"revoked_held\":[]}";
    private static final String OLD_REPORT_WITH_TIMES = "{\"h\":1000,\"free\":900,\"local_alarms\":[],\"revoked_held\":[],"
                                                        + "\"released_at\":\"2026-12-01T10:00:00Z\",\"reserved_at\":\"2026-12-01T10:00:05Z\"}";

    @Test
    void aReportStoredWithoutReserving_decodesAsNotReserving() {
        var stored = decode(OLD_REPORT);

        assertThat(stored.host().report().unwrap().reserving()).isFalse();
    }

    @Test
    void aReportStoredWithTimesButWithoutReserving_keepsItsTimesAndIsNotReserving() {
        var report = decode(OLD_REPORT_WITH_TIMES).host().report().unwrap();

        assertThat(report.reserving()).isFalse();
        assertThat(report.free()).isEqualTo(900);
        assertThat(report.reservedAt().isPresent()).isTrue();
    }

    /// The way back (temper#598): the row a newer controller wrote names a ticket this one may not know of. A key that no version knows shows the same for the next one.
    @Test
    void aReportWithKeysOfANewerController_decodes_withWhatIsKnown() {
        var report = decode(OLD_REPORT_WITH_TIMES.replace("}", ",\"hold\":{\"ticket\":\"head00000000\",\"since\":\"2026-12-01T10:00:00Z\"},\"of_a_later_version\":{\"a\":[1]}}")).host()
                                                                                                                                                                          .report()
                                                                                                                                                                          .unwrap();

        assertThat(report.free()).isEqualTo(900);
        assertThat(report.reservedAt().isPresent()).isTrue();
    }

    private static HostRows.Stored decode(String report) {
        return HostRows.Raw.raw("host-a", "ACTIVE", 1000, Option.some(1L), Option.some(Instant.now()), Option.none(), Option.some(report), 3)
                        .parsed()
                        .unwrap();
    }
}
