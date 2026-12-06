package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// N3 (c), C-SSTART-SPLIT: the seal reads the unit through the manager that started it (the job uid's, `UnitArgv.manager()`), never
/// the agent's own. Fixture: a host on which the job's unit is known only under the user manager of the job uid (1001), as it is when
/// the agent runs as another uid; a `show` addressed to any other manager does not find the unit and fails. A seal that reads under the
/// agent's own manager fails here by assertion.
class SealReadsTheUnitUnderTheJobManagerTest {
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);

    @Test
    void aUnitThatLivesUnderTheJobUidManager_isSealedThroughThatManager(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED);

        var sealed = fixture.sealerOnlyUnder("1001").seal(fixture.job(false));

        assertThat(sealed.isSuccess()).isTrue();
        assertThat(fixture.written).hasSize(1);
    }

    @Test
    void aUnitThatLivesUnderAnotherManager_isNotFoundAndNothingIsWritten(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED);

        var sealed = fixture.sealerOnlyUnder("1002").seal(fixture.job(false));

        assertThat(sealed.isFailure()).isTrue();
        assertThat(fixture.written).isEmpty();
    }
}
