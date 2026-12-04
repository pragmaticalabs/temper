package org.pragmatica.temper.v2.temperd.gate;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A concurrent insert at one head: a JDBC transaction holds an uncommitted REJECT row at (pr, sha); a POST ACCEPT for the same key must
/// wait for it (the unique key makes the insert block), and when the transaction commits the post answers `409 conflict` with the REJECT.
/// A check-then-insert without the key would see no row, write the ACCEPT beside the REJECT and leave two rows.
class ConcurrentAcceptsOneRowTest extends GateTestBase {
    @Test
    void aPostBehindAnUncommittedRow_waitsAndThenAnswersConflict() throws Exception {
        try (var holder = holdingInsert(7, SHA_A)) {
            var pending = postLater(ADMIN_KEY, body(7, SHA_A, "accept"));

            assertThatThrownBy(() -> pending.get(1500, TimeUnit.MILLISECONDS)).as("the post waits for the uncommitted row")
                                                                              .isInstanceOf(TimeoutException.class);
            holder.commit();
            var answered = pending.get(20, TimeUnit.SECONDS);

            assertThat(answered.statusCode()).as(answered.body()).isEqualTo(409);
            assertThat(answer(answered).path("accept").path("verdict").asString()).as(answered.body()).isEqualTo("reject");
        }
        assertThat(query("SELECT count(*) FROM accepts")).isEqualTo("1");
        assertThat(query("SELECT verdict FROM accepts")).isEqualTo("reject");
    }

    @Test
    void aPostBehindARolledBackRow_writesItsOwn() throws Exception {
        try (var holder = holdingInsert(7, SHA_A)) {
            var pending = postLater(ADMIN_KEY, body(7, SHA_A, "accept"));

            assertThatThrownBy(() -> pending.get(1500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            holder.rollback();
            var answered = pending.get(20, TimeUnit.SECONDS);

            assertThat(answered.statusCode()).as(answered.body()).isEqualTo(201);
        }
        assertThat(query("SELECT count(*) FROM accepts")).isEqualTo("1");
        assertThat(query("SELECT verdict FROM accepts")).isEqualTo("accept");
    }
}
