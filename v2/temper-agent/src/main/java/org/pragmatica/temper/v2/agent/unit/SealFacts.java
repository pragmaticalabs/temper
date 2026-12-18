package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.window.JobMemory;
import org.pragmatica.temper.v2.agent.window.Window;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// What the agent knows of one ended unit at seal, and nothing else: the exit (`ExitTable` over one `show`), the unit's own start
/// and end times (never the agent's clock), and the window closed by the end read (IK). The record's other fields are the job
/// book's and the assembly's (`RecordBuilder`). `memory` is the job cgroup's end readings (#470), absent figure by figure when not read.
public record SealFacts(Exit exit,
                        Option<UtcInstant> startedAt,
                        Option<UtcInstant> endedAt,
                        Window window,
                        JobMemory memory) {
    public SealFacts(Exit exit,
                     Option<UtcInstant> startedAt,
                     Option<UtcInstant> endedAt,
                     Window window,
                     JobMemory memory) {
        this.exit = exit;
        this.startedAt = startedAt;
        this.endedAt = endedAt;
        this.window = window;
        this.memory = memory;
        Components.nonNull(this);
    }

    public static SealFacts sealFacts(Exit exit,
                                      Option<UtcInstant> startedAt,
                                      Option<UtcInstant> endedAt,
                                      Window window,
                                      JobMemory memory) {
        return new SealFacts(exit, startedAt, endedAt, window, memory);
    }

    /// Facts of a unit whose cgroup readings were not taken (none read, so none claimed).
    public static SealFacts sealFacts(Exit exit,
                                      Option<UtcInstant> startedAt,
                                      Option<UtcInstant> endedAt,
                                      Window window) {
        return sealFacts(exit, startedAt, endedAt, window, JobMemory.absent());
    }
}
