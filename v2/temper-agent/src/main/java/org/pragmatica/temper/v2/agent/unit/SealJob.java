package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.temper.v2.protocol.check.Components;


/// What a seal needs of the job book, given by the caller (the book is not the unit layer's): the record's own fields and whether the
/// run was isolated, whether it never started (its own cgroups, `own(r)`, are named from the id and that, `SealWindow`). The window baseline is the run's
/// `grant.json`'s, read by the window seam, never carried here.
public record SealJob(RecordBuilder builder, boolean isolated, boolean startFailed) {
    public SealJob(RecordBuilder builder, boolean isolated, boolean startFailed) {
        this.builder = builder;
        this.isolated = isolated;
        this.startFailed = startFailed;
        Components.nonNull(this);
    }

    public static SealJob sealJob(RecordBuilder builder, boolean isolated) {
        return new SealJob(builder, isolated, false);
    }

    /// The job of a ticket whose unit was never started: its exit is `LOST(start-failed)`, whatever the unit says (it says nothing).
    public static SealJob startFailed(RecordBuilder builder, boolean isolated) {
        return new SealJob(builder, isolated, true);
    }
}
