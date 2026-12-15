package org.pragmatica.temper.v2.agent.source;

import java.util.Map;


/// The read-only Maven seed a job runs with as its repository tail, chosen by the repository the job builds (C-361). The table is total over the
/// spelling of `spec.repo()`: only the exact name `pragmaticalabs/temper` gets the Terra seed; every other string (pragmatica, an unknown name, a
/// case-variant, an empty string) gets the empty seed, so a build that leaves out `-am` cannot resolve stale sibling modules from a seed. The old shared
/// link `/srv/temper/m2-seed` is no job's tail. The Terra seed is made by the host provisioner, a link to `m2-seed-terra-<pin12>`.
public sealed interface SeedTails {
    String TERRA = "/srv/temper/m2-seed-terra";
    String EMPTY = "/srv/temper/m2-seed-empty";

    Map<String, String> BY_REPO = Map.of("pragmaticalabs/temper", TERRA);

    static String forRepo(String repo) {
        return BY_REPO.getOrDefault(repo, EMPTY);
    }

    record unused() implements SeedTails {}
}
