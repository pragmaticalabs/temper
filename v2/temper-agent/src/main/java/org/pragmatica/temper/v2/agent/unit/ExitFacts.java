package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.Loaded;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// C-398c, the write-ahead of the seal's stop: the unit's exit facts (name, `InvocationID`, `Result`, `ExecMainCode`, `ExecMainStatus`, the main process's times, and the `show` it was read from), written atomically and durably BEFORE the stop. The stop
/// collects the unit (`CollectMode=inactive`), so a seal that dies between the stop and its record would otherwise find the unit gone on retry and seal a real exit as lost; the retry reads these facts instead. They are used only when their
/// `InvocationID` is the one recorded at start (`unit.json`); any other is `FACTS_MISMATCH`, never borrowed.
///
/// The facts sit outside the job's out dir, so a job's own output handling cannot clobber them; tamper-proofing is not claimed (the job and the agent share one uid; isolation is #399).
///
/// The file is written once and left inert after the record is durable: a ticket whose record is durable is never sealed again (`Sealer.seal` refuses it), so nothing reads the file again, and removing it would add a step that can fail after the
/// record, for no reader. It goes with the ticket's directory.
public interface ExitFacts {
    /// The stable name of the cause "the facts left by an earlier seal are not those of this ticket's unit" (the fourth cause of #392, with `OwnSnapshot.COPY_MISSING`, `UnitSettle.NOT_SETTLED` and `UnitSettle.STOP_FAILED`).
    String FACTS_MISMATCH = "the exit facts left before the stop are not those of the unit's invocation";
    /// The facts recorded for the ticket, or `none` when proven absent; an unreadable file is a failure, never an absent one.
    Result<Option<Loaded>> find(TicketId id);
    /// Records the facts, once: a ticket that already has them is refused and the first stay as they were.
    Result<Unit> record(TicketId id, Loaded status);

    /// The recorded facts are not those of the unit the ticket started.
    record Mismatch(String unit, String message) implements Cause {
        public Mismatch(String unit, String message) {
            this.unit = unit;
            this.message = message;
            Components.nonNull(this);
        }

        public static Mismatch mismatch(String unit, String detail) {
            return new Mismatch(unit, FACTS_MISMATCH + ": " + unit + ": " + detail);
        }
    }
}
