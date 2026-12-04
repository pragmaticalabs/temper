package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;
import java.util.stream.Stream;


/// The held start of a mutant's build (F5): the process the driver spawns is `sh` blocked on a `read` of its stdin, and only a
/// line from the driver lets it `exec` the build. Until then it has run none of the mutant's code and forked nothing, so
/// moving that one pid into `m-<mid>/` leaves no child behind in the old cgroup (cgroup v2 moves a process, never its
/// descendants; membership is inherited at fork). The build is passed as arguments, never as shell text.
public sealed interface Gate {
    List<String> HOLD = List.of("sh", "-c", "read -r _ && exec \"$@\"", "sh");

    static List<String> argv(List<String> build) {
        return Stream.concat(HOLD.stream(),
                             build.stream())
                     .toList();
    }

    record unused() implements Gate {}
}
