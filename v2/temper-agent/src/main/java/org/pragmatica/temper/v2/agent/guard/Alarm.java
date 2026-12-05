package org.pragmatica.temper.v2.agent.guard;

import org.pragmatica.temper.v2.protocol.wire.WireName;


/// The local alarms the agent raises, spelled as the design's alarm list (D1329-1331). `key-rejected` is the poll loop's (a `401`
/// is never retried silently; MARKED GUESS: the spelling, which the design's list does not carry). `upload-refused` is IB4's own
/// word: the controller refused a record upload (or it cannot be sent as it is), and the record stays in the buffer.
public enum Alarm implements WireName {
    ARC_UNCAPPED("arc-uncapped"),
    RESERVE_LOW("reserve-low"),
    KEY_REJECTED("key-rejected"),
    UPLOAD_REFUSED("upload-refused");
    private final String text;
    Alarm(String text) {
        this.text = text;
    }
    @Override
    public String text() {
        return text;
    }
}
