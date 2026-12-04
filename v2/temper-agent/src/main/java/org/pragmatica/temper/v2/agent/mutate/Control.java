package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

public enum Control {
    GREEN,
    CONTROL_RED;

    public static Control of(OwnRun run, List<String> expect) {
        return GREEN;
    }
}
