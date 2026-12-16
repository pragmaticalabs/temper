package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.wire.WireName;


/// What the docker probe found at the start of a ticket (#414, C-414-1): a container was started and removed (`passed`), the host could not
/// start one (`unavailable`, the #413 failure: the daemon answers and the runtime cannot place the container), or the probe could not be
/// judged because its image is not on the host (`infra`: the probe never pulls, so a missing image says nothing about the host's capability).
/// The text is one line, `<kind>` or `<kind>: <reason>`; it is the file `docker-probe` of the ticket's book directory.
public record ProbeOutcome(Kind kind, String reason) {
    private static final String SEPARATOR = ": ";
    private static final Fn1<Cause, String> UNKNOWN = Causes.forOneValue("Unknown docker probe outcome: %s");

    /// The three outcomes, by their wire text.
    public enum Kind implements WireName {
        PASSED("passed"),
        UNAVAILABLE("unavailable"),
        INFRA("infra");
        private final String text;
        Kind(String text) {
            this.text = text;
        }
        @Override
        public String text() {
            return text;
        }
    }

    public ProbeOutcome(Kind kind, String reason) {
        this.kind = kind;
        this.reason = reason;
        Components.nonNull(this);
    }

    public static ProbeOutcome probeOutcome(Kind kind, String reason) {
        return new ProbeOutcome(kind, reason);
    }

    public static ProbeOutcome passed() {
        return probeOutcome(Kind.PASSED, "");
    }

    public String text() {
        return reason.isEmpty()
               ? kind.text()
               : kind.text() + SEPARATOR + reason;
    }

    public static Result<ProbeOutcome> parse(String text) {
        var at = text.indexOf(SEPARATOR);
        var name = at < 0
                   ? text.strip()
                   : text.substring(0, at);
        var reason = at < 0
                     ? ""
                     : text.substring(at + SEPARATOR.length()).strip();

        return WireName.parse(Kind.values(),
                              name,
                              UNKNOWN)
                       .map(kind -> probeOutcome(kind, reason));
    }
}
