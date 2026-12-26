package org.pragmatica.temper.v2.protocol.poll;

import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The controller's answer to a poll (§5.1). `epoch` is new only on the first poll or a readmit; `running` and `revoked` state
/// only ids the poll reported. Types of `budget` (seconds) and `source` (the sha256 of the bundle) are marked guesses.
/// `overbook_percent` (O-1224) is how far this host's bookings may pass `H`, in percent of `H`. Absent, bookings end at `H`; every answer to a host that is overbooked states it.
/// `small_slot` (temper#624) switches on the one extra slot for a small job: absent means off, and every answer states it anew.
/// An offer marked `slot` is for that slot.
public record AnswerBody(long answerSeq,
                         Option<Long> epoch,
                         List<Offer> offers,
                         List<TicketId> running,
                         List<TicketId> revoked,
                         List<TicketId> cancels,
                         List<TicketId> acks,
                         Option<Long> hCtlOverride,
                         Option<DesiredAgent> desiredAgent,
                         List<String> alarms,
                         Option<Integer> overbookPercent,
                         Option<Boolean> smallSlot) {
    public static final int MIN_OVERBOOK = 100;
    public static final int MAX_OVERBOOK = 175;

    private static final Cause BAD_OVERBOOK = Causes.cause("overbook_percent is " + MIN_OVERBOOK + " to " + MAX_OVERBOOK);

    public AnswerBody(long answerSeq,
                      Option<Long> epoch,
                      List<Offer> offers,
                      List<TicketId> running,
                      List<TicketId> revoked,
                      List<TicketId> cancels,
                      List<TicketId> acks,
                      Option<Long> hCtlOverride,
                      Option<DesiredAgent> desiredAgent,
                      List<String> alarms,
                      Option<Integer> overbookPercent,
                      Option<Boolean> smallSlot) {
        Verify.ensure(overbookPercent, AnswerBody::overbookFits, BAD_OVERBOOK).unwrap();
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
        this.overbookPercent = overbookPercent;
        this.smallSlot = smallSlot;
        Components.nonNull(this);
    }

    /// The answer to a host that is not overbooked: the shape every answer had before `overbook_percent`.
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
        this(answerSeq,
             epoch,
             offers,
             running,
             revoked,
             cancels,
             acks,
             hCtlOverride,
             desiredAgent,
             alarms,
             Option.none(),
             Option.none());
    }

    /// This answer to a host whose bookings may reach `percent` of its `H`, or, with none, to one whose bookings end at `H`.
    public AnswerBody withOverbook(Option<Integer> percent) {
        return new AnswerBody(answerSeq,
                              epoch,
                              offers,
                              running,
                              revoked,
                              cancels,
                              acks,
                              hCtlOverride,
                              desiredAgent,
                              alarms,
                              percent,
                              smallSlot);
    }

    /// This answer switching the small slot on, or, with none, leaving it off.
    public AnswerBody withSmallSlot(Option<Boolean> on) {
        return new AnswerBody(answerSeq,
                              epoch,
                              offers,
                              running,
                              revoked,
                              cancels,
                              acks,
                              hCtlOverride,
                              desiredAgent,
                              alarms,
                              overbookPercent,
                              on);
    }

    private static boolean overbookFits(Option<Integer> percent) {
        return percent.filter(value -> value < MIN_OVERBOOK || value > MAX_OVERBOOK)
                      .isEmpty();
    }

    public record Offer(TicketId id,
                        long seq,
                        Spec spec,
                        long budget,
                        UtcInstant deadline,
                        String source,
                        Option<Boolean> slot) {
        public Offer(TicketId id,
                     long seq,
                     Spec spec,
                     long budget,
                     UtcInstant deadline,
                     String source,
                     Option<Boolean> slot) {
            this.id = id;
            this.seq = seq;
            this.spec = spec;
            this.budget = budget;
            this.deadline = deadline;
            this.source = source;
            this.slot = slot;
            Components.nonNull(this);
        }

        public static Offer offer(TicketId id, long seq, Spec spec, long budget, UtcInstant deadline, String source) {
            return new Offer(id, seq, spec, budget, deadline, source, Option.none());
        }

        /// This offer marked as one for the small slot, or, with none, as an ordinary one.
        public Offer withSlot(Option<Boolean> marked) {
            return new Offer(id, seq, spec, budget, deadline, source, marked);
        }
    }

    public record DesiredAgent(String sha, String sha256) {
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
