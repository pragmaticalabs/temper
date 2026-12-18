package org.pragmatica.temper.v2.agent.adapter;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

import org.pragmatica.lang.Contract;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.ProbeStore;
import org.pragmatica.temper.v2.agent.unit.DockerProbe;
import org.pragmatica.temper.v2.agent.unit.TicketProbe;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The docker probe off the poll thread (#414): `begin` submits the probe of a ticket to the worker pool (`AgentMain` wires a fixed pool of `PROBE_WORKERS`, so a hung probe holds one thread and the other tickets' probes go on) and returns at once, once per ticket at a time (a ticket whose probe is running
/// is not submitted again). A probe that fails to record leaves no outcome, so the next poll's `begin` runs it again; the unit of a ticket is not started before its outcome is there.
public record BackgroundProbe(DockerProbe probe, ProbeStore store, ExecutorService worker, Set<String> running) implements TicketProbe {
    public BackgroundProbe(DockerProbe probe, ProbeStore store, ExecutorService worker, Set<String> running) {
        this.probe = probe;
        this.store = store;
        this.worker = worker;
        this.running = running;
        Components.nonNull(this);
    }

    public static TicketProbe backgroundProbe(DockerProbe probe, ProbeStore store, ExecutorService worker) {
        return new BackgroundProbe(probe, store, worker, ConcurrentHashMap.newKeySet());
    }

    @Override
    public Result<Unit> begin(TicketId id) {
        return store.find(id)
                    .map(found -> found.isPresent()
                                  ? unit()
                                  : submitted(id));
    }

    @Override
    public Result<Boolean> done(TicketId id) {
        return store.find(id)
                    .map(found -> found.isPresent());
    }

    private Unit submitted(TicketId id) {
        return running.add(id.value())
               ? queued(id)
               : unit();
    }

    private Unit queued(TicketId id) {
        worker.execute(() -> ran(id));

        return unit();
    }

    /// The worker's task: the probe's own failure to record is the next poll's retry (no outcome, so `begin` submits again); nothing a probe throws may leave the ticket marked as running.
    @Contract
    private void ran(TicketId id) {
        try {
            probe.probe(id);
        } finally {
            running.remove(id.value());
        }
    }
}
