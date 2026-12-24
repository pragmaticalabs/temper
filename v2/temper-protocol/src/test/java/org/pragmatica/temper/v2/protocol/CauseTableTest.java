package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;

/// VR9: the ordered cause table, first match wins; one case per row and one per adjacent pair that can both match.
class CauseTableTest {
    private static final long LOW = CauseTable.DISK_LOW_BYTES - 1;
    private static final long OK = CauseTable.DISK_LOW_BYTES;

    private static TicketCause cause(Verdict verdict, long diskFreeEnd) {
        return CauseTable.cause(Rec.rec().disk(diskFreeEnd).build(), verdict);
    }

    private static TicketCause cause(Verdict verdict) {
        return CauseTable.cause(Rec.rec().build(), verdict);
    }

    @Test
    void row1_hostSilent_isHostSilent_evenOnALowDisk() {
        assertThat(cause(Verdict.Running.running("agent-unreachable"))).isEqualTo(TicketCause.HOST_SILENT);
        assertThat(cause(Verdict.Overdue.overdue())).isEqualTo(TicketCause.HOST_SILENT);
        assertThat(cause(Verdict.Running.running("agent-unreachable"), LOW)).isEqualTo(TicketCause.HOST_SILENT);
    }

    @Test
    void row2_neverRan() {
        assertThat(cause(Verdict.Refused.refused(RefusalReason.RAW_SELECTOR))).isEqualTo(TicketCause.REFUSED);
        assertThat(cause(Verdict.Cancelled.cancelled())).isEqualTo(TicketCause.CANCELLED);
        assertThat(cause(Verdict.Expired.expired())).isEqualTo(TicketCause.EXPIRED);
    }

    /// `LOST(host-oom)` is `oom`, not `product` (and not `disk`, whatever the disk says).
    @Test
    void row3_oomFamily_isOom() {
        for (var reason : new LostReason[]{LostReason.HOST_OOM, LostReason.OOMD, LostReason.STANDING_OOM, LostReason.QUEUE_OOM}) {
            assertThat(cause(Verdict.Lost.lost(reason))).as(reason.text()).isEqualTo(TicketCause.OOM);
            assertThat(cause(Verdict.Lost.lost(reason), LOW)).as(reason.text() + " low disk").isEqualTo(TicketCause.OOM);
        }
    }

    @Test
    void row4_dockerRestart() {
        assertThat(cause(Verdict.Lost.lost(LostReason.DOCKER_RESTART))).isEqualTo(TicketCause.DOCKER_RESTART);
    }

    @Test
    void row5_orphaned() {
        for (var reason : new LostReason[]{LostReason.UNIT_VANISHED, LostReason.AGENT_UNKNOWN, LostReason.HOST_RETIRED, LostReason.START_FAILED, LostReason.FINDINGS_ABSENT, LostReason.HOST_UNSEALED}) {
            assertThat(cause(Verdict.Lost.lost(reason))).as(reason.text()).isEqualTo(TicketCause.ORPHANED);
        }
    }

    /// C-378: a ticket whose archive failed twice is `archive-failed`, never `orphaned` (the name that hid #378).
    @Test
    void row5_archiveFailed_isNamedAndNotOrphaned() {
        assertThat(cause(Verdict.Lost.lost(LostReason.ARCHIVE_FAILED))).isEqualTo(TicketCause.ARCHIVE_FAILED).isNotEqualTo(TicketCause.ORPHANED);
        assertThat(cause(Verdict.Lost.lost(LostReason.ARCHIVE_FAILED), LOW)).as("low disk").isEqualTo(TicketCause.ARCHIVE_FAILED);
    }

    /// A stop without `cancel_requested` is `killed`.
    @Test
    void row6_signal_isKilled() {
        assertThat(cause(Verdict.Lost.lost(LostReason.SIGNAL))).isEqualTo(TicketCause.KILLED);
    }

    @Test
    void row7_ownLimits_beforeDisk() {
        assertThat(cause(Verdict.Failed.failed(FailureKind.TIMEOUT))).isEqualTo(TicketCause.TIMEOUT);
        assertThat(cause(Verdict.Failed.failed(FailureKind.OOM))).isEqualTo(TicketCause.OOM_OWN);
        assertThat(cause(Verdict.Failed.failed(FailureKind.TIMEOUT), LOW)).isEqualTo(TicketCause.TIMEOUT);
        assertThat(cause(Verdict.Failed.failed(FailureKind.OOM), LOW)).isEqualTo(TicketCause.OOM_OWN);
    }

