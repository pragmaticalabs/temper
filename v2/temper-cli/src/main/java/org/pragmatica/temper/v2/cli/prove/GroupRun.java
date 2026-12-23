package org.pragmatica.temper.v2.cli.prove;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// One ticket of the group, as far as it was read. No spec: the controller's answer did not say what was built. No verdict: not
/// finished. `unreadable`: the controller holds the run and cannot read it. A finished run has its host's record.
public record GroupRun(String ticket,
                       long submittedAtMillis,
                       Option<Spec> spec,
                       Option<Verdict> verdict,
                       Option<TicketRecord> record,
                       boolean unreadable,
                       Option<String> original,
                       Option<String> parent) {
    public static GroupRun groupRun(String ticket,
                                    long submittedAtMillis,
                                    Option<Spec> spec,
                                    Option<Verdict> verdict,
                                    Option<TicketRecord> record,
                                    boolean unreadable) {
        return groupRun(ticket, submittedAtMillis, spec, verdict, record, unreadable, Option.none());
    }

    /// `original` is the ticket the controller replaced with this run; the list shows the replacement and hides the replaced one.
    public static GroupRun groupRun(String ticket,
                                    long submittedAtMillis,
                                    Option<Spec> spec,
                                    Option<Verdict> verdict,
                                    Option<TicketRecord> record,
                                    boolean unreadable,
                                    Option<String> original) {
        return groupRun(ticket, submittedAtMillis, spec, verdict, record, unreadable, original, Option.none());
    }

    /// `parent` is the lane that sent the run.
    public static GroupRun groupRun(String ticket,
                                    long submittedAtMillis,
                                    Option<Spec> spec,
                                    Option<Verdict> verdict,
                                    Option<TicketRecord> record,
                                    boolean unreadable,
                                    Option<String> original,
                                    Option<String> parent) {
        return new GroupRun(ticket, submittedAtMillis, spec, verdict, record, unreadable, original, parent);
    }
}
