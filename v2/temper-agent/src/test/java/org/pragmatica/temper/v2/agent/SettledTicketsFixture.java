package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// Tickets for the C-V2-TICKET-SCAN-2 checks (#258). A SETTLED ticket is one the agent has nothing left to do for: its record is sealed and durable (`record.json`, `record.durable`)
/// and the controller was told it is stored (`uploaded`); only the controller's ack, which cleans the buffer (`AckHandler.java:68`), is still to come.
/// [guess, lead] The code names no "settled" state: `GcTicket.java:8` calls a ticket acknowledged once `uploaded` is there or its ack cleanup has finished, and `AckHandler.java:26` says a ticket
/// sealed but not uploaded still has work (the upload). Settled = sealed + durable + uploaded is the reading of those two lines; what would settle it: the CTO naming the state.
/// Each ticket is the production seal of one ticket, copied with its id rewritten, so the files are what a real ticket holds.
final class SettledTicketsFixture {
    private static final TicketId TEMPLATE = SealFixture.TICKET;
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);
    private static final List<String> TEXTS = List.of(BookPaths.ACCEPT, BookPaths.GRANT, BookPaths.UNIT, BookPaths.SEALED);

    private SettledTicketsFixture() {}

    /// The production seal of one ticket, marked uploaded: the directory of a settled ticket, to copy from.
    static Path template(Path root, Path templateState) throws Exception {
        var host = SealFixture.of(Files.createTempDirectory(root, "host"), ENDED);
        var wiring = new ProductionWiringFixture(templateState, host.runner(), host.root());
        var sealing = wiring.loopSending(WiredFixture.quiet(Files.createTempDirectory(root, "quiet")), new ArrayList<>(), Collections.nCopies(3, ProductionWiringFixture.running(List.of(TEMPLATE))));

        wiring.started(TEMPLATE, host.windows().baseline().unwrap());
        sealing.pollOnce().unwrap();
        assertThat(wiring.has(TEMPLATE, BookPaths.DURABLE)).as("the template ticket is sealed by the production seal").isTrue();
        Files.writeString(wiring.ticket(TEMPLATE).resolve(UploadPaths.UPLOADED), "");
        return wiring.ticket(TEMPLATE);
    }

    /// `count` settled tickets under `tickets`, ids `t<11 digits>` from `first` on.
    static List<String> settle(Path template, Path tickets, int first, int count) throws IOException {
        var ids = new ArrayList<String>();

        for (var i = 0; i < count; i++) {
            var id = String.format("t%011d", first + i);
            var dir = Files.createDirectories(tickets.resolve(id));

            try (Stream<Path> files = Files.list(template)) {
                for (var file : files.toList()) {
                    copied(file, dir, id);
                }
            }
            ids.add(id);
        }
        return ids;
    }

    /// One new ticket: accepted by the agent (`accept.json`), nothing else yet, so the poll has work on it.
    static String accepted(Path template, Path tickets, int number) throws IOException {
        var id = String.format("t%011d", number);

        copied(template.resolve(BookPaths.ACCEPT), Files.createDirectories(tickets.resolve(id)), id);
        return id;
    }

    private static void copied(Path file, Path dir, String id) throws IOException {
        var name = file.getFileName().toString();

        if (TEXTS.contains(name)) {
            Files.writeString(dir.resolve(name), Files.readString(file, StandardCharsets.UTF_8).replace(TEMPLATE.value(), id), StandardCharsets.UTF_8);
        } else {
            Files.copy(file, dir.resolve(name));
        }
    }
}
