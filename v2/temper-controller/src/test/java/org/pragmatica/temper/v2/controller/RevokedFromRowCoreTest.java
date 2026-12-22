package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// Row 2 "Every reported id is stated, from its row" (S3.md). Breaking input: a held id whose row is `SEALED` is stated in
/// `revoked[]`, with the row state as the audit column and in `revokedHeld` (alarm `revoked-held`); so is a held id whose row is
/// `INGESTED`, `WAITING`, or `RUNNING` on another epoch or host. The Terra IT `RevokedFromRowTest` is a later lane's.
class RevokedFromRowCoreTest {
    private final Ticket sealed = Ticket.ticket(Fixtures.submission("t00000000001", 0, 1, 0, 3600),
                                                1,
                                                Sealed.sealed(Verdict.Cancelled.cancelled(), at(5)));

    private Statement stated(Ticket row, long epoch) {
        return Statement.stated(host("h1"), epoch, List.of(), List.of(row.id()), List.of(row), List.of());
    }

    @Test
    void aHeldIdWithASealedRow_isRevoked_withTheRowStateAsAudit() {
        var statement = stated(sealed, 1);

        assertThat(statement.revoked()).containsExactly(id("t00000000001"));
        assertThat(statement.running()).isEmpty();
        assertThat(statement.audit()).containsExactly(Statement.Revocation.revocation(id("t00000000001"), "SEALED(CANCELLED)"));
        assertThat(statement.revokedHeld()).containsExactly(id("t00000000001"));
    }

    @Test
    void aHeldIdWithAnIngestedRow_isRevoked() {
        var ingested = running("t00000000001", "h1", 1).uploaded(host("h1"), 1, "hash", Fixtures.sealedPassed(), at(9)).unwrap().ticket();

        assertThat(stated(ingested, 1).audit()).containsExactly(Statement.Revocation.revocation(id("t00000000001"), "INGESTED"));
    }

    @Test
    void aHeldIdWithAWaitingRow_isRevoked() {
        assertThat(stated(waiting("t00000000001", 0, 1), 1).audit()).containsExactly(Statement.Revocation.revocation(id("t00000000001"), "WAITING"));
    }

    @Test
    void aHeldIdRunningOnAnotherEpoch_isRevoked() {
        assertThat(stated(running("t00000000001", "h1", 1), 2).revoked()).containsExactly(id("t00000000001"));
    }

    @Test
    void aHeldIdRunningOnAnotherHost_isRevoked() {
        assertThat(stated(running("t00000000001", "h2", 1), 1).revoked()).containsExactly(id("t00000000001"));
    }

    @Test
    void aHeldIdRunningOnTheCallersEpoch_isStatedRunning_notRevoked() {
        var statement = stated(running("t00000000001", "h1", 1), 1);

        assertThat(statement.running()).containsExactly(id("t00000000001"));
        assertThat(statement.revoked()).isEmpty();
        assertThat(statement.revokedHeld()).isEmpty();
    }

    @Test
    void anAcceptedIdWithASealedRow_isRevoked_butNotRevokedHeld() {
        var statement = Statement.stated(host("h1"), 1, List.of(id("t00000000001")), List.of(), List.of(sealed), List.of());

        assertThat(statement.revoked()).containsExactly(id("t00000000001"));
        assertThat(statement.revokedHeld()).isEmpty();
    }
}
