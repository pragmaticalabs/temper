package org.pragmatica.temper.v2.agent.seam;

import java.util.Map;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// RED STUB (WP2 red-first): the `KEY=value` text of `systemctl show` for one unit; every reader fails until the code commit.
public record UnitProperties(Map<String, String> values) {
    private static final String WHAT = "systemctl show";

    public UnitProperties(Map<String, String> values) {
        this.values = Map.copyOf(values);
        Components.nonNull(this);
    }

    public static Result<UnitProperties> unitProperties(String output) {
        return HostError.Malformed.malformed(WHAT, "not implemented").result();
    }

    public Result<String> text(String key) {
        return HostError.Malformed.malformed(WHAT, "not implemented").result();
    }

    public Result<Integer> integer(String key) {
        return HostError.Malformed.malformed(WHAT, "not implemented").result();
    }

    public Result<Option<UtcInstant>> instant(String key) {
        return HostError.Malformed.malformed(WHAT, "not implemented").result();
    }
}