    /// FAILED(rc) with `disk_free_end` below `disk_low` is `disk`.
    @Test
    void row8_redOnALowDisk_isDisk() {
        assertThat(cause(Verdict.Failed.failed(FailureKind.RC), 0)).isEqualTo(TicketCause.DISK);
        assertThat(cause(Verdict.Failed.failed(FailureKind.RC), LOW)).isEqualTo(TicketCause.DISK);
        assertThat(cause(Verdict.Failed.failed(FailureKind.TESTS), LOW)).isEqualTo(TicketCause.DISK);
        assertThat(cause(Verdict.Failed.failed(FailureKind.MISSING_CLASSES), LOW)).isEqualTo(TicketCause.DISK);
        assertThat(cause(Verdict.Empty.empty(), LOW)).isEqualTo(TicketCause.DISK);
    }

    @Test
    void row11_aRedRunSealedWithTheCauseBootstrap_isBootstrap_notProduct() {
        var sealed = Rec.rec().cause("bootstrap").build();

        assertThat(CauseTable.cause(sealed, Verdict.Failed.failed(FailureKind.RC))).isEqualTo(TicketCause.BOOTSTRAP);
        assertThat(CauseTable.cause(Rec.rec().cause("repo-local-in-config").build(), Verdict.Failed.failed(FailureKind.RC))).isEqualTo(TicketCause.PRODUCT);
        assertThat(CauseTable.cause(sealed, Verdict.Passed.passed())).as("a pass has no cause").isEqualTo(TicketCause.NONE);
        assertThat(CauseTable.cause(Rec.rec().cause("bootstrap").disk(LOW).build(), Verdict.Failed.failed(FailureKind.RC))).as("a low disk reads first").isEqualTo(TicketCause.DISK);
    }

    @Test
    void row9_sameVerdictsOtherwise_isProduct() {
        assertThat(cause(Verdict.Failed.failed(FailureKind.RC), OK)).isEqualTo(TicketCause.PRODUCT);
        assertThat(cause(Verdict.Failed.failed(FailureKind.RC))).isEqualTo(TicketCause.PRODUCT);
        assertThat(cause(Verdict.Failed.failed(FailureKind.TESTS), OK)).isEqualTo(TicketCause.PRODUCT);
        assertThat(cause(Verdict.Failed.failed(FailureKind.MISSING_CLASSES))).isEqualTo(TicketCause.PRODUCT);
        assertThat(cause(Verdict.Empty.empty())).isEqualTo(TicketCause.PRODUCT);
    }

    @Test
    void row10_passed_hasNoCause_evenOnALowDisk() {
        assertThat(cause(Verdict.Passed.passed())).isEqualTo(TicketCause.NONE);
        assertThat(cause(Verdict.Passed.passed(), LOW)).isEqualTo(TicketCause.NONE);
    }

