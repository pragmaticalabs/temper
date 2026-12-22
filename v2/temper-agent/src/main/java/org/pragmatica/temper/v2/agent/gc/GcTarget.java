package org.pragmatica.temper.v2.agent.gc;

/// One thing the collector deletes: a directory `name` under one of the four directories of the agent's state the tickets own, `out`, `jobs`, `ws` and `tickets` (G15, C-V213A F4: `out/<id>` is the unit's out directory). The source mirror and the bundles are no
/// ticket's target: a mirror outlives every ticket (C-S4H-GC-POM item 1).
public sealed interface GcTarget {
    String directory();
    String name();

    record Output(String name) implements GcTarget {
        @Override
        public String directory() {
            return "out";
        }
    }

    /// `jobs/<id>`: the job's own directories, its temp dir `tmp` (#471). Collected with the workspace, never before the unit that writes it can be gone.
    record JobDir(String name) implements GcTarget {
        @Override
        public String directory() {
            return "jobs";
        }
    }

    record Workspace(String name) implements GcTarget {
        @Override
        public String directory() {
            return "ws";
        }
    }

    /// `quarantine/<id>`: the record of a ticket the controller refused for good, kept [GcPlan#QUARANTINE_LIFE] (`Quarantine`).
    record Quarantine(String name) implements GcTarget {
        @Override
        public String directory() {
            return "quarantine";
        }
    }

    record TicketDir(String name) implements GcTarget {
        @Override
        public String directory() {
            return "tickets";
        }
    }
}
