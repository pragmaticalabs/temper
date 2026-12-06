package org.pragmatica.temper.v2.agent.source;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;

class MavenArgsTest {
    @Test
    void theBuildRepositoryIsUnderTheWorkspaceAndTheSeedIsItsTail() {
        assertThat(MavenArgs.forWorkspace("/w/t1", Option.some("/seed")))
            .isEqualTo("-Dmaven.repo.local=/w/t1/.m2-local -Dmaven.repo.local.tail=/seed");
    }

    @Test
    void aTermsFreeSeedDefaultsToTheHostSeed() {
        assertThat(MavenArgs.forWorkspace("/w/t1", Option.none()))
            .isEqualTo("-Dmaven.repo.local=/w/t1/.m2-local -Dmaven.repo.local.tail=/srv/temper/m2-seed");
    }
}
