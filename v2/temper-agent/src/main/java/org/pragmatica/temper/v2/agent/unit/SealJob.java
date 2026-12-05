package org.pragmatica.temper.v2.agent.unit;

import java.util.List;

import org.pragmatica.temper.v2.agent.window.WindowSample;
import org.pragmatica.temper.v2.protocol.check.Components;


/// What a seal needs of the job book, given by the caller (the book is not the unit layer's): the record's own fields, the window
/// baseline written into `grant.json` at grant, and the run's own cgroups (`own(r)`).
public record SealJob(RecordBuilder builder, WindowSample baseline, List<String> own) {
    public SealJob(RecordBuilder builder, WindowSample baseline, List<String> own) {
        this.builder = builder;
        this.baseline = baseline;
        this.own = own;
        Components.nonNull(this);
    }

    public static SealJob sealJob(RecordBuilder builder, WindowSample baseline, List<String> own) {
        return new SealJob(builder, baseline, own);
    }
}
