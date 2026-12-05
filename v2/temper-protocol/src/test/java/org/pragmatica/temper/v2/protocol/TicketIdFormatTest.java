package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.pragmatica.temper.v2.protocol.record.TicketId;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Design :353: a ticket id is exactly 12 characters of `[0-9a-z]`, with no `-` (a `-` in a slice name means nesting) and no `.`
/// (`a.service` would name another unit type). A value outside it is refused at parse, whichever way it comes in.
class TicketIdFormatTest {
    @Test
    void anIdThatCouldNameAnotherUnitOrNestAnotherSliceIsRefusedAtParse() {
        for (var raw : List.of("a.service", "a.slice", "abcdefghijk", "abcdefghijklm", "abcdefghij-l", "-bcdefghijkl", "A1cdefghijkl", "abcdefghij_l", "", "abcdefghij l", "abcdefghij/l", "abcdefghijé1")) {
            assertThat(TicketId.ticketId(raw).isFailure()).as("'" + raw + "'").isTrue();
            assertThatThrownBy(() -> new TicketId(raw)).as("'" + raw + "'").isInstanceOf(RuntimeException.class);
        }
    }

    @Test
    void twelveLowerCaseLettersAndDigitsAreAccepted() {
        for (var raw : List.of("abcdefghijkl", "0123456789ab", "t00000000001")) {
            assertThat(TicketId.ticketId(raw).unwrap().value()).isEqualTo(raw);
        }
    }
}
