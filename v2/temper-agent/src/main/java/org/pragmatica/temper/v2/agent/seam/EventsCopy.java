package org.pragmatica.temper.v2.agent.seam;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;


/// The command line a job unit's `ExecStopPost` runs to copy one of the unit's own cgroup files out of its cgroup before systemd removes it: `memory.events` (#354), and `memory.peak` and `memory.stat` (#470). It lives in the seam because it names a host path of the `HostPath`
/// table and checks text; the unit layer only places the line in the unit's properties.
public sealed interface EventsCopy {
    /// What systemd reads as one word of a command line without a quote, a specifier or an expansion: the only characters a copied path may hold.
    String PLAIN_PATH = "[A-Za-z0-9/._@:+-]+";

    /// `-/bin/cp -n <the cgroup's memory.events> <target>`; `-n` keeps the copy the job made itself as its last act (#577: after exit 0 the unit's cgroup is gone and this step sees a new empty one), the `-` makes a failed copy invisible to the unit's result. `none` for a cgroup name that is no cgroup name, or a path systemd would parse instead of pass.
    static Option<String> events(String cgroup, String target) {
        return command(HostPath.CGROUP_MEMORY_EVENTS, cgroup, target);
    }

    /// The same line for the cgroup's `memory.peak` (#470).
    static Option<String> peak(String cgroup, String target) {
        return command(HostPath.CGROUP_MEMORY_PEAK, cgroup, target);
    }

    /// The same line for the cgroup's `memory.stat` (#470).
    static Option<String> stat(String cgroup, String target) {
        return command(HostPath.CGROUP_MEMORY_STAT, cgroup, target);
    }

    private static Option<String> command(HostPath file, String cgroup, String target) {
        return file.in(cgroup)
                   .fold(_ -> Option.<String> none(),
                         source -> plain(source, target));
    }

    private static Option<String> plain(String source, String target) {
        return Result.all(word(source),
                          word(target))
                     .map((from, to) -> "-/bin/cp -n " + from + " " + to)
                     .fold(_ -> Option.<String> none(),
                           Option::some);
    }

    private static Result<String> word(String path) {
        return Verify.ensure(path, Verify.Is::matches, PLAIN_PATH, EventsCopy::notPlain);
    }

    private static Cause notPlain(String path) {
        return Causes.cause("Not a path systemd passes as one word: " + path);
    }

    record unused() implements EventsCopy {}
}
