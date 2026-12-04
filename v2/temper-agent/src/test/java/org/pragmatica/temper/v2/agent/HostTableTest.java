package org.pragmatica.temper.v2.agent;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.Grammar.Unit;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostTable.Figure;

import static org.assertj.core.api.Assertions.assertThat;

/// A table read against its grammar answers for a key in the key's own unit, and a key it does not hold is unreadable.
class HostTableTest {
    private static final HostTable TABLE = HostTable.hostTable("t",
                                                               Map.of("bytes",
                                                                      Figure.figure(2048, Unit.KILOBYTES),
                                                                      "count",
                                                                      Figure.figure(7, Unit.NONE),
                                                                      "t",
                                                                      Figure.figure(5, Unit.NONE)));

    private static String message(Result<?> result) {
        return result.fold(cause -> cause.message(), value -> "success " + value);
    }

    @Test
    void aKeyTheTableLacksIsUnreadableNotZero() {
        assertThat(message(TABLE.plain("absent"))).isEqualTo("Cannot read t: no field absent, the read is cut short");
        assertThat(message(TABLE.bytes("absent"))).startsWith("Cannot read t");
    }

    @Test
    void aFigureIsAskedForInItsOwnUnit() {
        assertThat(TABLE.bytes("bytes").unwrap()).isEqualTo(2048L);
        assertThat(TABLE.plain("count").unwrap()).isEqualTo(7L);
        assertThat(message(TABLE.plain("bytes"))).isEqualTo("Malformed t: bytes is KILOBYTES, not NONE");
        assertThat(message(TABLE.bytes("count"))).isEqualTo("Malformed t: count is NONE, not KILOBYTES");
    }

    @Test
    void theOneFigureOfAOneNumberFileIsTheKeyNamedByTheFile() {
        assertThat(TABLE.number().unwrap()).isEqualTo(5L);
    }

    @Test
    void aTableOfFixedFiguresHoldsNoTokensAndNoKeyReadsAsTokens() {
        assertThat(TABLE.lists()).isEmpty();
        assertThat(TABLE.tokens("bytes").isFailure()).isTrue();
        assertThat(TABLE.tokens("absent").isFailure()).isTrue();
    }
}
