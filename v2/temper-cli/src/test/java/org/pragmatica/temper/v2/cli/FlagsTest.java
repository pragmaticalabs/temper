package org.pragmatica.temper.v2.cli;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// A valued flag given twice has no one value: `Flags.parse` refuses it as usage (30) and names the flag, instead of silently
/// keeping the last (the wait verb read the first, the parser the last: two readers, two answers).
class FlagsTest {
    @Test
    void aRepeatedValuedFlag_isRefused_namingTheFlag() {
        var parsed = Flags.parse(List.of("--host", "a", "--host", "b"), Set.of("--host"), Set.of());

        assertThat(parsed.isFailure()).isTrue();
        String message = parsed.fold(cause -> cause.message(), _ -> "");

        assertThat(message).contains("--host").contains("more than once");
    }

    @Test
    void aSingleValuedFlag_stillParses() {
        var parsed = Flags.parse(List.of("--host", "a"), Set.of("--host"), Set.of()).unwrap();

        assertThat(parsed.value("--host").or("")).isEqualTo("a");
    }
}
