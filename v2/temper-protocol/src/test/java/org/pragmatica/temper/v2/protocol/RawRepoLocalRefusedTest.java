package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;

import static org.assertj.core.api.Assertions.assertThat;

/// VR4: `-Dmaven.repo.local=...` is refused (the per-ticket repo is the host's, TK4).
class RawRepoLocalRefusedTest {
    @Test
    void rawRepoLocal_isRefused() {
        var result = Spec.parse(Raw.build(List.of("verify", "-Dmaven.repo.local=/tmp/m2")), 64 * Raw.GIB);

        assertThat(result.isFailure()).isTrue();
        assertThat(((SpecError.Refused) result.fold(cause -> cause, spec -> null)).reason()).isEqualTo(RefusalReason.RAW_REPO_LOCAL);
    }

    @Test
    void otherSystemProperties_areAccepted() {
        assertThat(Spec.parse(Raw.build(List.of("verify", "-Dfoo=bar")), 64 * Raw.GIB).isSuccess()).isTrue();
    }
}
