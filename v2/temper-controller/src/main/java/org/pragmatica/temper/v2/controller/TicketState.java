package org.pragmatica.temper.v2.controller;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// The controller's row state of a ticket (§3.1, the ticket table). `RUNNING(host-silent)` is not a state: it is derived on
/// read (IB5, `HostSilence`). A ticket the agent seals stays `Running` here until its record is ingested (IB4).
public sealed interface TicketState {
    /// The row's state as the audit column of a revocation writes it (§5.1).
    String text();

    /// `WAITING`; `refusal` is the reason of the last `refused[]` that returned the offer, open as `offer-refused` (§9) until
    /// the next offer.
    record Waiting(Option<String> refusal) implements TicketState {
        public static Waiting waiting() {
            return new Waiting(Option.none());
        }

        public static Waiting waitingAfterRefusal(String reason) {
            return new Waiting(Option.some(reason));
        }

        @Override
        public String text() {
            return "WAITING";
        }
    }

    /// `OFFERED(h, epoch, seq)`, made at `at`; `K` after it the offer returns to `WAITING` at any poll or read (IB3).
    record Offered(HostName host, long epoch, long seq, UtcInstant at) implements TicketState {
        public static Offered offered(HostName host, long epoch, long seq, UtcInstant at) {
            return new Offered(host, epoch, seq, at);
        }

        @Override
        public String text() {
            return "OFFERED(" + host.text() + ", " + epoch + ", " + seq + ")";
        }
    }

    /// `RUNNING(h, epoch)`: the lease. `cancelRequested` is the flag a `cancel` sets; the next answer lists the id in `cancels[]`.
    record Running(HostName host, long epoch, boolean cancelRequested) implements TicketState {
        public static Running running(HostName host, long epoch, boolean cancelRequested) {
            return new Running(host, epoch, cancelRequested);
        }

        @Override
        public String text() {
            return "RUNNING(" + host.text() + ", " + epoch + ")";
        }
    }

    /// `SEALED(<verdict>)` written by the controller: `REFUSED`, `CANCELLED`, `EXPIRED`, `LOST(agent-unknown | host-retired)`.
    record Sealed(Verdict verdict, UtcInstant at) implements TicketState {
        public static Sealed sealed(Verdict verdict, UtcInstant at) {
            return new Sealed(verdict, at);
        }

        @Override
        public String text() {
            return "SEALED(" + verdict.text() + ")";
        }
    }

    /// `INGESTED`: the lease holder's record is stored under `hash` (IB4); `at` is the controller's `ingested_at` (VR1).
    record Ingested(String hash, UtcInstant at) implements TicketState {
        public static Ingested ingested(String hash, UtcInstant at) {
            return new Ingested(hash, at);
        }

        @Override
        public String text() {
            return "INGESTED";
        }
    }
}
