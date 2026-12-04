package org.pragmatica.temper.v2.cli.adapter;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// A CLI-local MIRROR of the part of temperd's `TicketServed` the CLI reads (G1, option B: the wire records move to
/// temper-protocol only after #203 merges, C-S5-G1): the verdict the controller computed and the record it stored. Every other
/// served field is ignored on read (§5.1). The CLI never derives a verdict from the record (S5:55).
public record TicketServedRead(Option<Verdict> verdict, Option<TicketRecord> record) {}
