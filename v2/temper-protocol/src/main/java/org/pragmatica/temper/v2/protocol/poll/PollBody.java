package org.pragmatica.temper.v2.protocol.poll;

import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.Spec;


/// `POST /agent/v1/poll` (§5.1): the agent's whole state, every 5 s, so nothing is replayed. Unknown fields are ignored on
/// read (§5.1 versioning). The design names the fields, not their types: the types are marked guesses (`h`, `free`,
/// `diskFree`, `reserveUsed` and `partitions` in bytes or slots as the agent counts them). `pinnedResidue` is a byte count, never
/// below zero: D762 reads "free = H - book and pinned_residue in every poll" and no path list is in the design (S1.1, G3).
/// `kinds` (#550) names the job kinds this agent runs, by wire name: absent from an agent built before the field existed. They are texts and not `JobKind`s, so a
/// kind this controller does not know never fails the read of the whole poll (`Host.runs` reads them).
/// `mirrors` (#565) names the repositories (`owner/name`) this agent holds a usable mirror of. Absent, the agent does not know the field; an empty list says it
/// holds none. More than `MAX_MIRRORS` names, or one that is no repository name, refuses the poll.
/// `slot_free` (temper#624) is the room of the small slot in bytes, stated only while the answer switches the slot on; never below zero.
public record PollBody(long epoch,
                       String agentVersion,
                       String termsSha256,
                       long h,
                       long free,
                       long pinnedResidue,
                       long diskFree,
                       long reserveUsed,
                       Partitions partitions,
                       List<Accepted> accepted,
                       List<TicketId> held,
                       List<Refused> refused,
                       List<TicketId> unknown,
                       List<Sealed> sealed,
                       List<String> localAlarms,
                       Option<List<String>> kinds,
                       Option<List<String>> mirrors,
                       Option<Long> slotFree) {
    public static final int MAX_MIRRORS = 64;

    private static final Cause NEGATIVE_RESIDUE = Causes.cause("pinned_residue is a byte count and cannot be negative");

    private static final Cause NEGATIVE_SLOT = Causes.cause("slot_free is a byte count and cannot be negative");

    private static final Cause BAD_MIRRORS = Causes.cause("mirrors holds at most " + MAX_MIRRORS
                                                         + " names, each owner/name");

    public PollBody(long epoch,
                    String agentVersion,
                    String termsSha256,
                    long h,
                    long free,
                    long pinnedResidue,
                    long diskFree,
                    long reserveUsed,
                    Partitions partitions,
                    List<Accepted> accepted,
                    List<TicketId> held,
                    List<Refused> refused,
                    List<TicketId> unknown,
                    List<Sealed> sealed,
                    List<String> localAlarms,
                    Option<List<String>> kinds,
                    Option<List<String>> mirrors,
                    Option<Long> slotFree) {
        Verify.ensure(pinnedResidue, Verify.Is::nonNegative, NEGATIVE_RESIDUE).unwrap();
        Verify.ensure(mirrors, PollBody::mirrorsFit, BAD_MIRRORS).unwrap();
        Verify.ensure(slotFree, PollBody::slotFits, NEGATIVE_SLOT).unwrap();
        accepted = List.copyOf(accepted);
        held = List.copyOf(held);
        refused = List.copyOf(refused);
        unknown = List.copyOf(unknown);
        sealed = List.copyOf(sealed);
        localAlarms = List.copyOf(localAlarms);
        kinds = kinds.map(List::copyOf);
        mirrors = mirrors.map(List::copyOf);
        this.epoch = epoch;
        this.agentVersion = agentVersion;
        this.termsSha256 = termsSha256;
        this.h = h;
        this.free = free;
        this.pinnedResidue = pinnedResidue;
        this.diskFree = diskFree;
        this.reserveUsed = reserveUsed;
        this.partitions = partitions;
        this.accepted = accepted;
        this.held = held;
        this.refused = refused;
        this.unknown = unknown;
        this.sealed = sealed;
        this.localAlarms = localAlarms;
        this.kinds = kinds;
        this.mirrors = mirrors;
        this.slotFree = slotFree;
        Components.nonNull(this);
    }

    /// The poll of an agent that names no kinds and no mirrors: the shape every poll had before `kinds` (#550) and `mirrors` (#565).
    public PollBody(long epoch,
                    String agentVersion,
                    String termsSha256,
                    long h,
                    long free,
                    long pinnedResidue,
                    long diskFree,
                    long reserveUsed,
                    Partitions partitions,
                    List<Accepted> accepted,
                    List<TicketId> held,
                    List<Refused> refused,
                    List<TicketId> unknown,
                    List<Sealed> sealed,
                    List<String> localAlarms) {
        this(epoch,
             agentVersion,
             termsSha256,
             h,
             free,
             pinnedResidue,
             diskFree,
             reserveUsed,
             partitions,
             accepted,
             held,
             refused,
             unknown,
             sealed,
             localAlarms,
             Option.none(),
             Option.none(),
             Option.none());
    }

    /// This poll naming `running` as the kinds its agent runs.
    public PollBody withKinds(List<JobKind> running) {
        return new PollBody(epoch,
                            agentVersion,
                            termsSha256,
                            h,
                            free,
                            pinnedResidue,
                            diskFree,
                            reserveUsed,
                            partitions,
                            accepted,
                            held,
                            refused,
                            unknown,
                            sealed,
                            localAlarms,
                            Option.some(running.stream().map(JobKind::text).toList()),
                            mirrors,
                            slotFree);
    }

    /// This poll naming `held` as the repositories its agent holds a mirror of.
    public PollBody withMirrors(List<String> held) {
        return new PollBody(epoch,
                            agentVersion,
                            termsSha256,
                            h,
                            free,
                            pinnedResidue,
                            diskFree,
                            reserveUsed,
                            partitions,
                            accepted,
                            this.held,
                            refused,
                            unknown,
                            sealed,
                            localAlarms,
                            kinds,
                            Option.some(held),
                            slotFree);
    }

    /// This poll stating `room` bytes for the small slot, or, with none, stating nothing about it.
    public PollBody withSlotFree(Option<Long> room) {
        return new PollBody(epoch,
                            agentVersion,
                            termsSha256,
                            h,
                            free,
                            pinnedResidue,
                            diskFree,
                            reserveUsed,
                            partitions,
                            accepted,
                            held,
                            refused,
                            unknown,
                            sealed,
                            localAlarms,
                            kinds,
                            mirrors,
                            room);
    }

    private static boolean slotFits(Option<Long> room) {
        return room.filter(bytes -> bytes < 0)
                   .isEmpty();
    }

    private static boolean mirrorsFit(Option<List<String>> mirrors) {
        return mirrors.filter(names -> names.size() > MAX_MIRRORS || !names.stream()
                                                                           .allMatch(Spec::isRepository))
                      .isEmpty();
    }

    public record Partitions(long queue, long login, long standing) {
        public static Partitions partitions(long queue, long login, long standing) {
            return new Partitions(queue, login, standing);
        }
    }

    public record Accepted(TicketId id, long seq) {
        public Accepted(TicketId id, long seq) {
            this.id = id;
            this.seq = seq;
            Components.nonNull(this);
        }

        public static Accepted accepted(TicketId id, long seq) {
            return new Accepted(id, seq);
        }
    }

    public record Refused(TicketId id, String reason) {
        public Refused(TicketId id, String reason) {
            this.id = id;
            this.reason = reason;
            Components.nonNull(this);
        }

        public static Refused refused(TicketId id, String reason) {
            return new Refused(id, reason);
        }
    }

    public record Sealed(TicketId id, String hash) {
        public Sealed(TicketId id, String hash) {
            this.id = id;
            this.hash = hash;
            Components.nonNull(this);
        }

        public static Sealed sealed(TicketId id, String hash) {
            return new Sealed(id, hash);
        }
    }
}
