package org.pragmatica.temper.v2.protocol;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;

import static org.assertj.core.api.Assertions.assertThat;

/// VR3: `missing = expected - reported` (rule 8) and `drift = reported - expected` (information): each is one direction.
class ManifestDriftTest {
    private final ManifestResult manifest = ManifestResult.manifestResult(Set.of("A", "B"), Set.of("B", "C"));

    @Test
    void missing_isExpectedMinusReported() {
        assertThat(manifest.missing()).containsExactly("A");
    }

    @Test
    void drift_isReportedMinusExpected() {
        assertThat(manifest.drift()).containsExactly("C");
    }
}
