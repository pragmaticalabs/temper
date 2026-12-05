package org.pragmatica.temper.archfixtures;

import java.util.UUID;

/// Control (C-V211-MINT): a UUID drawn for something that is not a ticket id (the record writer's staging name) is green.
public final class DrawsAUuidForAStagingName {
    public String staging() {
        return "record.json." + UUID.randomUUID();
    }
}
