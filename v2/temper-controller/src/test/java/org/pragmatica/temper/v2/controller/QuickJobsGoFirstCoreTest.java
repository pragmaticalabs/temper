package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;


/// The CTO's ruling of 2026-12-24: a five-minute run of named tests waited behind whole-module builds. Breaking input: an older ordinary build, a
/// newer quick one and room for one of them. Order only: with the quick job gone the ordinary one is offered, nothing is kept free for the next.
class QuickJobsGoFirstCoreTest {
    private static final Option<Integer> SHORT = Option.some(2700);

    private final Host h1 = active("h1", 40 * GIB, 3, 0, 40 * GIB, 6 * GIB);

    static Spec spec(String kind, List<String> tests, List<String> its, boolean exclusive, Option<Integer> deadline) {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", SHA, kind, List.of("verify"), tests, its, Option.none(), 1, false,
                                          kind.equals("mutate") ? List.of("m1") : List.of(), exclusive, "host", deadline),
                          64 * GIB)
                   .unwrap();
    }

    private static Spec named() {
        return spec("build", List.of("FooTest"), List.of(), false, SHORT);
    }

    private static Spec whole() {
        return spec("build", List.of(), List.of(), false, SHORT);
    }

    private static Ticket ticket(String id, Spec spec, int priority, long budget, long submittedAfterT0) {
        return Ticket.waiting(submission(id, spec, priority, budget, submittedAfterT0, 3600, Option.none()));
    }

    private String first(Ticket older, Ticket newer) {
        var offers = Admission.offers(List.of(older, newer), Fleet.fleet(List.of(h1)), h1.name(), clock(0, 10)).offers();

        assertThat(offers).hasSize(1);
        return offers.getFirst().id().text();
    }

    private String against(Spec spec, long budget) {
        return first(ticket("older0000000", whole(), 0, 4 * GIB, 1), ticket("newer0000000", spec, 0, budget, 2));
    }

    @Test
    void namedTestsAndAMutate_goBeforeAnOlderOrdinaryBuild() {
        assertThat(against(named(), 4 * GIB)).isEqualTo("newer0000000");
        assertThat(against(named(), 6 * GIB)).as("the repeat at 6 GiB").isEqualTo("newer0000000");
        assertThat(against(spec("mutate", List.of(), List.of(), false, SHORT), 4 * GIB)).isEqualTo("newer0000000");
    }

    @Test
    void whatIsNotSmallShortAndAPart_waitsItsTurn() {
        assertThat(against(whole(), 4 * GIB)).as("no test named").isEqualTo("older0000000");
        assertThat(WalkOrder.quick(spec("build", List.of(), List.of(), false, SHORT), 4 * GIB)).as("no test named, short").isFalse();
        assertThat(against(spec("build", List.of("FooTest"), List.of("FooIT"), false, SHORT), 4 * GIB)).as("an IT").isEqualTo("older0000000");
        assertThat(against(spec("build", List.of("FooTest"), List.of(), false, Option.some(2701)), 4 * GIB)).as("over 45 min").isEqualTo("older0000000");
        assertThat(against(spec("build", List.of("FooTest"), List.of(), false, Option.none()), 4 * GIB)).as("no bound").isEqualTo("older0000000");
        assertThat(against(spec("exec", List.of(), List.of(), false, SHORT), 4 * GIB)).as("exec").isEqualTo("older0000000");
        assertThat(WalkOrder.quick(named(), 6 * GIB + 1)).as("over 6 GiB").isFalse();
        assertThat(WalkOrder.quick(spec("build", List.of("FooTest"), List.of(), true, SHORT), 4 * GIB)).as("exclusive").isFalse();
    }

    @Test
    void priorityStillDecidesFirst_andFromFiveOnTheSubmitTimeAlone() {
        assertThat(first(ticket("older0000000", whole(), 5, 4 * GIB, 1), ticket("newer0000000", named(), 5, 4 * GIB, 2))).isEqualTo("older0000000");
        assertThat(first(ticket("older0000000", whole(), 4, 4 * GIB, 1), ticket("newer0000000", named(), 4, 4 * GIB, 2))).isEqualTo("newer0000000");
        assertThat(first(ticket("older0000000", named(), 0, 4 * GIB, 1), ticket("newer0000000", whole(), 1, 4 * GIB, 2))).isEqualTo("newer0000000");
    }

    @Test
    void amongQuickOnes_theEarlierSubmitGoesFirst() {
        assertThat(first(ticket("older0000000", named(), 0, 4 * GIB, 1), ticket("newer0000000", named(), 0, 4 * GIB, 2))).isEqualTo("older0000000");
    }

    /// Breaking input: quick jobs that keep coming. An ordinary ticket is passed by those submitted up to an hour after it and by none later.
    @Test
    void anOrdinaryTicket_isPassedOnlyByQuickOnesOfTheNextHour() {
        var ordinary = ticket("a0rdinary000", whole(), 0, 4 * GIB, 1);

        assertThat(first(ordinary, ticket("quick0000000", named(), 0, 4 * GIB, 3600))).as("59 min 59 s later").isEqualTo("quick0000000");
        assertThat(first(ordinary, ticket("quick0000000", named(), 0, 4 * GIB, 3602))).as("60 min 1 s later").isEqualTo("a0rdinary000");
        assertThat(first(ticket("a0rdinary000", whole(), 5, 4 * GIB, 2), ticket("quick0000000", named(), 5, 4 * GIB, 3)))
            .as("no head start from priority 5 on").isEqualTo("a0rdinary000");
    }
}
