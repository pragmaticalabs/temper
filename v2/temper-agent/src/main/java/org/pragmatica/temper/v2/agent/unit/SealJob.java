package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;


/// What a seal needs of the job book, given by the caller (the book is not the unit layer's): the record's own fields and whether the
/// run was isolated, and the exit of a ticket whose unit never ran (`unrun`, and `because` when the cause is known and goes into the record: its own cgroups, `own(r)`, are named from the id and that, `SealWindow`). The window baseline is the run's
/// `grant.json`'s, read by the window seam, never carried here.
public record SealJob(RecordBuilder builder, boolean isolated, Option<Exit> unrun, Option<Cause> because) {
    public SealJob(RecordBuilder builder, boolean isolated, Option<Exit> unrun, Option<Cause> because) {
        this.builder = builder;
        this.isolated = isolated;
        this.unrun = unrun;
        this.because = because;
        Components.nonNull(this);
    }

    public static SealJob sealJob(RecordBuilder builder, boolean isolated) {
        return new SealJob(builder, isolated, Option.none(), Option.none());
    }

    /// The job of a ticket whose unit was never started: its exit is `LOST(start-failed)`, whatever the unit says (it says nothing).
    public static SealJob startFailed(RecordBuilder builder, boolean isolated) {
        return new SealJob(builder,
                           isolated,
                           Option.some(Exit.Lost.lost(LostReason.START_FAILED)),
                           Option.none());
    }

    /// The job of a ticket whose workspace could not be prepared, so its unit was never started: its exit is the one `PrepareExits` gives the `cause`.
    public static SealJob unprepared(RecordBuilder builder, boolean isolated, Cause cause) {
        return new SealJob(builder,
                           isolated,
                           Option.some(PrepareExits.exitOf(cause)),
                           Option.some(cause));
    }

    /// The same job for a ticket whose archive failed twice (C-378): its exit is `LOST(archive-failed)`, the cause is the reason in the record's absent findings.
    public SealJob archiveFailed(Cause cause) {
        return new SealJob(builder,
                           isolated,
                           Option.some(Exit.Lost.lost(LostReason.ARCHIVE_FAILED)),
                           Option.some(cause));
    }

    /// The same job for a ticket whose exit facts are not those of its unit (C-398c): it seals as a unit that is gone (the exit the table gives it), the cause is the reason in the record's absent findings.
    public SealJob factsMismatch(Cause cause) {
        return new SealJob(builder, isolated, unrun, Option.some(cause));
    }
}
