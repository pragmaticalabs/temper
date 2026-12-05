package org.pragmatica.temper.v2.cli.adapter;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.cli.Refusal;

import static org.assertj.core.api.Assertions.assertThat;

/// The production environment's configuration (MARKED GUESS: `TEMPER_URL`, `TEMPER_KEY`): a missing or blank url is usage (30),
/// a missing key is auth (31), both set builds the environment.
class WiringTest {
    @Test
    void environment_noUrl_isUsage() {
        assertThat(codeOf(Map.of("TEMPER_KEY", "k"))).isEqualTo(30);
        assertThat(codeOf(Map.of("TEMPER_URL", " ", "TEMPER_KEY", "k"))).isEqualTo(30);
    }

    @Test
    void environment_noKey_isAuth() {
        assertThat(codeOf(Map.of("TEMPER_URL", "http://localhost:1"))).isEqualTo(31);
    }

    @Test
    void environment_neither_isUsage_theUrlFirst() {
        assertThat(codeOf(Map.of())).isEqualTo(30);
    }

    @Test
    void environment_urlAndKey_buildsTheEnvironment() {
        assertThat(Wiring.environment(Map.of("TEMPER_URL", "http://localhost:1", "TEMPER_KEY", "k")::get).isSuccess()).isTrue();
    }

    private static int codeOf(Map<String, String> variables) {
        return Wiring.environment(variables::get).fold(cause -> ((Refusal) cause).code(), _ -> -1);
    }
}
