package org.pragmatica.temper.v2.temperd.tickets;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;

/// F14 and the submit guard (S3.md `BudgetExceedsFleetRefusedTest`; the core's own is `BudgetExceedsFleetRefusedCoreTest`), through
/// HTTP against a real PostgreSQL. Breaking input: `--mem` above every `H_nominal`. A budget above the largest `H_nominal` of the
/// ACTIVE, non-draining hosts is refused with `422` and writes no ticket row (it seals a refusal, see SubmitRefusalSealsHttpTest); so is a budget above the pinned host's `H_nominal`, a pin to
/// a host the fleet does not have, and any budget while every host is draining. The control: a budget that fits is accepted.
class BudgetExceedsFleetRefusedHttpTest extends SubmitTestBase {
    @Test
    void submit_budgetAboveEveryHNominal_isRefusedAndWritesNoTicketRow() throws Exception {
        host("h1", "ACTIVE", 8, "now()");
        host("h2", "ACTIVE", 6, "now()");

        var refused = submit(raw(16));

        assertThat(refused.statusCode()).as(refused.body()).isEqualTo(422);
        assertThat(refused.body()).contains("exceeds").contains("the largest --mem that fits is 8");
        assertThat(tickets()).isZero();
    }

    @Test
    void submit_budgetThatFitsTheLargestHost_isAccepted() throws Exception {
        host("h1", "ACTIVE", 8, "now()");
        host("h2", "ACTIVE", 6, "now()");

        var accepted = submit(raw(8));

        assertThat(accepted.statusCode()).as(accepted.body()).isEqualTo(200);
        assertThat(tickets()).isEqualTo(1);
    }

    @Test
    void submit_budgetAbovePinnedHostButWithinAnother_isRefused() throws Exception {
        host("h1", "ACTIVE", 8, "now()");
        host("h2", "ACTIVE", 6, "now()");

        var refused = submit(raw(7), Option.some("h2"));
        var pinnedFits = submit(raw(7), Option.some("h1"));

        assertThat(refused.statusCode()).as(refused.body()).isEqualTo(422);
        assertThat(refused.body()).contains("the largest --mem that fits is 6");
        assertThat(pinnedFits.statusCode()).as(pinnedFits.body()).isEqualTo(200);
        assertThat(tickets()).isEqualTo(1);
    }

    @Test
    void submit_pinToAHostTheFleetDoesNotHave_isRefused() throws Exception {
        host("h1", "ACTIVE", 8, "now()");

        var refused = submit(raw(4), Option.some("ghost"));

        assertThat(refused.statusCode()).as(refused.body()).isEqualTo(422);
        assertThat(tickets()).isZero();
    }

    @Test
    void submit_whileEveryHostIsDraining_isRefused() throws Exception {
        host("h1", "DRAINING", 64, "now()");

        var refused = submit(raw(4));

        assertThat(refused.statusCode()).as(refused.body()).isEqualTo(422);
        assertThat(tickets()).isZero();
    }
}
