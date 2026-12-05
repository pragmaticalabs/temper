package org.pragmatica.temper.v2.cli;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// WP1: `--version` answers one line and 0; anything else the CLI does not serve is a usage refusal, 30 (§10.2), with the reason on stderr.
class CliDispatchTest {
    @Test
    void version_isOneLineAndExitZero() {
        var answer = Cli.run(List.of("--version"));

        assertThat(answer.code()).isZero();
        assertThat(answer.out()).isEqualTo(Cli.VERSION + "\n");
        assertThat(answer.err()).isEmpty();
    }

    @Test
    void noArguments_isUsage() {
        var answer = Cli.run(List.of());

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.out()).isEmpty();
        assertThat(answer.err()).contains("usage");
    }

    @Test
    void unknownVerb_isUsageAndNamesTheVerb() {
        var answer = Cli.run(List.of("frobnicate"));

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.out()).isEmpty();
        assertThat(answer.err()).contains("frobnicate");
    }
}
