package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.pragmatica.temper.v2.protocol.record.TicketId;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Design :353: a ticket id is at most 12 characters of `[0-9a-z]`, with no `-` (a `-` in a slice name means nesting) and no `.`
/// (`a.service` would name another unit type). A value outside it is refused at parse, whichever way it comes in.
class TicketIdFormatTest {
    @Test
    void anIdThatCouldNameAnotherUnitOrNestAnotherSliceIsRefusedAtParse() {
        for (var raw : List.of("a.service", "a.slice", "a-b", "-a", "A1", "a_b", "abcdefghijklm", "", "a b", "a/b", "é1")) {
            assertThat(TicketId.ticketId(raw).isFailure()).as("'" + raw + "'").isTrue();
            assertThatThrownBy(() -> new TicketId(raw)).as("'" + raw + "'").isInstanceOf(RuntimeException.class);
        }
    }

    @Test
    void lowerCaseLettersAndDigitsUpToTwelveAreAccepted() {
        for (var raw : List.of("t1", "0", "abcdefghijkl", "0123456789ab", "z9")) {
            assertThat(TicketId.ticketId(raw).unwrap().value()).isEqualTo(raw);
        }
    }
}
