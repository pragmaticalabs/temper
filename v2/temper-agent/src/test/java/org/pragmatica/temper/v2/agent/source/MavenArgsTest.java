package org.pragmatica.temper.v2.agent.source;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MavenArgsTest {
    @Test
    void theBuildRepositoryIsUnderTheWorkspaceAndTheSeedIsItsTail() {
        assertThat(MavenArgs.forWorkspace("/w/t1", "/seed"))
            .isEqualTo("-Dmaven.repo.local=/w/t1/.m2-local -Dmaven.repo.local.tail=/seed");
    }
}
