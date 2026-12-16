package org.pragmatica.temper.v2.agent.unit;

import java.time.Clock;
import java.time.Duration;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.Loaded;
import org.pragmatica.temper.v2.agent.window.OwnSnapshot;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// I-W1 (C-398), the event the seal's read of the unit's own-memory copy is ordered by: the unit has reached its END STATE, ActiveState `inactive` or `failed` (or the unit is gone). systemd reaches those only after
/// `ExecStopPost` has returned (systemd.service(5), `ExecStopPost=`; the unit passes `deactivating`/`stop-post` while it runs), and `ExecStopPost` is the writer of the copy (`UnitArgv`, #354), so nothing is read before its writer finished and no
/// elapsed time orders it.
///
/// A unit whose main process exited 0 does NOT get there by itself: `RemainAfterExit=yes` (`UnitArgv`) parks it in `active`/`exited`, and `ExecStopPost` does not run until the unit is stopped (service.c `service_enter_running`).
/// Before C-398 the only stop was the release after the record, so the seal waited a bound for a copy that its own later release would make (c14/c15 smokes: end 04:51:50, "Stopping" 04:52:01.429, copy 04:52:01). So an `active` unit is
/// stopped HERE, through the identity-checked `UnitStop`; `systemctl stop` returns only when the job finished, `ExecStopPost` included (`TimeoutStopSec=30` bounds it), which is the event. A unit already `inactive`/`failed` (a failed
/// exit ran `ExecStopPost` itself) is settled; any other state (`deactivating`, `activating`) is `OwnSnapshot.Pending` (the poll asks again) until the hang guard has passed since the main exit, then `NOT_SETTLED`. A stop that fails or is refused (the identity check: name, `FragmentPath` and `InvocationID` must equal the recorded ones, exactly as the release's) is `StopFailed`, `STOP_FAILED`, the third named cause.
///
/// MARKED GUESS, hazard: the stop collects the unit (`CollectMode=inactive`), so a seal that fails after this stop and before its record is written finds the unit gone on retry and seals it as a lost exit. The release after the
/// record is then a no-op (`IdentityStop`: not loaded is released). The hang guard is three times the unit's own `TimeoutStopSec` (a guess, `GUARD_FACTOR`; a unit that reports no stop bound is given `UnitArgv.STOP_TIMEOUT_SECONDS`); it is only a guard, never an ordering.
/// The hazard above is C-398c's: the exit facts are written before the stop (`ExitFacts`, `Sealer`), so the retry of a seal killed after the stop seals the exit the unit had, not a lost one.
public record UnitSettle(UnitStop stop, Clock clock) {
    /// The stable name of the cause "the unit did not reach inactive or failed within the hang guard" (#392 types it).
    public static final String NOT_SETTLED = "unit did not reach inactive or failed within the hang guard";
    /// The stable name of the cause "the seal's stop of the parked unit failed or was refused" (identity mismatch, command failure, timeout; #392 types it).
    public static final String STOP_FAILED = "the seal's stop of the unit failed";
    /// MARKED GUESS: the hang guard is three times the unit's own `TimeoutStopSec` (read from the unit, `UnitStatus.Loaded.timeoutStop`): one for its stop to run, two of slack for the manager's own steps. Only a guard, never an ordering.
    public static final int GUARD_FACTOR = 3;

    public UnitSettle(UnitStop stop, Clock clock) {
        this.stop = stop;
        this.clock = clock;
        Components.nonNull(this);
    }

    public static UnitSettle unitSettle(UnitStop stop, Clock clock) {
        return new UnitSettle(stop, clock);
    }

    /// The unit did not settle inside the hang guard.
    public record NotSettled(String unit, String message) implements Cause {
        public NotSettled(String unit, String message) {
            this.unit = unit;
            this.message = message;
            Components.nonNull(this);
        }

        public static NotSettled notSettled(String unit, String state) {
            return new NotSettled(unit, NOT_SETTLED + ": " + unit + " is " + state);
        }
    }

    /// The seal's own stop of the parked unit failed or was refused (another ticket's or a newer run's unit is never stopped: `IdentityStop` refuses it); `reason` is the underlying cause's message.
    public record StopFailed(String unit, String message) implements Cause {
        public StopFailed(String unit, String message) {
            this.unit = unit;
            this.message = message;
            Components.nonNull(this);
        }

        public static StopFailed stopFailed(String unit, Cause reason) {
            return new StopFailed(unit, STOP_FAILED + ": " + unit + ": " + reason.message());
        }
    }

    /// Success once the unit is in its end state (stopped here when it was parked), `OwnSnapshot.Pending` while it is on its way there, `NotSettled` past the guard.
    public Result<Unit> settled(TicketId id, UnitStatus status) {
        return switch (status) {
            case UnitStatus.NotLoaded _ -> success(unit());
            case Loaded loaded -> settled(id, loaded);
        };
    }

    private Result<Unit> settled(TicketId id, Loaded loaded) {
        return switch (loaded.activeState()) {
            case "inactive", "failed" -> success(unit());
            case "active" -> parked(id, loaded);
            default -> waiting(loaded);
        };
    }

    /// Only a unit whose main process has already exited (`active`/`exited`) is stopped here; a still-running unit (`active`/`running`) is not the seal's to stop (its deadline and cancel have their own path) and is waited for.
    private Result<Unit> parked(TicketId id, Loaded loaded) {
        return "exited".equals(loaded.subState())
               ? stop.stop(id)
                     .fold(cause -> StopFailed.stopFailed(loaded.unit(),
                                                          cause)
                                              .<Unit> result(),
                           stopped -> success(unit()))
               : waiting(loaded);
    }

    /// A unit that reports no stop bound (`infinity`) is not waited for forever: every job unit is started with `TimeoutStopSec=` `UnitArgv.STOP_TIMEOUT_SECONDS`, so that is the bound assumed for it, and past three times it the unit is `NOT_SETTLED`.
    private boolean withinGuard(Loaded loaded) {
        var bound = loaded.timeoutStop().or(Duration.ofSeconds(UnitArgv.STOP_TIMEOUT_SECONDS));

        return loaded.execMainExit()
                     .map(ended -> clock.instant()
                                        .isBefore(ended.value().plus(bound.multipliedBy(GUARD_FACTOR))))
                     .or(false);
    }

    private Result<Unit> waiting(Loaded loaded) {
        return withinGuard(loaded)
               ? OwnSnapshot.Pending.pending(loaded.unit(),
                                             loaded.activeState() + "/" + loaded.subState())
                                    .<Unit> result()
               : NotSettled.notSettled(loaded.unit(),
                                       loaded.activeState() + "/" + loaded.subState())
                           .<Unit> result();
    }
}
