package org.pragmatica.temper.v2.agent.seam;

import java.util.LinkedHashMap;
import java.util.Map;

import org.pragmatica.temper.v2.protocol.check.Components;


/// The environment a command runs under (C-S4H-GC-POM-2 item 2): set through `ProcessBuilder.environment()` by the runner, never by a program placed in front of the command (argv[0] `env` runs anything). `added` leaves the
/// agent's own environment as it is and sets the variables over it (a user manager is addressed by `XDG_RUNTIME_DIR`); `only` is the whole environment and nothing else (git, so no inherited `GIT_DIR`, `HOME` or
/// `GIT_CONFIG_*` reaches it).
public record Environment(Map<String, String> variables, boolean exact) {
    public Environment(Map<String, String> variables, boolean exact) {
        this.variables = Map.copyOf(variables);
        this.exact = exact;
        Components.nonNull(this);
    }

    public static Environment environment(Map<String, String> variables, boolean exact) {
        return new Environment(variables, exact);
    }

    public static Environment added(Map<String, String> variables) {
        return environment(variables, false);
    }

    public static Environment only(Map<String, String> variables) {
        return environment(variables, true);
    }

    /// This one with `name` set to `value`, as exact as it was.
    public Environment with(String name, String value) {
        var merged = new LinkedHashMap<String, String>(variables);

        merged.put(name, value);

        return environment(merged, exact);
    }

    /// The environment of the child, given the one the agent has: this one's variables over it, or alone when `exact`.
    public Map<String, String> over(Map<String, String> inherited) {
        var child = new LinkedHashMap<String, String>(exact
                                                      ? Map.<String, String> of()
                                                      : inherited);

        child.putAll(variables);

        return child;
    }
}
