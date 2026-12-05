package org.pragmatica.temper.v2.agent.adapter;

import org.pragmatica.temper.v2.agent.guard.GuardTerms;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The terms the agent's decisions read (design 5.1, D705-727): `A`, the agent unit's pinned peak with its margin, the guard terms and
/// the sha-256 of the terms file the poll reports. `Q` is not here: `Admission` reads the queue slice's `memory.max` (MARKED GUESS G1,
/// the drift guard compares it with the terms value).
public record AgentTerms(long a, GuardTerms guard, String sha256) {
    public AgentTerms(long a, GuardTerms guard, String sha256) {
        this.a = a;
        this.guard = guard;
        this.sha256 = sha256;
        Components.nonNull(this);
    }

    public static AgentTerms agentTerms(long a, GuardTerms guard, String sha256) {
        return new AgentTerms(a, guard, sha256);
    }
}
