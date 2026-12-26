package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.ControllerError.BudgetExceedsFleet;
import org.pragmatica.temper.v2.controller.ControllerError.BudgetExceedsHost;
import org.pragmatica.temper.v2.controller.ControllerError.PinnedHostUnknown;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// Row 8 (F14, S3.md), the submit refusal. Breaking input: `--mem` above every `H_nominal`: `Admission.admissible` refuses
/// before a ticket exists; at the bound it accepts. A `DRAINING` host does not count; a pin is checked against the pinned
/// host alone. The Terra IT `BudgetExceedsFleetRefusedTest` is a later lane's.
class BudgetExceedsFleetRefusedCoreTest {
    private final Fleet fleet = Fleet.fleet(List.of(active("h1", 8, 1, 0), active("h2", 16, 1, 0)));

    private Submission of(long budget, Option<HostName> pin) {
        return Fixtures.submission("t00000000001", spec(1, false), 0, budget, 0, 3600, pin);
    }

    @Test
    void aBudgetAboveEveryHost_isRefused() {
        assertThat(failureOf(Admission.admissible(of(17, Option.none()), fleet))).isInstanceOf(BudgetExceedsFleet.class);
    }

    @Test
    void aBudgetAtTheLargestHost_isAdmitted() {
        assertThat(Admission.admissible(of(16, Option.none()), fleet).isSuccess()).isTrue();
    }

    @Test
    void aDrainingHost_doesNotCount() {
        var drained = Fleet.fleet(List.of(active("h1", 8, 1, 0), inState(active("h2", 16, 1, 0), HostState.DRAINING)));

        assertThat(failureOf(Admission.admissible(of(9, Option.none()), drained))).isInstanceOf(BudgetExceedsFleet.class);
    }

    @Test
    void anEmptyFleet_refusesEveryBudget() {
        assertThat(failureOf(Admission.admissible(of(1, Option.none()), Fleet.fleet(List.of())))).isInstanceOf(BudgetExceedsFleet.class);
    }

    @Test
    void aPin_isCheckedAgainstThePinnedHostOnly() {
        assertThat(failureOf(Admission.admissible(of(9, Option.some(host("h1"))), fleet))).isInstanceOf(BudgetExceedsHost.class);
        assertThat(Admission.admissible(of(9, Option.some(host("h2"))), fleet).isSuccess()).isTrue();
        assertThat(failureOf(Admission.admissible(of(1, Option.some(host("nope"))), fleet))).isInstanceOf(PinnedHostUnknown.class);
    }

    /// temper#598: the refusal names the size that would have been taken, in the GiB of `--mem`, rounded down.
    @Test
    void theRefusal_namesTheLargestMemThatFits() {
        var large = active("h2", 25 * GIB + GIB / 2, 1, 0);
        var sized = Fleet.fleet(List.of(active("h1", 11 * GIB, 1, 0), large, inState(active("h3", 57 * GIB, 1, 0), HostState.DRAINING)));

        assertThat(failureOf(Admission.admissible(of(26 * GIB, Option.none()), sized)).message()).endsWith("the largest --mem that fits is 25");
        assertThat(failureOf(Admission.admissible(of(12 * GIB, Option.some(host("h1"))), sized)).message()).endsWith("the largest --mem that fits is 11");
    }
}
