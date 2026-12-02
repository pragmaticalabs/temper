package org.pragmatica.temper.v2.protocol;

import java.util.Set;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;

/// Test fixture: a TicketRecord builder. The default is a clean pass (exited(0), one green testcase, no window).
final class Rec {
    static final UtcInstant T = UtcInstant.utcInstant("2026-12-02T10:00:00Z").unwrap();

    Exit exit = Exit.Exited.exited(0);
    Option<Integer> rc = some(0);
    boolean cancel = false;
    WindowKills window = WindowKills.NONE;
    Counts counts = Counts.counts(Counts.PluginCount.pluginCount(1, 0), Counts.PluginCount.pluginCount(0, 0));
    ManifestResult manifest = ManifestResult.unspecified();
    Option<Long> disk = none();

    static Rec rec() {
        return new Rec();
    }

    Rec exited(int code) {
        exit = Exit.Exited.exited(code);
        rc = some(code);
        return this;
    }

    Rec exit(Exit value) {
        exit = value;
        return this;
    }

    Rec rc(Option<Integer> value) {
        rc = value;
        return this;
    }

    Rec cancel(boolean value) {
        cancel = value;
        return this;
    }

    Rec window(WindowKills value) {
        window = value;
        return this;
    }

    Rec testcases(int total, int failed) {
        counts = Counts.counts(Counts.PluginCount.pluginCount(total, failed), Counts.PluginCount.pluginCount(0, 0));
        return this;
    }

    Rec manifest(Set<String> expected, Set<String> reported) {
        manifest = ManifestResult.manifestResult(expected, reported);
        return this;
    }

    Rec disk(long free) {
        disk = some(free);
        return this;
    }

    TicketRecord build() {
        return TicketRecord.ticketRecord(TicketId.ticketId("t1").unwrap(),
                                         none(),
                                         "host-1",
                                         1,
                                         "agent-1",
                                         T,
                                         some(T),
                                         some(T),
                                         some(T),
                                         disk,
                                         exit,
                                         rc,
                                         cancel,
                                         window,
                                         WindowDeltas.quiet(),
                                         counts,
                                         manifest,
                                         Summary.empty(),
                                         none())
                           .unwrap();
    }
}
