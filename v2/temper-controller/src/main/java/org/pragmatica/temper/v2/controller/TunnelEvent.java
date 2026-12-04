package org.pragmatica.temper.v2.controller;

import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// The host's `tunnel_event` and `tunnel_event_at` (§3.2), posted by the tunnel unit on bigboy: `starting` from its
/// `ExecStartPre=`, `down(<result>)` from its `ExecStopPost=`. Nothing posts `up`: only a poll proves the forward (§5.3).
public record TunnelEvent(String text, UtcInstant at) {
    public static TunnelEvent tunnelEvent(String text, UtcInstant at) {
        return new TunnelEvent(text, at);
    }

    public static TunnelEvent starting(UtcInstant at) {
        return new TunnelEvent("starting", at);
    }

    public static TunnelEvent down(String result, UtcInstant at) {
        return new TunnelEvent("down(" + result + ")", at);
    }
}
