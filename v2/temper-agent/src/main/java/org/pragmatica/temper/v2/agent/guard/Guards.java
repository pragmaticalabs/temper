package org.pragmatica.temper.v2.agent.guard;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.guard.ArcGuard.ArcReading;
import org.pragmatica.temper.v2.agent.seam.DiskProbe;
import org.pragmatica.temper.v2.agent.seam.HostFiles;


/// AD2 and AD9: the ARC guard, the reserve guard and the disk guard, read together at every poll. A guard whose input cannot
/// be read fails the whole read: the poll loop (WP5) turns that into `H=0`, never into a quiet guard.
public sealed interface Guards {
    static Result<GuardReading> read(HostFiles files, DiskProbe disk, GuardTerms terms) {
        return ArcGuard.read(files).flatMap(arc -> assemble(files, disk, terms, arc));
    }

    private static Result<GuardReading> assemble(HostFiles files,
                                                 DiskProbe disk,
                                                 GuardTerms terms,
                                                 Option<ArcReading> arc) {
        return ReserveGuard.pinnedUncharged(files,
                                            arc.map(ArcReading::size).or(0L),
                                            terms)
                           .map(used -> reading(terms,
                                                arc,
                                                used,
                                                DiskGuard.free(disk, terms)));
    }

    private static GuardReading reading(GuardTerms terms, Option<ArcReading> arc, long used, long free) {
        var alarms = alarms(arc.map(reading -> ArcGuard.uncapped(reading, terms.arcCap())).or(false),
                            ReserveGuard.low(used, terms.reserve()));

        return GuardReading.guardReading(used,
                                         free,
                                         !alarms.isEmpty(),
                                         DiskGuard.low(free, terms.diskFloor()),
                                         alarms);
    }

    private static List<Alarm> alarms(boolean arcUncapped, boolean reserveLow) {
        return Stream.concat(arcUncapped
                             ? Stream.of(Alarm.ARC_UNCAPPED)
                             : Stream.<Alarm> empty(),
                             reserveLow
                             ? Stream.of(Alarm.RESERVE_LOW)
                             : Stream.<Alarm> empty())
                     .toList();
    }

    record unused() implements Guards {}
}
