package org.pragmatica.temper.v2.agent;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.drift.DriftTerms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// `DriftTerms` carries counts the host is compared with, so a negative one is refused on every construction path (the same rule
/// as `GuardTerms`, one derived check, `ByteCounts`): the factory answers a `Cause` naming the component, a direct construction
/// is refused by an exception, and no component is left out of the check.
class DriftTermsTest {
    private static String refusal(Result<DriftTerms> result) {
        return result.fold(cause -> cause.message(), terms -> "accepted");
    }

    @Test
    void aNegativeQueueMaxIsRefusedNamingIt() {
        assertThat(refusal(DriftTerms.driftTerms(-1, 1, 1, 1, 1))).contains("DriftTerms.queueMax");
    }

    @Test
    void aNegativeLoginMaxIsRefusedNamingIt() {
        assertThat(refusal(DriftTerms.driftTerms(1, -1, 1, 1, 1))).contains("DriftTerms.loginMax");
    }

    @Test
    void aNegativeStandingMaxIsRefusedNamingIt() {
        assertThat(refusal(DriftTerms.driftTerms(1, 1, -1, 1, 1))).contains("DriftTerms.standingMax");
    }

    @Test
    void aNegativeMinFreeKbytesIsRefusedNamingIt() {
        assertThat(refusal(DriftTerms.driftTerms(1, 1, 1, -1, 1))).contains("DriftTerms.minFreeKbytes");
    }

    @Test
    void aNegativeWatermarkScaleFactorIsRefusedNamingIt() {
        assertThat(refusal(DriftTerms.driftTerms(1, 1, 1, 1, -1))).contains("DriftTerms.watermarkScaleFactor");
    }

    @Test
    void everyNegativeComponentIsNamedAtOnce() {
        assertThat(refusal(DriftTerms.driftTerms(-1, 1, -1, 1, -1))).contains("DriftTerms.queueMax")
                                                                    .contains("DriftTerms.standingMax")
                                                                    .contains("DriftTerms.watermarkScaleFactor");
    }

    @Test
    void zeroIsAccepted() {
        assertThat(DriftTerms.driftTerms(0, 0, 0, 0, 0).isSuccess()).isTrue();
    }

    @Test
    void aDirectConstructionWithANegativeComponentIsRefused() {
        assertThatThrownBy(() -> new DriftTerms(1, 1, 1, -1, 1)).hasMessageContaining("minFreeKbytes");
    }

    @Test
    void aDirectConstructionWithNonNegativeComponentsHoldsThem() {
        assertThat(new DriftTerms(1, 2, 3, 4, 5).standingMax()).isEqualTo(3);
    }
}
