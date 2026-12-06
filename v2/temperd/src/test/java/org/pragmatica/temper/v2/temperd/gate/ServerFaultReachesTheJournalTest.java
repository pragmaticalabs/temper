package org.pragmatica.temper.v2.temperd.gate;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.temperd.Stderr;

import static org.assertj.core.api.Assertions.assertThat;

/// Invariant (CTO C-V210-ACCEPT, the pre-rehearsal log gate): every 5xx a temperd route answers writes one stderr line naming the
/// route, the status and the cause, so `journalctl -u temperd` shows it. Breaking input: the empty read after the insert, a 500 whose
/// body says only `Internal Server Error` (the row key and reason are the cause's, not the client's).
class ServerFaultReachesTheJournalTest extends GateTestBase {
    @Test
    void aFiveHundred_writesOneLine_withTheRouteTheStatusAndTheCause() throws Exception {
        vanishingInserts();

        var lines = Stderr.during(() -> post(ADMIN_KEY, body(8, SHA_B, "accept")));

        var faults = lines.stream().filter(line -> line.contains("temperd 5xx")).toList();

        assertThat(faults).as("stderr: " + lines).hasSize(1);
        assertThat(faults.getFirst()).contains("POST /api/v1/accepts")
                                     .contains("status=500")
                                     .contains("Corrupt row accepts/8/" + SHA_B)
                                     .contains("no row at the key after the insert");
    }

    @Test
    void aFourHundred_writesNoFaultLine() throws Exception {
        var lines = Stderr.during(() -> post(ADMIN_KEY, "{\"pr\":\"not a number\"}"));

        assertThat(lines).as("control: a refused request is the caller's, not a fault").noneMatch(line -> line.contains("temperd 5xx"));
    }

    private void vanishingInserts() throws Exception {
        sql("""
            CREATE FUNCTION vanish() RETURNS trigger AS $$ BEGIN DELETE FROM accepts WHERE id = NEW.id; RETURN NULL; END $$ LANGUAGE plpgsql""");
        sql("CREATE TRIGGER vanish_after AFTER INSERT ON accepts FOR EACH ROW EXECUTE FUNCTION vanish()");
    }
}
