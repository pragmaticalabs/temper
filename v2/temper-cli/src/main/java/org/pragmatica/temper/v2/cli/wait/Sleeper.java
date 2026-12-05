package org.pragmatica.temper.v2.cli.wait;

import java.time.Duration;

import org.pragmatica.lang.Unit;


/// The wait's only way to let time pass: the real one sleeps, a test advances its fake clock and returns at once.
public interface Sleeper {
    Unit sleep(Duration duration);
}
