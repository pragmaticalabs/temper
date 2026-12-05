package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.temper.v2.protocol.check.Components;


/// What a seal needs of the job book, given by the caller (the book is not the unit layer's): the record's own fields and whether the
/// run was isolated (its own cgroups, `own(r)`, are named from the id and that, `SealWindow`). The window baseline is the run's
/// `grant.json`'s, read by the window seam, never carried here.
public record SealJob(RecordBuilder builder, boolean isolated) {
    public SealJob(RecordBuilder builder, boolean isolated) {
        this.builder = builder;
        this.isolated = isolated;
        Components.nonNull(this);
    }

    public static SealJob sealJob(RecordBuilder builder, boolean isolated) {
        return new SealJob(builder, isolated);
    }
}
