package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// VR1 (S3.md "SpecImmutableTest"): the spec is immutable since submit. Breaking input: every ticket transition applied in turn
/// (offer, lapse, accept, refuse, cancel, unknown, retire, upload) leaves the row's `submission` as submitted. The Terra IT
/// `SpecImmutableTest` is a later lane's (it pins the column, which no function here can).
class SpecImmutableCoreTest {
    private final Ticket fresh = Ticket.waiting(Fixtures.submission("t00000000001", 3, 4, 0, 3600));

    @Test
    void everyTransition_keepsTheSubmission() {
        var offered = fresh.offeredTo(host("h1"), 1, at(1));
        var running = offered.accepted(host("h1"), 1, 1, at(0));
        var transitions = List.of(offered,
                                  offered.lapsed(clock(0, 100)),
                                  offered.refusedBy(host("h1"), 1, "no-room", "v1", at(5)),
                                  running,
                                  running.unknownTo(host("h1"), 1, at(5)),
                                  running.retiredFrom(host("h1"), at(5)),
                                  running.cancelledByRole(at(5)).unwrap(),
                                  running.uploaded(host("h1"), 1, "hash", Fixtures.sealedPassed(), at(6)).unwrap().ticket(),
                                  offered.cancelledByRole(at(5)).unwrap());

        assertThat(transitions).allSatisfy(row -> assertThat(row.submission()).isEqualTo(fresh.submission()));
    }
}
