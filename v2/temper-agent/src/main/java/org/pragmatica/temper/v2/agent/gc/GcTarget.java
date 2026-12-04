package org.pragmatica.temper.v2.agent.gc;

/// One thing the collector deletes: a directory `name` under one of the three directories of the agent's root (G15).
public sealed interface GcTarget {
    String directory();
    String name();

    record Workspace(String name) implements GcTarget {
        @Override
        public String directory() {
            return "workspaces";
        }
    }

    record TicketDir(String name) implements GcTarget {
        @Override
        public String directory() {
            return "tickets";
        }
    }

    record Bundle(String name) implements GcTarget {
        @Override
        public String directory() {
            return "bundles";
        }
    }
}
