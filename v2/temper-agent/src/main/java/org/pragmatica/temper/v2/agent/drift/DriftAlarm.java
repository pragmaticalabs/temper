package org.pragmatica.temper.v2.agent.drift;

import org.pragmatica.temper.v2.protocol.wire.WireName;


/// The local alarms the drift guard raises (D1329-1331 names `partition-drift`; `foreign-in-queue` is D702's own name, see
/// the lane's facts GAP-1).
public enum DriftAlarm implements WireName {
    PARTITION_DRIFT("partition-drift"),
    FOREIGN_IN_QUEUE("foreign-in-queue");
    private final String text;
    DriftAlarm(String text) {
        this.text = text;
    }
    @Override
    public String text() {
        return text;
    }
}
