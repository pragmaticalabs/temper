package org.pragmatica.temper.v2.protocol.poll;

import java.util.List;

import org.pragmatica.temper.v2.protocol.record.TicketId;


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
    public PollBody {
        pinnedResidue = List.copyOf(pinnedResidue);
        accepted = List.copyOf(accepted);
        held = List.copyOf(held);
        refused = List.copyOf(refused);
        unknown = List.copyOf(unknown);
        sealed = List.copyOf(sealed);
        localAlarms = List.copyOf(localAlarms);
    }

    public record Partitions(long queue, long login, long standing) {
        public static Partitions partitions(long queue, long login, long standing) {
            return new Partitions(queue, login, standing);
        }
    }

    public record Accepted(TicketId id, long seq) {
        public static Accepted accepted(TicketId id, long seq) {
            return new Accepted(id, seq);
        }
    }

    public record Refused(TicketId id, String reason) {
        public static Refused refused(TicketId id, String reason) {
            return new Refused(id, reason);
        }
    }

    public record Sealed(TicketId id, String hash) {
        public static Sealed sealed(TicketId id, String hash) {
            return new Sealed(id, hash);
        }
    }
}
