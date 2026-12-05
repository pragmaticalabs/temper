package org.pragmatica.temper.v2.agent.adapter;

import java.time.Clock;


/// The one place in the agent's main code that reads the system clock (`HostReadGateTest` pins it): everything else takes a
/// `Clock`, so a test passes a fixed one.
public sealed interface HostClock {
    /// The host's clock, in UTC.
    static Clock system() {
        return Clock.systemUTC();
    }

    record unused() implements HostClock {}
}
