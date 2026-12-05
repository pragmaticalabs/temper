package org.pragmatica.temper.v2.agent.drift;

import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn0;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostError.Absent;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;

import static org.pragmatica.lang.Result.success;


/// What the drift read makes of a read that ended `Absent` (the host answered no such file or directory). Every other failure
/// passes through untouched: only that one answer is turned into another, at the site that knows what it means.
sealed interface Absence {
    /// The read, or what `answer` makes of its `Absent` ending: a failure every member of which is `Absent` (a read of two files that
    /// are both gone fails with a composite of two, nested as deep as the reads that made it).
    static <T> Result<T> answered(Result<T> read, Fn0<Result<T>> answer) {
        return read.fold(cause -> answeredFailure(cause, answer), Result::success);
    }

    /// The read, or `whenGone` when the cgroup it read is gone. FER (degrade forward), earned by the kernel: it refuses to remove a
    /// cgroup that has children or processes, so ENOENT on a cgroup the walk listed is proof that nothing is in it now, and what
    /// it held a moment ago cannot be a difference any more. Pinned by `DriftVanishUnitTest`: a vanish is quiet, any other failed
    /// read of the same cgroup still fails the read, and a drift elsewhere is still found.
    static <T> Result<T> quiet(Result<T> read, T whenGone) {
        return answered(read, () -> success(whenGone));
    }

    /// The failure of a drift read: `Absent` is the answer of a read whose file may be missing (no ZFS, so no ARC files), and every
    /// input of the drift read is required, so no `Absent` is left among its causes for a consumer to read as "not there, carry on"
    /// (that would skip the guard). The failure stays a failure: only its kind changes, and its message keeps every member's.
    static Cause required(Cause cause) {
        return leaves(cause).anyMatch(Absent.class::isInstance)
               ? Unreadable.unreadable("the drift read", "an input is not there: " + cause.message())
               : cause;
    }

    /// The causes at the bottom of a failure: a composite (`Result.all`, `Result.allOf`) lists its members, which may be composites
    /// themselves, so the nesting is walked to the causes that are not one.
    private static Stream<Cause> leaves(Cause cause) {
        return cause.stream()
                    .flatMap(member -> below(cause, member));
    }

    private static Stream<Cause> below(Cause cause, Cause member) {
        return member == cause
               ? Stream.of(member)
               : leaves(member);
    }

    private static <T> Result<T> answeredFailure(Cause cause, Fn0<Result<T>> answer) {
        return cause.stream()
                    .allMatch(Absent.class::isInstance)
               ? answer.apply()
               : cause.result();
    }

    record unused() implements Absence {}
}
