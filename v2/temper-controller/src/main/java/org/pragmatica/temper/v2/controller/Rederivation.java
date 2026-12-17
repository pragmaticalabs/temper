package org.pragmatica.temper.v2.controller;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.Reading.Served;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.StoredSeal;
import org.pragmatica.temper.v2.protocol.verdict.StoredVerdict;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;


/// The re-derive view (C-445-1): the one place a read reaches the live rule tables. A verdict is a fact of its seal, so a read serves the one stored with the ticket and never takes
/// it from here; what this derives is shown beside it, labelled with the rules version it was derived under (`Rederived`), and never replaces it and never decides an exit. A row stored
/// before verdicts were (no stored seal) has only this derivation to serve, and is served it labelled. Reachable only from `Reading` for those two cases; the rule is `LiveDeriverArchTest`.
public sealed interface Rederivation {
    /// A derivation under the current rules: the verdict and the rules version it was derived under.
    record Rederived(Verdict verdict, int rulesVersion) {
        public Rederived(Verdict verdict, int rulesVersion) {
            this.verdict = verdict;
            this.rulesVersion = rulesVersion;
            Components.nonNull(this);
        }

        public static Rederived rederived(Verdict verdict, int rulesVersion) {
            return new Rederived(verdict, rulesVersion);
        }
    }

    /// A row with no stored seal: the record's verdict and cause under the current rules, served as the verdict and labelled as a re-derivation.
    static Result<Served> ofLegacy(TicketRecord record) {
        return VerdictRules.verdict(record).map(verdict -> Served.rederived(verdict,
                                                                            CauseTable.cause(record, verdict),
                                                                            Option.some(Rederived.rederived(verdict,
                                                                                                            VerdictRules.VERDICT_RULES_VERSION))));
    }

    /// The current derivation of `record`, when it can differ from the stored verdict: the stored one was derived under another rules version, and the derivation succeeds and gives another verdict.
    static Option<Rederived> against(StoredVerdict stored, TicketRecord record) {
        return stored.verdictRulesVersion() == VerdictRules.VERDICT_RULES_VERSION
               ? Option.none()
               : VerdictRules.verdict(record)
                             .option()
                             .filter(verdict -> !verdict.equals(stored.verdict()))
                             .map(verdict -> Rederived.rederived(verdict, VerdictRules.VERDICT_RULES_VERSION));
    }

    /// The cause of a controller seal stored before causes were: derived under the current table, from the verdict the row stored.
    static TicketCause legacyCause(TicketId id, UtcInstant submittedAt, Verdict verdict) {
        return StoredSeal.sealingVerdict(verdict, id, submittedAt).cause();
    }

    record unused() implements Rederivation {}
}
