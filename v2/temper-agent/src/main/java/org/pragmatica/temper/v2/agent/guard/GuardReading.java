package org.pragmatica.temper.v2.agent.guard;

import java.util.List;

import org.pragmatica.temper.v2.protocol.check.Components;


/// What the guards read at one poll: `reserveUsed` (= `pinned_uncharged`) and `diskFree` for the poll body, the local
/// `alarms`, `headroomZero` (`H=0`: an ARC or reserve alarm is open) and `refusesOffers` (the disk guard).
public record GuardReading(long reserveUsed,
                           long diskFree,
                           boolean headroomZero,
                           boolean refusesOffers,
                           List<Alarm> alarms) {
    public GuardReading(long reserveUsed,
                        long diskFree,
                        boolean headroomZero,
                        boolean refusesOffers,
                        List<Alarm> alarms) {
        alarms = List.copyOf(alarms);
        this.reserveUsed = reserveUsed;
        this.diskFree = diskFree;
        this.headroomZero = headroomZero;
        this.refusesOffers = refusesOffers;
        this.alarms = alarms;
        Components.nonNull(this);
    }

    public static GuardReading guardReading(long reserveUsed,
                                            long diskFree,
                                            boolean headroomZero,
                                            boolean refusesOffers,
                                            List<Alarm> alarms) {
        return new GuardReading(reserveUsed, diskFree, headroomZero, refusesOffers, alarms);
    }
}
