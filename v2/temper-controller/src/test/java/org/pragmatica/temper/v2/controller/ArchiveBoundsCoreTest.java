package org.pragmatica.temper.v2.controller;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.ControllerError.ArchiveTooLarge;
import org.pragmatica.temper.v2.protocol.record.RecordBound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.failureOf;

/// C-S3-ARCHIVE: the core enforces the archive bounds itself (design 5.1): log tail <= 2 MiB (UTF-8 bytes), the stored record and archive together <= `RecordBound.STORED_LIMIT`.
/// Breaking inputs: a log tail of 2 MiB + 1 and a stored size of the bound + 1; the bounds themselves are admitted.
class ArchiveBoundsCoreTest {
    private static final long MIB = 1L << 20;

    @Test
    void archive_atTheBounds_isAdmitted() {
        var admitted = Archive.archive(RecordBound.STORED_LIMIT, "x".repeat((int) (2 * MIB)), "<testsuite/>").unwrap();

        assertThat(admitted.logTail()).hasSize((int) (2 * MIB));
        assertThat(admitted.reports()).isEqualTo("<testsuite/>");
    }

    @Test
    void archive_logTailOfTwoMiBPlusOne_isRefused() {
        assertThat(failureOf(Archive.archive(3 * MIB, "x".repeat((int) (2 * MIB + 1)), ""))).isInstanceOf(ArchiveTooLarge.class);
    }

    @Test
    void archive_logTailIsCountedInUtf8Bytes() {
        var twoByteChars = "é".repeat((int) MIB + 1);

        assertThat(failureOf(Archive.archive(3 * MIB, twoByteChars, ""))).isInstanceOf(ArchiveTooLarge.class);
    }

    @Test
    void archive_uploadOfSixteenMiBPlusOne_isRefused() {
        assertThat(failureOf(Archive.archive(RecordBound.STORED_LIMIT + 1, "tail", "r"))).isInstanceOf(ArchiveTooLarge.class);
    }
}
