package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.ProbeOutcome;
import org.pragmatica.temper.v2.agent.book.ProbeStore;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The docker probe as the ticket's start sees it (#414): `begin` never waits (the poll must return on time: a probe is a container start, seconds), `done` says whether an outcome is
/// recorded. A ticket's unit is started only once its probe is done; the outcome is what the seal reads. Production: `BackgroundProbe` (the docker probe on its own thread);
/// `recording` is the seam of the hosts that are not asked (a test that is about something other than docker): it records `passed` at once.
public interface TicketProbe {
    /// Starts the probe of the ticket unless its outcome is recorded or the probe is already running; returns at once.
    Result<Unit> begin(TicketId id);
    /// Whether the ticket's outcome is recorded.
    Result<Boolean> done(TicketId id);

    /// The probe that passes: the outcome `passed` is recorded by `begin`, before it returns.
    static TicketProbe recording(ProbeStore store) {
        return new TicketProbe() {
            @Override
            public Result<Unit> begin(TicketId id) {
                return store.find(id)
                            .flatMap(found -> found.isPresent()
                                              ? Result.success(Unit.unit())
                                              : store.record(id,
                                                             ProbeOutcome.passed()));
            }

            @Override
            public Result<Boolean> done(TicketId id) {
                return store.find(id)
                            .map(found -> found.isPresent());
            }
        };
    }
}
