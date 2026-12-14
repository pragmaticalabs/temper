package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.Spec;

/// A run's reports sealed by the PRODUCTION wiring (C-V279-R2 item 1): `AgentMain.run` builds the `Sealer` (`AgentMain`'s `Sealer.sealer(...)`, with the findings of `AgentSeams.production()` and the production `DiskArchiveStore`), a poll of the loop
/// seals the ended unit, and the record the seal wrote (`record.json`) is read back. It is public, and shipped in the agent's test jar, so the end-to-end test of `temper show` (module `e2e-tests`) reads the record the real seal made and builds none.
public final class SealedRealRun {
    private SealedRealRun() {}

    /// The ticket of the run.
    public static final String ID = StartPathFixture.ID.value();

    private static Spec mutate() {
        return Spec.spec("pragmaticalabs/temper", StartPathFixture.HEAD, JobKind.MUTATE, List.of("compile"), List.of(), List.of(), Option.none(), 1, false, List.of("m1"), false, NetMode.HOST, Option.some(3600)).unwrap();
    }

    /// Seals a ticket whose run left the reports `reports` writes into its workspace (`<workspace>/<module>/target/{surefire,failsafe}-reports/TEST-*.xml`), and gives the ticket's directory.
    public static Path ticket(Path root, Path state, Path hostRoot, Consumer<Path> reports) throws IOException {
        return ticket(root, state, hostRoot, UnitShowFixture.ended("success", "exited", 0), end -> {}, run -> {}, reports);
    }

    /// The same seal of a unit the text `show` describes, where `outDir` takes the `<out>/<id>` directory the unit wrote into (the files a unit leaves at its end) and `end` changes the host between the unit's grant and its seal
    /// (a cgroup that went, a counter that rose).
    static Path ticket(Path root, Path state, Path hostRoot, String show, Consumer<WindowFixture> end, Consumer<Path> outDir, Consumer<Path> reports) throws IOException {
        var host = SealFixture.of(root, show);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), AgentSeams.production().findings());
        var sent = new ArrayList<PollBody>();

        wiring.started(StartPathFixture.ID, host.windows().baseline().unwrap());
        Files.writeString(wiring.ticket(StartPathFixture.ID).resolve(BookPaths.ACCEPT),
                          BookStores.acceptText(AcceptRecord.acceptRecord(StartPathFixture.ID, 7, ProductionWiringFixture.B).withSpec(mutate())).unwrap());
        var out = wiring.state().resolve("out").resolve(ID);

        ReportFixture.text(out.resolve("runs").resolve("1").resolve("exit"), "0\n");
        ReportFixture.text(out.resolve("marker"), Instant.now().minus(Duration.ofMinutes(1)).getEpochSecond() + "000000000\n");
        outDir.accept(out);
        reports.accept(wiring.state().resolve("ws").resolve(ID));
        end.accept(host.windowHost());
        var loop = wiring.loopSending(WiredFixture.quiet(hostRoot), sent, ProductionWiringFixture.running(List.of(StartPathFixture.ID)), ProductionWiringFixture.running(List.of(StartPathFixture.ID)));

        loop.pollOnce().unwrap();

        return wiring.ticket(StartPathFixture.ID);
    }

    /// The record the seal of that run wrote, as the controller reads it.
    public static TicketRecord record(Path root, Path state, Path hostRoot, Consumer<Path> reports) throws IOException {
        return BookStores.MAPPER.readString(Files.readString(ticket(root, state, hostRoot, reports).resolve(BookPaths.SEALED)), TicketRecord.class).unwrap();
    }

    /// The record of the seal `ticket` with those arguments makes.
    static TicketRecord record(Path root, Path state, Path hostRoot, String show, Consumer<WindowFixture> end, Consumer<Path> outDir) throws IOException {
        return BookStores.MAPPER.readString(Files.readString(ticket(root, state, hostRoot, show, end, outDir, workspace -> {}).resolve(BookPaths.SEALED)), TicketRecord.class).unwrap();
    }
}
