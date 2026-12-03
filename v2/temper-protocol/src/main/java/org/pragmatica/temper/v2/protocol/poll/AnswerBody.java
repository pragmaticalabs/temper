package org.pragmatica.temper.v2.protocol.poll;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The controller's answer to a poll (§5.1). `epoch` is new only on the first poll or a readmit; `running` and `revoked` state
/// only ids the poll reported. Types of `budget` (seconds) and `source` (the sha256 of the bundle) are marked guesses.
public record AnswerBody(long answerSeq,
                         Option<Long> epoch,
                         List<Offer> offers,
                         List<TicketId> running,
                         List<TicketId> revoked,
                         List<TicketId> cancels,
                         List<TicketId> acks,
                         Option<Long> hCtlOverride,
                         Option<DesiredAgent> desiredAgent,
                         List<String> alarms) {
    public AnswerBody(long answerSeq,
                      Option<Long> epoch,
                      List<Offer> offers,
                      List<TicketId> running,
                      List<TicketId> revoked,
                      List<TicketId> cancels,
                      List<TicketId> acks,
                      Option<Long> hCtlOverride,
                      Option<DesiredAgent> desiredAgent,
                      List<String> alarms) {
        this.answerSeq = answerSeq;
        this.epoch = epoch;
        this.offers = offers;
        this.running = running;
        this.revoked = revoked;
        this.cancels = cancels;
        this.acks = acks;
        this.hCtlOverride = hCtlOverride;
        this.desiredAgent = desiredAgent;
        this.alarms = alarms;
        Components.nonNull(this);
    }

    public AnswerBody(long answerSeq,
                      Option<Long> epoch,
                      List<Offer> offers,
                      List<TicketId> running,
                      List<TicketId> revoked,
                      List<TicketId> cancels,
                      List<TicketId> acks,
                      Option<Long> hCtlOverride,
                      Option<DesiredAgent> desiredAgent,
                      List<String> alarms) {
        offers = List.copyOf(offers);
        running = List.copyOf(running);
        revoked = List.copyOf(revoked);
        cancels = List.copyOf(cancels);
        acks = List.copyOf(acks);
        alarms = List.copyOf(alarms);
        this.answerSeq = answerSeq;
        this.epoch = epoch;
        this.offers = offers;
        this.running = running;
        this.revoked = revoked;
        this.cancels = cancels;
        this.acks = acks;
        this.hCtlOverride = hCtlOverride;
        this.desiredAgent = desiredAgent;
        this.alarms = alarms;
        Components.nonNull(this);
    }

    public record Offer(TicketId id, long seq, Spec spec, long budget, UtcInstant deadline, String source) {
        public Offer(TicketId id, long seq, Spec spec, long budget, UtcInstant deadline, String source) {
            this.id = id;
            this.seq = seq;
            this.spec = spec;
            this.budget = budget;
            this.deadline = deadline;
            this.source = source;
            Components.nonNull(this);
        }

        public Offer(TicketId id, long seq, Spec spec, long budget, UtcInstant deadline, String source) {
            this.id = id;
            this.seq = seq;
            this.spec = spec;
            this.budget = budget;
            this.deadline = deadline;
            this.source = source;
            Components.nonNull(this);
        }

        public static Offer offer(TicketId id, long seq, Spec spec, long budget, UtcInstant deadline, String source) {
            return new Offer(id, seq, spec, budget, deadline, source);
        }
    }

    public record DesiredAgent(String sha, String sha256) {
        public DesiredAgent(String sha, String sha256) {
            this.sha = sha;
            this.sha256 = sha256;
            Components.nonNull(this);
        }

        public DesiredAgent(String sha, String sha256) {
            this.sha = sha;
            this.sha256 = sha256;
            Components.nonNull(this);
        }

        public static DesiredAgent desiredAgent(String sha, String sha256) {
            return new DesiredAgent(sha, sha256);
        }
    }
}
