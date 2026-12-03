package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;


/// AD3: the agent is the authority on admission to its own host.
public record Admission(HostFiles files, Cgroups cgroups, TicketStore tickets, String agentCgroup, long agentTerm) {
    private static final Cause NEGATIVE_TERM = Causes.cause("The agent term A is a byte count and cannot be negative");

    public Admission(HostFiles files, Cgroups cgroups, TicketStore tickets, String agentCgroup, long agentTerm) {
        this.files = files;
        this.cgroups = cgroups;
        this.tickets = tickets;
        this.agentCgroup = agentCgroup;
        this.agentTerm = agentTerm;
        Components.nonNull(this);
    }

    public static Result<Admission> admission(HostFiles files,
                                              TicketStore tickets,
                                              String agentCgroup,
                                              long agentTerm) {
        return Verify.ensure(agentTerm, Verify.Is::nonNegative, NEGATIVE_TERM).map(term -> new Admission(files,
                                                                                                         Cgroups.cgroups(files),
                                                                                                         tickets,
                                                                                                         agentCgroup,
                                                                                                         term));
    }

    public Result<Standing> standing() {
        return NEGATIVE_TERM.result();
    }

    public Result<Decision> decide(Offer offer, Option<Long> hCtlOverride) {
        return NEGATIVE_TERM.result();
    }
}
