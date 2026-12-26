package org.pragmatica.temper.v2.controller;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.StoredVerdict;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// The controller's row state of a ticket (§3.1, the ticket table). `RUNNING(host-silent)` is not a state: it is derived on
/// read (IB5, `HostSilence`). A ticket the agent seals stays `Running` here until its record is ingested (IB4).
public sealed interface TicketState {
    /// The row's state as the audit column of a revocation writes it (§5.1).
    String text();

    /// `WAITING`; `refusal` is the reason of the last `refused[]` that returned the offer, open as `offer-refused` (§9) until
    /// the next offer. `since` is `eligible_since` of a ticket that RETURNED to `WAITING` (a refused or lapsed offer): the time from which it is
    /// eligible again; absent for a ticket that has not left the queue, whose eligibility starts at its submit time (C-V277-R1).
    record Waiting(Option<String> refusal, Option<UtcInstant> since) implements TicketState {
        public static Waiting waiting() {
            return new Waiting(Option.none(), Option.none());
        }

        public static Waiting waiting(Option<String> refusal, Option<UtcInstant> since) {
            return new Waiting(refusal, since);
        }

        public static Waiting waitingSince(UtcInstant at) {
            return new Waiting(Option.none(), Option.some(at));
        }

        public static Waiting waitingAfterRefusal(String reason, UtcInstant at) {
            return new Waiting(Option.some(reason), Option.some(at));
        }

        @Override
        public String text() {
            return "WAITING";
        }
    }

    /// `OFFERED(h, epoch, seq)`, made at `at`; `K` after it the offer returns to `WAITING` at any poll or read (IB3).
    /// `slot` (temper#624): the offer is for the host's small slot.
    record Offered(HostName host, long epoch, long seq, UtcInstant at, boolean slot) implements TicketState {
        public static Offered offered(HostName host, long epoch, long seq, UtcInstant at) {
            return new Offered(host, epoch, seq, at, false);
        }

        public static Offered offered(HostName host, long epoch, long seq, UtcInstant at, boolean slot) {
            return new Offered(host, epoch, seq, at, slot);
        }

        @Override
        public String text() {
            return "OFFERED(" + host.text() + ", " + epoch + ", " + seq + ")";
        }
    }

    /// `RUNNING(h, epoch)`: the lease. `cancelRequested` is the flag a `cancel` sets; the next answer lists the id in `cancels[]`.
    /// `since` is the controller's time of the accept that made the row RUNNING (#329: the backstop counts the run deadline from it); none for a row stored before
    /// the field existed, which the first poll of its host that reads it gives its first-seen time (`Ticket.firstSeenOn`).
    /// `slot` (temper#624): the job holds the host's small slot.
    record Running(HostName host, long epoch, boolean cancelRequested, Option<UtcInstant> since, boolean slot) implements TicketState {
        public static Running running(HostName host, long epoch, boolean cancelRequested, Option<UtcInstant> since) {
            return new Running(host, epoch, cancelRequested, since, false);
        }

        public static Running running(HostName host,
                                      long epoch,
                                      boolean cancelRequested,
                                      Option<UtcInstant> since,
                                      boolean slot) {
            return new Running(host, epoch, cancelRequested, since, slot);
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

    /// `INGESTED`: the lease holder's record is stored under `hash` (IB4); `at` is the controller's `ingested_at` (VR1). `stored` is the verdict sealed at the upload with
    /// the rules version it was derived under (#445, #461): what a read serves, never re-derived under a newer table. Absent only for a row written before the seal was
    /// stored: its verdict is derived on read (MARKED GUESS: the version such a row was sealed under is not recorded, so no stored verdict is invented for it).
    record Ingested(String hash, UtcInstant at, Option<StoredVerdict> stored) implements TicketState {
        public static Ingested ingested(String hash, UtcInstant at) {
            return new Ingested(hash, at, Option.none());
        }

        public static Ingested ingested(String hash, UtcInstant at, StoredVerdict stored) {
            return new Ingested(hash, at, Option.some(stored));
        }

        public static Ingested ingested(String hash, UtcInstant at, Option<StoredVerdict> stored) {
            return new Ingested(hash, at, stored);
        }

        @Override
        public String text() {
            return "INGESTED";
        }
    }
}
