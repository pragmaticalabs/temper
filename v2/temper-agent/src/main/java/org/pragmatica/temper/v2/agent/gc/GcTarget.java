package org.pragmatica.temper.v2.agent.gc;

/// One thing the collector deletes: a directory `name` under one of the two directories of the agent's state the tickets own, `ws` and `tickets` (G15). The source mirror and the bundles are no
/// ticket's target: a mirror outlives every ticket (C-S4H-GC-POM item 1).
public sealed interface GcTarget {
    String directory();
    String name();

    record Workspace(String name) implements GcTarget {
        @Override
        public String directory() {
            return "ws";
        }
    }

    record TicketDir(String name) implements GcTarget {
        @Override
        public String directory() {
            return "tickets";
        }
    }
}
