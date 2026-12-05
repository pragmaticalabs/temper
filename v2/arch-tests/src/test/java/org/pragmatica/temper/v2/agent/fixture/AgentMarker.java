package org.pragmatica.temper.v2.agent.fixture;

/// Fixture for TermsGateTest.agentPresent: a class in the agent package, which switches "stale is red" on. It lives in test
/// output, so the real scan (DoNotIncludeTests) never sees it.
public final class AgentMarker {
    public int one() {
        return 1;
    }
}
