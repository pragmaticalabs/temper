package org.pragmatica.temper.v2.protocol.poll;

import java.util.List;

import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.check.Components;


/// `POST /agent/v1/poll` (§5.1): the agent's whole state, every 5 s, so nothing is replayed. Unknown fields are ignored on
/// read (§5.1 versioning). The design names the fields, not their types: the types are marked guesses (`h`, `free`,
/// `diskFree`, `reserveUsed` and `partitions` in bytes or slots as the agent counts them; `pinnedResidue` the paths of
/// residue the agent keeps for a reader, §5.1).
public record PollBody(long epoch,
                       String agentVersion,
                       String termsSha256,
                       long h,
                       long free,
                       List<String> pinnedResidue,
                       long diskFree,
                       long reserveUsed,
                       Partitions partitions,
                       List<Accepted> accepted,
                       List<TicketId> held,
                       List<Refused> refused,
                       List<TicketId> unknown,
                       List<Sealed> sealed,
                       List<String> localAlarms) {
    public PollBody(long epoch,
                    String agentVersion,
                    String termsSha256,
                    long h,
                    long free,
                    List<String> pinnedResidue,
                    long diskFree,
                    long reserveUsed,
                    Partitions partitions,
                    List<Accepted> accepted,
                    List<TicketId> held,
                    List<Refused> refused,
                    List<TicketId> unknown,
                    List<Sealed> sealed,
                    List<String> localAlarms) {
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
        Components.nonNull(this);
    }

    public PollBody(long epoch,
                    String agentVersion,
                    String termsSha256,
                    long h,
                    long free,
                    List<String> pinnedResidue,
                    long diskFree,
                    long reserveUsed,
                    Partitions partitions,
                    List<Accepted> accepted,
                    List<TicketId> held,
                    List<Refused> refused,
                    List<TicketId> unknown,
                    List<Sealed> sealed,
                    List<String> localAlarms) {
        pinnedResidue = List.copyOf(pinnedResidue);
        accepted = List.copyOf(accepted);
        held = List.copyOf(held);
        refused = List.copyOf(refused);
        unknown = List.copyOf(unknown);
        sealed = List.copyOf(sealed);
        localAlarms = List.copyOf(localAlarms);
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
        Components.nonNull(this);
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
