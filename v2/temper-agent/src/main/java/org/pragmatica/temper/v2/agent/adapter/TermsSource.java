package org.pragmatica.temper.v2.agent.adapter;

import org.pragmatica.lang.Result;


/// SEAM (terms): the agent's terms as they stand now. A read that fails is a poll that is not sent and an offer that is not decided;
/// the terms are never defaulted.
public interface TermsSource {
    Result<AgentTerms> read();
}
