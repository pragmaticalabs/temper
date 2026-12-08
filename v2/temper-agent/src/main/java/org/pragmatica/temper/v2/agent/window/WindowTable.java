package org.pragmatica.temper.v2.agent.window;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas.RootChild;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;


/// AD5a's one verdict table (D852-872), first match wins. IK: a kill is explained by the nearest cgroup with its own limit that
/// raised `oom` in the window, and a kill no such cgroup explains is global. The table is the agent's half of the verdict; S1's
/// `WindowKills.lostReason()` is the other (a passing run's own outcome stands whatever the window says).
///
/// | # | Evidence | Value |
/// |---|----------|-------|
/// | 1 | `NRestarts` or `ActiveEnterTimestamp` of `temper-docker.service` changed | `docker-restart` |
/// | 2 | `V > sum k(X)`; or a root child with `dk > do`; or a kill beside `temper-docker.service` in its cgroup; or the journal line | `host-oom` |
/// | 3 | `exit = oom` and `dk(own) = 0` | `oomd` |
/// | 4 | `dk(dep) > 0` | `standing-oom` |
/// | 5 | `do_local(temper.slice) > 0` | `queue-oom` |
/// | 6 | `do(own) > 0` | `own` |
/// | 7 | nothing above | `other`, or `none` when nothing was killed anywhere |
public sealed interface WindowTable {
    static WindowKills window(WindowDeltas deltas, Exit exit) {
        return explained(deltas, exit).or(() -> remainder(deltas));
    }

    private static Option<WindowKills> explained(WindowDeltas deltas, Exit exit) {
        return dockerRestart(deltas).orElse(() -> globalKill(deltas))
                            .orElse(() -> oomd(deltas, exit))
                            .orElse(() -> limits(deltas));
    }

    private static Option<WindowKills> limits(WindowDeltas deltas) {
        return standing(deltas).orElse(() -> queue(deltas))
                       .orElse(() -> own(deltas));
    }

    private static Option<WindowKills> dockerRestart(WindowDeltas deltas) {
        return row(deltas.dockerRestarted(), WindowKills.DOCKER_RESTART);
    }

    /// The journal line is a tie-break: it adds this row (D837-838), nothing in the table removes it. A kill in the docker user
    /// service's cgroup that is not dockerd's own (a job container, or another unit beside it) is a kill that is not the run's own,
    /// so it reads here too (C-R1-OOM-ATTRIB; lapses with #256). A kill of dockerd itself stays row 4.
    private static Option<WindowKills> globalKill(WindowDeltas deltas) {
        return row(outrunsRootChildren(deltas) || killedWithoutLimitEvent(deltas) || killedBesideDocker(deltas) || deltas.journalGlobalKill(),
                   WindowKills.HOST_OOM);
    }

    private static boolean killedBesideDocker(WindowDeltas deltas) {
        return deltas.serviceOomKill() > deltas.depOomKill();
    }

    private static boolean outrunsRootChildren(WindowDeltas deltas) {
        return deltas.vmstatOomKill() > deltas.rootChildren()
                                              .stream()
                                              .mapToLong(RootChild::oomKill)
                                              .sum();
    }

    private static boolean killedWithoutLimitEvent(WindowDeltas deltas) {
        return deltas.rootChildren()
                     .stream()
                     .anyMatch(child -> child.oomKill() > child.oom());
    }

    private static Option<WindowKills> oomd(WindowDeltas deltas, Exit exit) {
        return row(exit instanceof Exit.Oom && deltas.ownOomKill() == 0, WindowKills.OOMD);
    }

    private static Option<WindowKills> standing(WindowDeltas deltas) {
        return row(deltas.depOomKill() > 0, WindowKills.STANDING_OOM);
    }

    private static Option<WindowKills> queue(WindowDeltas deltas) {
        return row(deltas.queueOomLocal() > 0, WindowKills.QUEUE_OOM);
    }

    private static Option<WindowKills> own(WindowDeltas deltas) {
        return row(deltas.ownOom() > 0, WindowKills.OWN);
    }

    /// Marked guess (facts G-e): the design names `other` or `none` without saying which; `none` when nothing was killed
    /// anywhere, `other` when a limit that is not the run's moved.
    private static WindowKills remainder(WindowDeltas deltas) {
        return nothingKilled(deltas)
               ? WindowKills.NONE
               : WindowKills.OTHER;
    }

    private static boolean nothingKilled(WindowDeltas deltas) {
        return deltas.vmstatOomKill() == 0
               && deltas.rootChildren()
                        .stream()
                        .allMatch(child -> child.oomKill() == 0 && child.oom() == 0);
    }

    private static Option<WindowKills> row(boolean explains, WindowKills value) {
        return explains
               ? some(value)
               : none();
    }

    record unused() implements WindowTable {}
}
