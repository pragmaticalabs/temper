package org.pragmatica.temper.v2.agent;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.source.SeedTails;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;

import org.junit.jupiter.api.Test;

import static org.pragmatica.temper.v2.agent.UnitFixture.SCRIPT;
import static org.pragmatica.temper.v2.agent.UnitFixture.UID;
import static org.assertj.core.api.Assertions.assertThat;


/// C-361: the read-only Maven seed tail a job's `job.sh` receives (`--maven-args`) is a total function of `spec.repo()`: Terra only for
/// `pragmaticalabs/temper`, the empty seed for everything else. Read at the argv level, what `job.sh` gets, not only at the table.
class SeedTailPerRepoTest {
    private static final String TAIL = "-Dmaven.repo.local.tail=";
    private static final String TERRA = "/srv/temper/m2-seed-terra";
    private static final String EMPTY = "/srv/temper/m2-seed-empty";
    private static final String OLD_SHARED_LINK = "/srv/temper/m2-seed";

    private static List<String> argvOf(String repo) {
        var layout = UnitArgv.Layout.layout("/state/ws", "/state/mirror", "/state/out", "/state/jobs");
        var offer = UnitFixture.offerOf(repo);

        return UnitArgv.unitArgv(UID, SCRIPT)
                       .unwrap()
                       .withLayout(layout)
                       .start(offer.id(),
                              offer.budget(),
                              offer.spec(),
                              Option.none())
                       .unwrap();
    }

    private static String mavenArgs(String repo) {
        var argv = argvOf(repo);

        return argv.get(argv.indexOf("--maven-args") + 1);
    }

    @Test
    void aTemperJobGetsTheTerraSeedAsItsTail() {
        assertThat(mavenArgs("pragmaticalabs/temper")).endsWith(" " + TAIL + TERRA);
    }

    @Test
    void aPragmaticaJobGetsTheEmptySeedAndNotTerra() {
        var args = mavenArgs("pragmaticalabs/pragmatica");

        assertThat(args).endsWith(" " + TAIL + EMPTY).doesNotContain("terra");
    }

    @Test
    void anUnknownRepoAnEmptyRepoAndACaseVariantAllGetTheEmptySeed() {
        for (var repo : List.of("someone/else",
                                "unknown",
                                "PragmaticaLabs/Temper",
                                "pragmaticalabs/Temper",
                                "pragmaticalabs/temper ",
                                "pragmaticalabs/temper/")) {
            assertThat(SeedTails.forRepo(repo)).as(repo).isEqualTo(EMPTY);
        }

        assertThat(SeedTails.forRepo("")).isEqualTo(EMPTY);
    }

    @Test
    void aCaseVariantReachesTheArgvWithTheEmptySeed() {
        assertThat(mavenArgs("PragmaticaLabs/Temper")).endsWith(" " + TAIL + EMPTY).doesNotContain("terra");
    }

    @Test
    void noArgvEverCarriesTheOldSharedLinkAsATail() {
        for (var repo : List.of("pragmaticalabs/temper",
                                "pragmaticalabs/pragmatica",
                                "unknown/repo",
                                "PragmaticaLabs/Temper")) {
            for (var token : argvOf(repo)) {
                assertThat(token).as(repo)
                          .doesNotContain(TAIL + OLD_SHARED_LINK + " ")
                          .doesNotEndWith(TAIL + OLD_SHARED_LINK);
            }
        }
    }
}
