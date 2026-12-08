package org.pragmatica.temper.v2.agent.gc;

import java.time.Duration;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.utils.Causes;


/// An alarm the collection owes about a sealed record that is the only copy of a result (C-V2-GC-LIMITS (b)): `upload-overdue` once the controller has not stored it for [GcPlan#T_UPLOAD], and `result-lost`, a second and
/// distinct one, when the ticket is collected at [GcPlan#TICKET_LIFE] with the record still unstored.
public record GcAlarm(Kind kind, String ticket) {
    public enum Kind {
        UPLOAD_OVERDUE("upload-overdue",
                       "the sealed record has not been stored by the controller for " + GcPlan.T_UPLOAD
                      + " and is the only copy of the result"),
        RESULT_LOST("result-lost",
                    "the ticket is older than " + GcPlan.TICKET_LIFE
                   + " and collected with its sealed record never stored: the result is lost");
        private final String step;
        private final Cause cause;
        Kind(String step, String message) {
            this.step = step;
            this.cause = Causes.cause(message);
        }
        public String step() {
            return step;
        }
        public Cause cause() {
            return cause;
        }
    }

    public static GcAlarm gcAlarm(Kind kind, String ticket) {
        return new GcAlarm(kind, ticket);
    }
}
