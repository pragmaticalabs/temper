package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.UploadWorker;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.UploadFixture.ID;

/// C-V241-R1 item 3: a record whose PUT keeps meeting `409` (the poll never states its hash) is retried by every poll with no bound and no word. The retry stays up to the tenth (nothing the agent
/// does can change the answer), and a LOCAL alarm names the ticket on the 10th consecutive `409`, after which the ticket is dropped from the retry set (#329 N3); any other outcome (a success, a refusal) ends the run. The worker's outcomes are read by
/// the poll (`collect`), so the count is the poll's, on its thread.
class UnstatedUploadAlarmsEveryTenthTest {
    private static final byte[] SEALED = "{\"id\":\"t00000000001\"}".getBytes(StandardCharsets.UTF_8);
    private static final String STEP = "upload-unstated";

    private static List<TicketAlarm> alarmsAfter(Path dir, int rounds, Object... answers) throws Exception {
        var fixture = UploadFixture.under(dir).sealedWith(SEALED).answers(answers);
        var alarms = new ArrayList<TicketAlarm>();
        var worker = UploadWorker.uploadWorker(fixture.uploader(), new InlineExecutor(), alarms::add, fixture.quarantine());

        for (var round = 0; round < rounds; round++) {
            worker.hand(ID);
            worker.collect();
        }
        return alarms.stream().filter(alarm -> alarm.step().equals(STEP)).toList();
    }

    @Test
    void nineConsecutiveConflicts_raiseNothing(@TempDir Path dir) throws Exception {
        assertThat(alarmsAfter(dir, 9, 409)).as("pin: the retry stays silent below the bound").isEmpty();
    }

    @Test
    void theTenthConsecutiveConflict_raisesOneAlarm_namingTheTicket(@TempDir Path dir) throws Exception {
        var alarms = alarmsAfter(dir, 10, 409);

        assertThat(alarms).hasSize(1);
        assertThat(alarms.getFirst().line()).contains(ID.value());
    }

    /// #329 (v331 N3): a PUT-before-poll `409` heals at the next poll, so ten in a row mean the controller will never take the record (its row is sealed: the controller
    /// sealed it LOST while the host still held the record). The tenth is the one alarm, the ticket leaves the retry set, and nothing is sent for it again.
    @Test
    void twentyConsecutiveConflicts_raiseOneAlarm_andTheRecordIsNeverSentAfterTheTenth(@TempDir Path dir) throws Exception {
        var fixture = UploadFixture.under(dir).sealedWith(SEALED).answers(409);
        var alarms = new ArrayList<TicketAlarm>();
        var worker = UploadWorker.uploadWorker(fixture.uploader(), new InlineExecutor(), alarms::add, fixture.quarantine());

        for (var round = 0; round < 20; round++) {
            worker.hand(ID);
            worker.collect();
        }

        assertThat(alarms.stream().filter(alarm -> alarm.step().equals(STEP)).toList()).hasSize(1);
        assertThat(fixture.puts).as("ten attempts, none after the tenth").hasSize(10);
    }

    @Test
    void aSuccessEndsTheRun_soNineThenASuccessThenNineMoreRaiseNothing_andTheTenthAfterItDoes(@TempDir Path dir, @TempDir Path more) throws Exception {
        var conflicts = new Object[]{409, 409, 409, 409, 409, 409, 409, 409, 409, 201, 409};

        assertThat(alarmsAfter(dir, 19, conflicts)).as("nine, a success, nine").isEmpty();
        assertThat(alarmsAfter(more, 20, conflicts)).as("nine, a success, ten").hasSize(1);
    }
}
