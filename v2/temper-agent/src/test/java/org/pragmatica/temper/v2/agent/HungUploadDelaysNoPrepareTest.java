package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V241-R1 ruling on item 1: a hung upload must never fail another ticket's start. Uploads and prepares run on a single-thread worker EACH, so a record `PUT` the controller holds does not
/// delay the preparation of a ticket's workspace, and the ticket starts while the upload is still held. The ORDER matters: the upload is handed (and held) by a poll BEFORE the ticket is granted, so a
/// prepare that began first (the same poll hands the upload after `running[]` begins the prepare) could not show the defect: on one shared worker the prepare would queue behind the held upload.
class HungUploadDelaysNoPrepareTest {
    private static final int SECONDS = 10;
    private static final TicketId SEALED = TicketId.fromWire("t00000000002");

    @Test
    void aHungUpload_doesNotDelayTheStartOfAnotherTicket(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root).hangingRecords()) {
            var wiring = path.wiring(state);
            var loop = path.loop(wiring, quiet, new ArrayList<>());
            var sealed = wiring.ticket(SEALED);

            Files.createDirectories(sealed);
            Files.write(sealed.resolve(UploadPaths.ARCHIVE), "archive".getBytes(StandardCharsets.UTF_8));
            Files.write(sealed.resolve(BookPaths.SEALED), "{\"id\":\"t00000000002\"}".getBytes(StandardCharsets.UTF_8));
            Files.write(sealed.resolve(BookPaths.DURABLE), new byte[0]);
            StartPathFixture.pollsOnTime(loop, SECONDS);
            assertThat(path.recordEntered.await(SECONDS, TimeUnit.SECONDS)).as("the upload of the sealed record is held by the controller").isTrue();
            wiring.grantedFrom(StartPathFixture.ID, StartPathFixture.SOURCE);
            assertThat(StartPathFixture.pollsUntil(loop, () -> wiring.has(StartPathFixture.ID, BookPaths.UNIT), SECONDS)).as("the ticket starts while the upload is held").isTrue();
            assertThat(path.started).as("systemd-run").hasSize(1);
        }
    }
}
