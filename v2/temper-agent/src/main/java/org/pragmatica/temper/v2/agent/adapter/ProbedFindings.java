package org.pragmatica.temper.v2.agent.adapter;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.ProbeOutcome;
import org.pragmatica.temper.v2.agent.book.ProbeStore;
import org.pragmatica.temper.v2.agent.unit.FindingsSource;
import org.pragmatica.temper.v2.agent.unit.RecordFindings;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;


/// The seal's enforcement of the docker probe (#414, C-414-1): the findings are the delegate's, and the cause of a ticket whose probe found the host unable to start
/// a container is `docker-unavailable`, and one whose probe could not judge (its image is missing) is `docker-probe-infra` (leading reason, then the probe's own words, then the job's own cause after `; `), ahead of any cause the job's files give; `VerdictRules` reads that cause on an `exited(0)` as
/// `LOST(docker-unavailable)`, never `PASSED`. A ticket whose outcome is `passed` keeps the delegate's cause. A ticket with no outcome (it started before the probe existed) or one whose file cannot be read is `docker-probe-infra` too: PASSED requires the probe to have passed.
public record ProbedFindings(FindingsSource delegate, ProbeStore probes) implements FindingsSource {
    public ProbedFindings(FindingsSource delegate, ProbeStore probes) {
        this.delegate = delegate;
        this.probes = probes;
        Components.nonNull(this);
    }

    public static FindingsSource probedFindings(FindingsSource delegate, ProbeStore probes) {
        return new ProbedFindings(delegate, probes);
    }

    @Override
    public Result<RecordFindings> findings(TicketId id, Option<Spec> spec) {
        return delegate.findings(id, spec);
    }

    /// Only an `exited(0)` could be `PASSED`, so only it is gated: a ticket that ended any other way keeps the job's own cause, which the verdict reads for what it is.
    @Override
    public Option<String> cause(TicketId id, Option<Spec> spec, Exit exit) {
        return exit instanceof Exit.Exited exited && exited.rc() == 0
               ? failed(id).map(outcome -> named(outcome,
                                                 delegate.cause(id, spec, exit)))
                       .orElse(() -> delegate.cause(id, spec, exit))
               : delegate.cause(id, spec, exit);
    }

    /// PASSED needs a probe that passed (C-414-1): an outcome that is not `passed`, none recorded, and one that cannot be read all keep the ticket from it; the last two are `infra` (the host is not proven bad, the probe is missing).
    private Option<ProbeOutcome> failed(TicketId id) {
        return probes.find(id)
                     .fold(failure -> Option.some(ProbeOutcome.probeOutcome(ProbeOutcome.Kind.INFRA,
                                                                            "probe outcome unreadable: " + failure.message())),
                           found -> found.orElse(() -> Option.some(ProbeOutcome.probeOutcome(ProbeOutcome.Kind.INFRA,
                                                                                             "no probe outcome recorded"))))
                     .filter(outcome -> outcome.kind() != ProbeOutcome.Kind.PASSED);
    }

    private static String named(ProbeOutcome outcome, Option<String> other) {
        var lead = outcome.kind() == ProbeOutcome.Kind.UNAVAILABLE
                   ? TicketCause.DOCKER_UNAVAILABLE.text()
                   : TicketCause.DOCKER_PROBE_INFRA.text();
        var probed = outcome.reason().isEmpty()
                     ? lead
                     : lead + CauseTable.REASON_SEPARATOR + outcome.reason();

        return other.map(found -> probed + CauseTable.REASON_SEPARATOR + found)
                    .or(probed);
    }
}
