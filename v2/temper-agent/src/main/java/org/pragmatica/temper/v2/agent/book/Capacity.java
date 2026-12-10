package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;


/// What the host's memory files say at one poll, or that they could not be read. Liveness is not capacity: a poll that cannot read a cgroup file
/// is still a poll (the controller sees the host is there), and it says so (`Unknown`, listed as `headroom-unknown`) instead of not being sent.
/// An unknown headroom offers nothing: the poll carries `h = 0` and `free = 0`, and never the last good value (nothing is kept between polls).
public sealed interface Capacity {
    /// `standing` is `H`, the residue and the book (`Admission.standing`); `partitions` the pinned bytes of the three slices.
    record Known(Standing standing, Partitions partitions) implements Capacity {
        public static Known known(Standing standing, Partitions partitions) {
            return new Known(standing, partitions);
        }
    }

    /// The read that failed, whole: the poll carries its text as one local alarm so the operator who reads `temper hosts` sees why.
    record Unknown(Cause cause) implements Capacity {
        public static Unknown unknown(Cause cause) {
            return new Unknown(cause);
        }
    }

    /// Both reads at once: either failing makes the capacity unknown, never half of it.
    static Capacity read(Admission admission, Cgroups cgroups) {
        return Result.all(admission.standing(),
                          cgroups.partitions())
                     .map(Known::known)
                     .fold(Unknown::unknown, known -> known);
    }

    record unused() implements Capacity {}
}
