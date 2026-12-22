package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.DiskTickets;
import org.pragmatica.temper.v2.agent.adapter.GcWorker;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.HostDirectories;
import org.pragmatica.temper.v2.agent.adapter.Quarantine;
import org.pragmatica.temper.v2.agent.adapter.UploadWorker;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.agent.upload.RecordAnswer;
import org.pragmatica.temper.v2.protocol.record.ConflictReason;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.UploadFixture.ID;

/// #516 item 5 (C-TEMPER-516-5): a `409 ticket-sealed` is a permanent refusal. The agent raises ONE `upload-refused` alarm naming the controller's seal, never calls the record "the only copy", moves the record to a same-host
/// quarantine directory (`<root>/quarantine/<id>`), and collects it there after the retention; the alarm is listed by every collection while the record is quarantined and ends when it leaves. The 1 h `upload-overdue` timer and the
/// `result-lost` alarm belong to a record the controller has not refused, so they never fire for it. The production `UploadWorker` and `GcWorker` run over a real state root.
class UploadRefusedIsQuarantinedTest {
    private static final byte[] SEALED = "{\"id\":\"t00000000001\"}".getBytes(StandardCharsets.UTF_8);
    private static final Duration RETENTION = Duration.ofDays(7);

    private record Root(Path root, Path tickets, UploadFixture fixture) {}

    private static Root refused(Path root) throws Exception {
        var tickets = Files.createDirectories(root.resolve("tickets"));
        var fixture = UploadFixture.under(tickets)
                                   .sealedWith(SEALED)
                                   .file(ID, BookPaths.ACCEPT, "{}".getBytes(StandardCharsets.UTF_8))
                                   .answers(RecordAnswer.recordAnswer(409, Option.some(ConflictReason.TICKET_SEALED)));

        return new Root(root, tickets, fixture);
    }

    private static List<TicketAlarm> uploaded(Root state, int rounds) {
        var alarms = new ArrayList<TicketAlarm>();
        var worker = UploadWorker.uploadWorker(state.fixture().uploader(),
                                               new InlineExecutor(),
                                               alarms::add,
                                               Quarantine.quarantine(state.tickets(), state.root().resolve("quarantine")));

        for (var round = 0; round < rounds; round++) {
            worker.hand(ID);
            worker.collect();
        }
        return alarms;
    }

    private static List<TicketAlarm> collected(Root state, Duration after) throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        var alarms = new ArrayList<TicketAlarm>();
        var clock = Clock.fixed(Instant.now().plus(after), ZoneOffset.UTC);
        var worker = GcWorker.gcWorker(state.root(),
                                       DiskTickets.diskTickets(HostDirectories.rootedDirectories(state.tickets()), HostAdapters.rootedFiles(state.tickets()), "/"),
                                       executor,
                                       clock,
                                       alarms::add);

        worker.hand().unwrap();
        executor.shutdown();
        assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).as("the collection finished").isTrue();
        worker.collect();
        return alarms;
    }

    private static List<String> steps(List<TicketAlarm> alarms) {
        return alarms.stream().map(TicketAlarm::step).toList();
    }

    @Test
    void aTicketSealedConflict_raisesOneUploadRefused_namingTheControllersSeal_neverTheOnlyCopy(@TempDir Path root) throws Exception {
        var alarms = uploaded(refused(root), 15);

        assertThat(steps(alarms)).containsExactly("upload-refused");
        assertThat(alarms.getFirst().line()).contains(ID.value()).contains("sealed").doesNotContain("only copy");
    }

    @Test
    void theRecordAndItsArchiveMoveToTheQuarantine_andTheTicketReadsAsAcknowledged(@TempDir Path root) throws Exception {
        var state = refused(root);

        uploaded(state, 1);

        var held = root.resolve("quarantine").resolve(ID.value());
        assertThat(held.resolve("record.json")).exists();
        assertThat(held.resolve("archive.tar")).exists();
        assertThat(state.fixture().has(ID, "record.json")).isFalse();
        assertThat(state.fixture().has(ID, "archive.tar")).isFalse();
        assertThat(state.fixture().has(ID, BookPaths.ACCEPT)).as("the ticket no longer reads as sealed-unstored or as live").isFalse();
    }

    @Test
    void anHourAfterTheSeal_noUploadOverdue_andTheQuarantinedAlarmIsStillListed(@TempDir Path root) throws Exception {
        var state = refused(root);

        uploaded(state, 1);

        assertThat(steps(collected(state, Duration.ofHours(2)))).containsExactly("upload-refused");
    }

    @Test
    void beforeTheRetention_everyCollectionListsTheAlarm_andTheRecordStays(@TempDir Path root) throws Exception {
        var state = refused(root);

        uploaded(state, 1);

        assertThat(steps(collected(state, RETENTION.minusHours(1)))).containsExactly("upload-refused");
        assertThat(steps(collected(state, RETENTION.minusHours(1)))).containsExactly("upload-refused");
        assertThat(root.resolve("quarantine").resolve(ID.value()).resolve("record.json")).exists();
    }

    @Test
    void afterTheRetention_theRecordIsCollected_theAlarmEnds_andNoResultLostIsRaised(@TempDir Path root) throws Exception {
        var state = refused(root);

        uploaded(state, 1);

        assertThat(collected(state, RETENTION.plusHours(1))).as("no alarm: the record left quarantine").isEmpty();
        assertThat(root.resolve("quarantine").resolve(ID.value())).doesNotExist();
    }
}
