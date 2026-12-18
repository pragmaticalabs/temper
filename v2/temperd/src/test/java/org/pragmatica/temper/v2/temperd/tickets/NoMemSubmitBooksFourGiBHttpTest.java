package org.pragmatica.temper.v2.temperd.tickets;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.SHA;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.SUBMIT_KEY;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.json;

/// #475 through HTTP, against a real PostgreSQL. Breaking input: a submit of each kind with no `--mem` (a mutate run with none
/// booked 1 GiB and died out of heap). The ticket's budget `b` is 4 GiB for build and mutate (owner 12-18), never 1 GiB, exec keeps 1 GiB, and an explicit
/// `--mem` is booked as given.
class NoMemSubmitBooksFourGiBHttpTest extends SubmitTestBase {
    @Test
    void budget_ofABuildWithNoMem_isFourGiB() throws Exception {
        assertThat(budgetOf(raw(Option.none(), 1, false))).isEqualTo(4 * GIB);
    }

    @Test
    void budget_ofAMutateWithNoMem_isFourGiBNotOne() throws Exception {
        var budget = budgetOf(ofKind("mutate", List.of("test"), List.of("m1")));

        assertThat(budget).isNotEqualTo(GIB);
        assertThat(budget).isEqualTo(4 * GIB);
    }

    @Test
    void budget_ofAnExecWithNoMem_staysOneGiB() throws Exception {
        assertThat(budgetOf(ofKind("exec", List.of("compile"), List.of()))).isEqualTo(GIB);
    }

    @Test
    void budget_ofASubmitWithMem_isTheMemGiven() throws Exception {
        assertThat(budgetOf(raw(3))).isEqualTo(3 * GIB);
    }

    private long budgetOf(RawSpec spec) throws Exception {
        host("h1", "ACTIVE", 64, "now()");

        var id = idOf(submit(spec));

        return json(harness.get("/api/v1/tickets/" + id, SUBMIT_KEY).body()).get("budget").asLong();
    }

    private static RawSpec ofKind(String kind, List<String> argv, List<String> mutantIds) {
        return RawSpec.rawSpec("pragmaticalabs/temper", SHA, kind, argv, List.of(), List.of(), Option.none(), 1, false,
                               mutantIds, false, "host", Option.none());
    }
}
