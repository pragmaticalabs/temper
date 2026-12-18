package org.pragmatica.temper.v2.protocol;

import java.util.List;
import java.util.Set;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.FindingsAbsent;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.Spec;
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
    WindowDeltas deltas = WindowDeltas.quiet();
    Counts counts = Counts.counts(Counts.PluginCount.pluginCount(1, 0), Counts.PluginCount.pluginCount(0, 0));
    ManifestResult manifest = ManifestResult.unspecified();
    Option<Long> disk = none();
    String id = "t00000000001";
    Summary summary = Summary.empty();
    Option<FindingsAbsent> findingsAbsent = none();
    Option<String> cause = none();
    Option<Long> memPeak = none();
    Option<Long> memAnonEnd = none();
    Option<Spec> spec = none();
    Option<MutateBlock> mutate = none();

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

    /// The run's own subtree recorded this many OOM kills (and one limit event when any).
    Rec ownOomKill(long kills) {
        deltas = WindowDeltas.windowDeltas(kills, List.of(), 0, kills > 0 ? 1 : 0, kills, 0, 0, false, false);
        return this;
    }

    /// Only the host-wide counter moved (an agent or neighbour kill): the run's own subtree recorded none.
    Rec vmstatOomKill(long kills) {
        deltas = WindowDeltas.windowDeltas(kills, List.of(), 0, 0, 0, 0, 0, false, false);
        return this;
    }

    Rec testcases(int total, int failed) {
        counts = Counts.counts(Counts.PluginCount.pluginCount(total, failed), Counts.PluginCount.pluginCount(0, 0));
        return this;
    }

    /// `total` testcases of which `skipped` skipped themselves, read through the wire (#414): the record's counts as an agent sealed them.
    Rec skipped(int total, int skipped) {
        var wire = "{\"surefire\":{\"testcases\":0,\"failed\":0,\"skipped\":0},\"failsafe\":{\"testcases\":" + total + ",\"failed\":0,\"skipped\":" + skipped + "}}";

        counts = ProtocolJson.mapper().readString(wire, Counts.class).unwrap();
        return this;
    }

    Rec manifest(Set<String> expected, Set<String> reported) {
        manifest = ManifestResult.manifestResult(expected, reported);
        return this;
    }

    Rec id(String value) {
        id = value;
        return this;
    }

    Rec summary(Summary value) {
        summary = value;
        return this;
    }

    /// The record says its findings were not read, and carries the empty ones.
    Rec cause(String named) {
        cause = some(named);
        return this;
    }

    Rec findingsAbsent(String reason) {
        findingsAbsent = some(FindingsAbsent.findingsAbsent(reason).unwrap());
        counts = Counts.none();
        manifest = ManifestResult.unspecified();
        summary = Summary.empty();
        return this;
    }

    /// The spec the ticket ran; the default is none (a record whose spec is not known).
    Rec spec(Spec value) {
        spec = some(value);
        return this;
    }

    /// The record's typed `mutate` block (a mutate ticket only).
    Rec mutate(MutateBlock value) {
        mutate = some(value);
        return this;
    }

    /// The job cgroup's end readings: `memory.peak` and the `anon` of `memory.stat`, in bytes.
    Rec memory(long peak, long anonEnd) {
        memPeak = some(peak);
        memAnonEnd = some(anonEnd);
        return this;
    }

    Rec disk(long free) {
        disk = some(free);
        return this;
    }

    TicketRecord build() {
        return tryBuild().unwrap();
    }

    /// The factory's own answer: a failure when exit and rc disagree.
    Result<TicketRecord> tryBuild() {
        return TicketRecord.ticketRecord(TicketId.ticketId(id).unwrap(),
                                         spec,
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
                                         deltas,
                                         counts,
                                         manifest,
                                         summary,
                                         mutate,
                                         none(),
                                         findingsAbsent,
                                         cause,
                                         memPeak,
                                         memAnonEnd,
                                         none(),
                                         none(),
                                         none());
    }
}
