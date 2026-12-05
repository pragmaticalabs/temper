package org.pragmatica.temper.v2.temperd.gate;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// A post whose stored row has vanished between its INSERT and its SELECT is a server-side fault: a 5xx, never a 4xx (the caller's input
/// was fine) and never a `written` answer (nothing was stored). The vanish is forced through the test's JDBC handle: an AFTER INSERT
/// trigger deletes the row inside the INSERT's own statement, so the INSERT counts one and the SELECT after it finds none.
class EmptyReadAfterInsertIsInternalTest extends GateTestBase {
    @Test
    void anEmptySelectAfterTheInsert_isA5xx_andNeverWritten() throws Exception {
        assertThat(post(ADMIN_KEY, body(7, SHA_A, "accept")).statusCode()).as("control: no trigger, the row is written").isEqualTo(201);
        sql("DELETE FROM accepts");
        sql("""
            CREATE FUNCTION vanish() RETURNS trigger AS $$ BEGIN DELETE FROM accepts WHERE id = NEW.id; RETURN NULL; END $$ LANGUAGE plpgsql""");
        sql("CREATE TRIGGER vanish_after AFTER INSERT ON accepts FOR EACH ROW EXECUTE FUNCTION vanish()");

        var answered = post(ADMIN_KEY, body(8, SHA_B, "accept"));

        assertThat(answered.statusCode()).as(answered.body()).isBetween(500, 599);
        assertThat(answered.body()).as("no written answer").doesNotContain("written").doesNotContain("\"outcome\"");
        assertThat(query("SELECT count(*) FROM accepts")).isEqualTo("0");
    }
}
