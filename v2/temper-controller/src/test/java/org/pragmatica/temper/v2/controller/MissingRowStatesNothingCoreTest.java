package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// Row 2 (S3.md): absence is never stated as revocation. Breaking input: a held id for which the query returned no row is in
/// neither `running[]` nor `revoked[]` (and not in the audit); an id with a row beside it is stated as usual. A `revoked[]`
/// computed as "held minus running" would list it. The Terra IT `MissingRowStatesNothingTest` is a later lane's.
class MissingRowStatesNothingCoreTest {
    @Test
    void aHeldIdWithNoRow_isInNeitherList() {
        var statement = Statement.stated(host("h1"), 1, List.of(), List.of(id("ghost")), List.of(), List.of());

        assertThat(statement.running()).isEmpty();
        assertThat(statement.revoked()).isEmpty();
        assertThat(statement.audit()).isEmpty();
        assertThat(statement.revokedHeld()).isEmpty();
    }

    @Test
    void anAcceptedIdWithNoRow_isInNeitherList() {
        var statement = Statement.stated(host("h1"), 1, List.of(id("ghost")), List.of(), List.of(), List.of());

        assertThat(statement.running()).isEmpty();
        assertThat(statement.revoked()).isEmpty();
    }

    @Test
    void aMissingRowBesideKnownRows_statesOnlyTheKnownOnes() {
        var mine = running("mine", "h1", 1);
        var gone = waiting("gone", 0, 1);
        var statement = Statement.stated(host("h1"),
                                         1,
                                         List.of(),
                                         List.of(id("mine"), id("ghost"), id("gone")),
                                         List.of(mine, gone),
                                         List.of(mine));

        assertThat(statement.running()).containsExactly(id("mine"));
        assertThat(statement.revoked()).containsExactly(id("gone"));
    }
}
