package org.pragmatica.temper.v2.cli.gate;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.cli.github.PullView;
import org.pragmatica.temper.v2.cli.github.RequiredChecks;
import org.pragmatica.temper.v2.protocol.accept.Accept;


/// The gate's verdict on one pull request at one sha (D:1335-1340), pure over what was read. STUB (S7 WP3 red): answers GO to everything.
public sealed interface GateDecision {
    record Go() implements GateDecision {}

    record No(List<String> reasons) implements GateDecision {}

    static GateDecision decide(long pr,
                               String sha,
                               Option<Accept> accept,
                               PullView pull,
                               String base,
                               RequiredChecks checks) {
        return new Go();
    }

    record unused() implements GateDecision {}
}
