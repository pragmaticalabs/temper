package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;


/// The body of `POST /api/v1/tickets`, as the controller reads it (`Tickets.SubmitCommand`): the lane, the spec as written, the
/// sha256 of the uploaded bundle, an optional pin and the agent version VR8's key carries.
public record SubmitBody(String lane, RawSpec spec, String source, Option<String> pin, String agentVersion) {
    public static SubmitBody submitBody(String lane, RawSpec spec, String source, Option<String> pin, String agentVersion) {
        return new SubmitBody(lane, spec, source, pin, agentVersion);
    }
}
