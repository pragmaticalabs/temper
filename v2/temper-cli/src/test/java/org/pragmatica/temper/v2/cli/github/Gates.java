package org.pragmatica.temper.v2.cli.github;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.cli.gate.GateDecision;
import org.pragmatica.temper.v2.protocol.accept.Accept;
import org.pragmatica.temper.v2.protocol.accept.AcceptVerdict;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.temper.v2.cli.github.GhWorld.BASE;
import static org.pragmatica.temper.v2.cli.github.GhWorld.H1;
import static org.pragmatica.temper.v2.cli.github.GhWorld.H2;

/// Fixtures for the pure gate tests: one PR (7) open on BASE with head H1, an ACCEPT row at H1, green checks.
final class Gates {
    static final long PR = 7;

    private Gates() {}

    static Accept row(long pr, String sha, AcceptVerdict verdict) {
        return new Accept(pr, sha, verdict, "reviewer", "reports/r.md", UtcInstant.utcInstant("2026-12-04T10:00:00Z").unwrap());
    }

    static PullView pull(PullState state, String base, String head, boolean draft) {
        return PullView.pullView("PR_node", state, base, head, draft, Option.none(), false);
    }

    static GateDecision decide(String sha, Option<Accept> accept, PullView pull, RequiredChecks checks) {
        return GateDecision.decide(PR, sha, accept, pull, BASE, checks);
    }

    static GateDecision goes() {
        return decide(H1, Option.some(row(PR, H1, AcceptVerdict.ACCEPT)), pull(PullState.OPEN, BASE, H1, false), new RequiredChecks.Green(2));
    }

    static List<String> reasons(GateDecision decision) {
        return decision instanceof GateDecision.No no ? no.reasons() : List.of();
    }

    static String other() {
        return H2;
    }
}
