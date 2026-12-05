package org.pragmatica.temper.v2.agent.drift;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.temper.v2.protocol.check.Components;


/// What the drift guard read at one poll. `differences` names each place the host differs from its terms; any one sets `H=0`
/// and raises `partition-drift`. `foreign` names the children of `temper.slice` that are none of the v2 party's: counted and
/// alarmed (`foreign-in-queue`), never removed, and not drift (they sit in the residue, which is safe).
public record DriftReading(List<String> differences, List<String> foreign) {
    public DriftReading(List<String> differences, List<String> foreign) {
        differences = List.copyOf(differences);
        foreign = List.copyOf(foreign);
        this.differences = differences;
        this.foreign = foreign;
        Components.nonNull(this);
    }

    public static DriftReading driftReading(List<String> differences, List<String> foreign) {
        return new DriftReading(differences, foreign);
    }

    /// `H=0`: the host is not what the terms say.
    public boolean headroomZero() {
        return ! differences.isEmpty();
    }

    public int foreignCount() {
        return foreign.size();
    }

    public List<DriftAlarm> alarms() {
        return Stream.concat(differences.isEmpty()
                             ? Stream.<DriftAlarm> empty()
                             : Stream.of(DriftAlarm.PARTITION_DRIFT),
                             foreign.isEmpty()
                             ? Stream.<DriftAlarm> empty()
                             : Stream.of(DriftAlarm.FOREIGN_IN_QUEUE))
                     .toList();
    }
}