    @Test
    void rowLabels_keepTheirCitedNumbers_andBootstrapDepsUnresolvedAndDockerAreRows11To13UndecidedIs14DepsTransferIs15AndNoOutputIs16BeforeProduct() {
        assertThat(CauseTable.ROWS.stream().map(CauseTable.Row::number).toList()).containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 11, 12, 13, 14, 15, 16, 9, 10);
    }

    /// #414: the docker rows' place in the table cannot change a verdict: for every lost reason at most one row matches, so the order of rows 5 and 13 does not decide anything.
    @Test
    void everyLostReason_isMatchedByAtMostOneRow() {
        for (var reason : LostReason.values()) {
            var verdict = Verdict.Lost.lost(reason);
            var matching = CauseTable.ROWS.stream().filter(row -> row.match().apply(Rec.rec().build(), verdict).isPresent()).count();

            assertThat(matching).as(reason.text()).isLessThanOrEqualTo(1);
        }
    }

    @Test
    void diskLow_is512MiB_andAnUnknownDiskIsNotLow() {
        assertThat(CauseTable.DISK_LOW_BYTES).isEqualTo(512L * 1024 * 1024);
        TicketRecord noDisk = Rec.rec().build();

        assertThat(CauseTable.cause(noDisk, Verdict.Failed.failed(FailureKind.RC))).isEqualTo(TicketCause.PRODUCT);
    }

    @Test
    void bootstrapMatchesTheLeadingReason_notTheWholeText() {
        var red = Verdict.Failed.failed(FailureKind.RC);

        assertThat(CauseTable.cause(Rec.rec().cause("bootstrap").build(), red)).isEqualTo(TicketCause.BOOTSTRAP);
        assertThat(CauseTable.cause(Rec.rec().cause("bootstrap; window unreadable: no copy").build(), red)).isEqualTo(TicketCause.BOOTSTRAP);
        assertThat(CauseTable.cause(Rec.rec().cause("bootstrapped").build(), red)).isEqualTo(TicketCause.PRODUCT);
        assertThat(CauseTable.cause(Rec.rec().cause("rc 8; bootstrap").build(), red)).isEqualTo(TicketCause.PRODUCT);
    }

    @Test
    void row12_aRedSealedWithTheLeadingReasonDepsUnresolved_isDepsUnresolved_notProduct() {
        var sealed = Rec.rec().cause("deps-unresolved; org.example:lib:jar:1.0; artifact unresolved: missing host seed OR the change names an artifact that does not exist").build();

        assertThat(CauseTable.cause(sealed, Verdict.Failed.failed(FailureKind.RC))).as("build rc 6/9").isEqualTo(TicketCause.DEPS_UNRESOLVED);
        assertThat(CauseTable.cause(sealed, Verdict.Failed.failed(FailureKind.CONTROL_RED))).as("mutate rc 16").isEqualTo(TicketCause.DEPS_UNRESOLVED);
        assertThat(CauseTable.cause(sealed, Verdict.Passed.passed())).as("a pass has no cause").isEqualTo(TicketCause.NONE);
        assertThat(CauseTable.cause(Rec.rec().cause("deps-unresolved").disk(LOW).build(), Verdict.Failed.failed(FailureKind.RC))).as("a low disk reads first").isEqualTo(TicketCause.DISK);
        assertThat(CauseTable.cause(Rec.rec().cause("rc 6; deps-unresolved").build(), Verdict.Failed.failed(FailureKind.RC))).as("leading reason only").isEqualTo(TicketCause.PRODUCT);
        assertThat(CauseTable.cause(Rec.rec().cause("deps-unresolved-x").build(), Verdict.Failed.failed(FailureKind.RC))).isEqualTo(TicketCause.PRODUCT);
        assertThat(CauseTable.cause(Rec.rec().cause("Maven exited non-zero; FAILURE modules: a").build(), Verdict.Failed.failed(FailureKind.RC))).as("no resolution line: product").isEqualTo(TicketCause.PRODUCT);
    }

    @Test
    void row15_aRedSealedWithTheLeadingReasonDepsTransfer_isDepsTransfer_notProduct() {
        var sealed = Rec.rec().cause("deps-transfer; org.testcontainers:testcontainers:jar:1.21.4; a download was cut short in transit").build();

        assertThat(CauseTable.cause(sealed, Verdict.Failed.failed(FailureKind.RC))).as("build rc 6/9").isEqualTo(TicketCause.DEPS_TRANSFER);
        assertThat(CauseTable.cause(sealed, Verdict.Failed.failed(FailureKind.CONTROL_RED))).as("mutate rc 16").isEqualTo(TicketCause.DEPS_TRANSFER);
        assertThat(CauseTable.cause(sealed, Verdict.Passed.passed())).as("a pass has no cause").isEqualTo(TicketCause.NONE);
        assertThat(CauseTable.cause(Rec.rec().cause("rc 6; deps-transfer").build(), Verdict.Failed.failed(FailureKind.RC))).as("leading reason only").isEqualTo(TicketCause.PRODUCT);
        assertThat(CauseTable.cause(Rec.rec().cause("deps-unresolved; x").build(), Verdict.Failed.failed(FailureKind.RC))).as("unresolved stays unresolved").isEqualTo(TicketCause.DEPS_UNRESOLVED);
    }
}
