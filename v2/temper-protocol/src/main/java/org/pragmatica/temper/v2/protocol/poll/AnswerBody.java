package org.pragmatica.temper.v2.protocol.poll;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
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
/// `H_ctl_override` is the operator's bound of `H`, in bytes: the lower of the two counts as `H`, for `overbook` too; absent, `H` alone decides.
/// `repos` is every repository the controller lists: the host fetches each it has no mirror of.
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
                         Option<Boolean> smallSlot,
                         List<Repo> repos) {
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
                      Option<Boolean> smallSlot,
                      List<Repo> repos) {
        Verify.ensure(overbookPercent, AnswerBody::overbookFits, BAD_OVERBOOK).unwrap();
        offers = List.copyOf(offers);
        running = List.copyOf(running);
        revoked = List.copyOf(revoked);
        cancels = List.copyOf(cancels);
        acks = List.copyOf(acks);
        alarms = List.copyOf(alarms);
        repos = List.copyOf(repos);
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
        this.repos = repos;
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
             Option.none(),
             List.of());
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
                              smallSlot,
                              repos);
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
                              on,
                              repos);
    }

    /// This answer listing `listed`.
    public AnswerBody withRepos(List<Repo> listed) {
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
                              smallSlot,
                              listed);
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

    /// A repository a build may name, and where a host fetches it from.
    public record Repo(String name, String url) {
        public Repo(String name, String url) {
            this.name = name;
            this.url = url;
            Components.nonNull(this);
        }

        private static final Pattern URL = Pattern.compile("^https://[A-Za-z0-9.-]+(:[0-9]{1,5})?/[A-Za-z0-9._~/-]+$");
        private static final Cause BAD_NAME = Causes.cause("a repository is named owner/name");

        private static final Cause BAD_URL = Causes.cause("a repository is fetched from an https address with no user, password or query");

        public static Repo repo(String name, String url) {
            return new Repo(name, url);
        }

        /// A repository whose name is a directory `owner/name` and nothing else, and whose address carries no credential:
        /// the controller answers it to every reader.
        public static Result<Repo> parsed(String name, String url) {
            return Result.all(Verify.ensure(name, Repo::isDirectory, BAD_NAME),
                              Verify.ensure(url,
                                            text -> URL.matcher(text).matches(),
                                            BAD_URL))
                         .map(Repo::new);
        }

        private static boolean isDirectory(String name) {
            return Spec.isRepository(name) && Stream.of(name.split("/")).noneMatch(part -> part.equals(".") || part.equals(".."));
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
