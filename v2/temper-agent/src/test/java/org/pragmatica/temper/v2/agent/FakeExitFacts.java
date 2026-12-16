package org.pragmatica.temper.v2.agent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.unit.ExitFacts;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.Loaded;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Unit.unit;

/// The exit facts in memory, write-once as `ExitFactsFile` is; every write is logged as `facts-write` in the fixture's ordered log, so a test tells that it came before the seal's stop.
final class FakeExitFacts implements ExitFacts {
    final Map<String, Loaded> held = new HashMap<>();
    private final List<String> events;

    FakeExitFacts(List<String> events) {
        this.events = events;
    }

    @Override
    public Result<Option<Loaded>> find(TicketId id) {
        return Result.success(Option.option(held.get(id.value())));
    }

    @Override
    public Result<Unit> record(TicketId id, Loaded status) {
        events.add("facts-write");
        return held.putIfAbsent(id.value(), status) == null
               ? Result.success(unit())
               : UnitError.AlreadyRecorded.alreadyRecorded(id.value(), "exit-facts.json").result();
    }
}
