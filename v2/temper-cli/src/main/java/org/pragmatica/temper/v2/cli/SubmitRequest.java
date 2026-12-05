package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;


/// The body of `POST /api/v1/tickets` as the controller reads it: the lane, the spec as written, the sha256 of the uploaded bundle,
/// an optional host pin and the agent version VR8's dedup key carries.
public record SubmitRequest(String lane, RawSpec spec, String source, Option<String> pin, String agentVersion) {
    public static SubmitRequest submitRequest(String lane,
                                              RawSpec spec,
                                              String source,
                                              Option<String> pin,
                                              String agentVersion) {
        return new SubmitRequest(lane, spec, source, pin, agentVersion);
    }
}
