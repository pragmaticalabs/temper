package org.pragmatica.temper.archfixtures;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.Alarm;
import org.pragmatica.temper.v2.controller.Alarms;
import org.pragmatica.temper.v2.controller.Fleet;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.ReadClock;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

/// Failure input: an alarm list served with no line written.
public final class ServesAlarmsPastTheGate {
    public List<Alarm> alarms(List<Ticket> tickets, Fleet fleet, Option<UtcInstant> started, List<HostName> terms, ReadClock clock) {
        return Alarms.list(tickets, fleet, started, terms, clock);
    }
}
