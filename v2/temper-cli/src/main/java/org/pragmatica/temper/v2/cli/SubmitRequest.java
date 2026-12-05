package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;


/// The body of `POST /api/v1/tickets` as the controller reads it: the lane, the spec as written, the sha256 of the uploaded bundle and
/// an optional host pin. It carries no agent version: VR8's dedup key takes the fleet's, which the controller stamps.
public record SubmitRequest(String lane, RawSpec spec, String source, Option<String> pin) {
    public static SubmitRequest submitRequest(String lane, RawSpec spec, String source, Option<String> pin) {
        return new SubmitRequest(lane, spec, source, pin);
    }
}
