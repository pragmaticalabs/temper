package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;


/// The body of `POST /api/v1/tickets` as the controller reads it: the lane, the spec as written, the sha256 of the uploaded bundle and
/// an optional host pin, and for a run `prove` sends the parent lane it is sent for. It carries no agent version: VR8's dedup key takes the fleet's, which the controller stamps.
public record SubmitRequest(String lane, RawSpec spec, String source, Option<String> pin, Option<String> parent) {
    public static SubmitRequest submitRequest(String lane, RawSpec spec, String source, Option<String> pin) {
        return submitRequest(lane, spec, source, pin, Option.none());
    }

    public static SubmitRequest submitRequest(String lane,
                                              RawSpec spec,
                                              String source,
                                              Option<String> pin,
                                              Option<String> parent) {
        return new SubmitRequest(lane, spec, source, pin, parent);
    }
}
