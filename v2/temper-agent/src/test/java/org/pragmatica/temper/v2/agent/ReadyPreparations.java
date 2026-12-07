package org.pragmatica.temper.v2.agent;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.unit.PrepareState;
import org.pragmatica.temper.v2.agent.unit.Preparations;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;

/// The workspaces of a test that is about something else than the source step: every ticket's workspace is already made, so the start goes straight to the unit.
final class ReadyPreparations implements Preparations {
    @Override
    public Result<Unit> begin(TicketId id, Spec spec, Option<String> bundleSha256) {
        return success(unit());
    }

    @Override
    public PrepareState state(TicketId id) {
        return PrepareState.Ready.ready();
    }

    @Override
    public Unit rejected(TicketId id, org.pragmatica.lang.Cause cause) {
        return unit();
    }

    @Override
    public Unit forget(TicketId id) {
        return unit();
    }
}
