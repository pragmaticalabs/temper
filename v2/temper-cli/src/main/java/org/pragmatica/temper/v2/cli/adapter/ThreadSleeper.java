package org.pragmatica.temper.v2.cli.adapter;

import java.time.Duration;

import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.wait.Sleeper;

import static org.pragmatica.lang.Unit.unit;


/// The production `Sleeper`: the calling thread sleeps. An interrupt ends the sleep early and is kept for the caller.
public enum ThreadSleeper implements Sleeper {
    REAL;
    @Override
    public Unit sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }

        return unit();
    }
}
