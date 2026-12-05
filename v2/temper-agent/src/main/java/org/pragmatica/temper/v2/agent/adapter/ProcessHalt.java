package org.pragmatica.temper.v2.agent.adapter;

import org.pragmatica.lang.Contract;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.entry.FaultPoint;

import static org.pragmatica.lang.Unit.unit;


/// The selected fault point's action: a kill-equivalent exit (`Runtime.halt`, no shutdown hooks, no flushing), which is what the
/// S3A kill matrix means by stopping the agent exactly there. MARKED GUESS: exit status 137, the shell's report of a SIGKILL.
public sealed interface ProcessHalt {
    int KILLED = 137;

    static Fn1<Unit, FaultPoint> halter() {
        return ProcessHalt::halt;
    }

    @Contract
    private static Unit halt(FaultPoint point) {
        Runtime.getRuntime().halt(KILLED);

        return unit();
    }

    record unused() implements ProcessHalt {}
}
