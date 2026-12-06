package org.pragmatica.temper.v2.temperd.admin;

/// The ticket ids of the race tests. An id is exactly 12 of `0-9a-z` (`TicketId`): the round label, then the index as a zero-padded
/// number filling the rest, so every index below 10^(12 - label length) is a distinct id. A label that leaves too little room
/// yields a longer id, which `TicketId` refuses at once.
interface RaceTickets {
    int LENGTH = 12;

    static String ticketOf(String round, int index) {
        return round + String.format("%0" + (LENGTH - round.length()) + "d", index);
    }
}
