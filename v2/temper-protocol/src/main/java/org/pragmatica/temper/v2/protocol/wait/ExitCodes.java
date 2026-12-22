package org.pragmatica.temper.v2.protocol.wait;

import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// §10.2: one exit code per meaning. `exitCode(Verdict)` maps a verdict onto its `WaitOutcome` and takes that outcome's code,
/// so the table has one place; `RUNNING(host-silent)` has a code only as the outcome of a wait whose deadline passed, `24`.
public sealed interface ExitCodes {
    /// Usage (30), auth (31), protocol (32) and a gate NO (40) are CLI codes; a wait that ends on 30, 31 or 32 yields those as its
    /// outcomes too, so its result file carries them (F3: the result file is the contract of every exit). A verdict never maps to them.
    int USAGE = 30;
    int AUTH = 31;
    int PROTOCOL = 32;
    int GATE_NO = 40;

    static int exitCode(WaitOutcome outcome) {
        return switch (outcome) {
            case OK -> 0;
            case FAILED -> 10;
            case EMPTY -> 11;
            case REFUSED -> MutateBlock.PREFLIGHT_REFUSED_RC;
            case CANCELLED -> 13;
            case LOST -> 14;
            case INCOMPLETE -> 15;
            case CONTROL_RED -> MutateBlock.CONTROL_RED_RC;
            case DEADLINE -> 20;
            case UNREACH -> 21;
            case ORPHANED -> 22;
            case EJECTED -> 23;
            case HOST_SILENT -> 24;
            case OVERDUE -> 25;
            case PROTOCOL -> PROTOCOL;
            case USAGE -> USAGE;
            case AUTH -> AUTH;
        };
    }

    static int exitCode(Verdict verdict) {
        return exitCode(outcomeOf(verdict));
    }

    static WaitOutcome outcomeOf(Verdict verdict) {
        return switch (verdict) {
            case Verdict.Passed _ -> WaitOutcome.OK;
            case Verdict.Failed failed -> failed.kind() == FailureKind.CONTROL_RED
                                          ? WaitOutcome.CONTROL_RED
                                          : WaitOutcome.FAILED;
            case Verdict.Empty _ -> WaitOutcome.EMPTY;
            case Verdict.Refused _ -> WaitOutcome.REFUSED;
            case Verdict.Cancelled _, Verdict.Expired _ -> WaitOutcome.CANCELLED;
            case Verdict.Lost _ -> WaitOutcome.LOST;
            case Verdict.Undecided _ -> WaitOutcome.INCOMPLETE;
            case Verdict.Running _ -> WaitOutcome.HOST_SILENT;
            case Verdict.Overdue _ -> WaitOutcome.OVERDUE;
        };
    }

    record unused() implements ExitCodes {}
}
