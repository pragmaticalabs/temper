package org.pragmatica.temper.v2.temperd.agents;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// #556: the log of a ticket row this release cannot decode needs only its state and its record chain, so it answers as it did while
/// the row was readable.
class TicketLogUnreadableRowTest extends TicketLogTestBase {
    @Test
    void theLogOfAnIngestedRowThatDoesNotDecode_isStillServed() throws Exception {
        arrangeIngested();
        var readable = log(ID);

        breakSpec();
        var unreadable = log(ID);

        assertThat(readable.statusCode()).isEqualTo(200);
        assertThat(unreadable.statusCode()).as(unreadable.body()).isEqualTo(200);
        assertThat(unreadable.body()).isEqualTo(readable.body());
    }

    @Test
    void theLogOfAWaitingRowThatDoesNotDecode_answersItsState() throws Exception {
        arrangeIngested();
        sql("UPDATE tickets SET state = 'WAITING', state_detail = '{}'::jsonb WHERE id = '" + ID + "'");
        var readable = log(ID);

        breakSpec();
        var unreadable = log(ID);

        assertThat(unreadable.statusCode()).as(unreadable.body()).isEqualTo(readable.statusCode());
        assertThat(unreadable.body()).contains("WAITING");
    }

    private void breakSpec() throws Exception {
        sql("UPDATE tickets SET spec = '{\"x\":1}'::jsonb WHERE id = '" + ID + "'");
    }
}
