package org.pragmatica.temper.v2.controller;

import java.util.regex.Pattern;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.controller.ControllerError.TunnelEventRefused;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// The host's `tunnel_event` and `tunnel_event_at` (§3.2), posted by the tunnel unit on bigboy: `starting` from its
/// `ExecStartPre=`, `down(<result>)` from its `ExecStopPost=`. Nothing posts `up`: only a poll proves the forward (§5.3).
public record TunnelEvent(String text, UtcInstant at) {
    /// The two wire values: `starting`, or `down(<result>)` where the result is a systemd `$SERVICE_RESULT` word (MARKED GUESS: a
    /// lower-case word of letters, digits and `-`, at most 32 characters; the design fixes the two forms, not the result's alphabet).
    private static final Pattern WIRE = Pattern.compile("\\A(?:starting|down\\([a-z][a-z0-9-]{0,31}\\))\\z");

    public static TunnelEvent tunnelEvent(String text, UtcInstant at) {
        return new TunnelEvent(text, at);
    }

    /// A tunnel post that is taken and not yet stamped: exactly `starting` or `down(<result>)`. `up` is no wire value (it is derived
    /// from a poll, never posted), so it is refused when the post is parsed, before any lock or write; the time is the controller's,
    /// read under the host row lock, and is added by [#at].
    public record Posting(String text) {
        public static Result<Posting> posting(String wire) {
            return Verify.ensure(wire, Verify.Is::matches, WIRE, TunnelEventRefused::tunnelEventRefused).map(Posting::new);
        }

        public TunnelEvent at(UtcInstant at) {
            return tunnelEvent(text, at);
        }
    }

    public static TunnelEvent starting(UtcInstant at) {
        return new TunnelEvent("starting", at);
    }

    public static TunnelEvent down(String result, UtcInstant at) {
        return new TunnelEvent("down(" + result + ")", at);
    }
}
