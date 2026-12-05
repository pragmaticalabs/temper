package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;


/// The body of `POST /api/v1/tickets`, as the controller reads it (`Tickets.SubmitCommand`): the lane, the spec as written, the
/// sha256 of the uploaded bundle and an optional pin.
public record SubmitBody(String lane, RawSpec spec, String source, Option<String> pin) {
    public static SubmitBody submitBody(String lane, RawSpec spec, String source, Option<String> pin) {
        return new SubmitBody(lane, spec, source, pin);
    }
}
