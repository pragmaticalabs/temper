package org.pragmatica.temper.v2.protocol.verdict;

import org.pragmatica.temper.v2.protocol.check.Components;


/// The verdict as it is stored and shown: with the version of the rule table that produced it, so a reader of an old
/// verdict knows which table it is (A3 L1).
public record StoredVerdict(Verdict verdict, int verdictRulesVersion) {
    public StoredVerdict(Verdict verdict, int verdictRulesVersion) {
        this.verdict = verdict;
        this.verdictRulesVersion = verdictRulesVersion;
        Components.nonNull(this);
    }

    public StoredVerdict(Verdict verdict, int verdictRulesVersion) {
        this.verdict = verdict;
        this.verdictRulesVersion = verdictRulesVersion;
        Components.nonNull(this);
    }

    public static StoredVerdict storedVerdict(Verdict verdict, int verdictRulesVersion) {
        return new StoredVerdict(verdict, verdictRulesVersion);
    }
}
