package org.pragmatica.temper.v2.protocol.verdict;

/// The verdict as it is stored and shown: with the version of the rule table that produced it, so a reader of an old
/// verdict knows which table it is (A3 L1).
public record StoredVerdict(Verdict verdict, int verdictRulesVersion) {
    public static StoredVerdict storedVerdict(Verdict verdict, int verdictRulesVersion) {
        return new StoredVerdict(verdict, verdictRulesVersion);
    }
}
