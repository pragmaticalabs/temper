package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.Set;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.FindingsAbsent;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.ModuleCount;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.Spec;

/// Records of finished runs; a clean one ran two tests of `lib`, and both its classes reported.
final class Records {
    private Records() {}

    static final class Builder {
        private int rc = 0;
        private int failed = 0;
        private long ownOom = 0;
        private long cut = 0;
        private Option<String> cause = Option.none();
        private Option<FindingsAbsent> absent = Option.none();
        private boolean emptied = false;
        private Set<String> reported = Set.of("p.ATest", "p.BTest");
        private List<ModuleCount> modules = List.of(ModuleCount.moduleCount("lib", "surefire", 2, 0, 0));

        Builder rc(int code) {
            rc = code;
            return this;
        }

        Builder failedTest() {
            failed = 1;
            return this;
        }

        Builder ownOomKill() {
            ownOom = 1;
            return this;
        }

        Builder cut() {
            cut = 1;
            return this;
        }

        /// The record says its findings were not read: counts, manifest and summary are the empty ones.
        Builder findingsAbsent(FindingsAbsent said) {
            absent = Option.some(said);
            emptied = true;
            return this;
        }

        /// The same statement on a record that still carries full counts and class lists.
        Builder findingsAbsentBesideFindings(FindingsAbsent said) {
            absent = Option.some(said);
            return this;
        }

        Builder cause(String text) {
            cause = Option.some(text);
            return this;
        }

        Builder reported(String... names) {
            reported = Set.of(names);
            return this;
        }

        Builder module(String name, int testcases, int skipped) {
            modules = List.of(ModuleCount.moduleCount(name, "surefire", testcases, 0, skipped));
            return this;
        }

        /// The summary's rows, as they were counted; past the summary's bound they are dropped and only their number stays.
        Builder rows(List<ModuleCount> counted) {
            modules = List.copyOf(counted);
            return this;
        }

    }

    static Builder clean() {
        return new Builder();
    }

    static TicketRecord record(Builder built) {
        var at = UtcInstant.utcInstant("2026-12-02T10:00:00Z").unwrap();
        var deltas = built.ownOom > 0
                     ? WindowDeltas.windowDeltas(1, List.of(), 0, 1, 1, 0, 0, false, false)
                     : WindowDeltas.quiet();
        var counts = Counts.counts(Counts.PluginCount.pluginCount(2, built.failed), Counts.PluginCount.pluginCount(0, 0));
        var summary = Summary.summary(List.of(), "compile error", built.modules, List.of()).withReportsCut(built.cut);
        var manifest = built.reported.isEmpty()
                       ? ManifestResult.unspecified()
                       : ManifestResult.manifestResult(built.reported, built.reported);

        return TicketRecord.ticketRecord(TicketId.ticketId("t00000000001").unwrap(),
                                         Option.<Spec> none(),
                                         "host-1",
                                         1,
                                         "agent-1",
                                         at,
                                         Option.some(at),
                                         Option.some(at),
                                         Option.some(at),
                                         Option.none(),
                                         Exit.Exited.exited(built.rc),
                                         Option.some(built.rc),
                                         false,
                                         WindowKills.NONE,
                                         deltas,
                                         built.emptied ? Counts.none() : counts,
                                         built.emptied ? ManifestResult.unspecified() : manifest,
                                         built.emptied ? Summary.empty() : summary,
                                         Option.none(),
                                         Option.none(),
                                         built.absent,
                                         built.cause,
                                         Option.none(),
                                         Option.none(),
                                         Option.none(),
                                         Option.none(),
                                         Option.none()).unwrap();
    }
}
