package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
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
        return ticket(root, state, hostRoot, UnitShowFixture.ended("success", "exited", 0), end -> {}, out -> ReportFixture.text(out.resolve(UnitArgv.OWN_EVENTS), QUIET_COPY), reports);
    }

    /// The copy a unit that ended quietly leaves of its `memory.events`: the snapshot the seal reads (I-W1).
    static final String QUIET_COPY = "low 0\nhigh 0\nmax 0\noom 0\noom_kill 0\noom_group_kill 0\n";

    /// The same seal of a unit the text `show` describes, where `outDir` takes the `<out>/<id>` directory the unit wrote into (the files a unit leaves at its end) and `end` changes the host between the unit's grant and its seal
    /// (a cgroup that went, a counter that rose).
    static Path ticket(Path root, Path state, Path hostRoot, String show, Consumer<WindowFixture> end, Consumer<Path> outDir, Consumer<Path> reports) throws IOException {
        var run = begin(root, state, hostRoot, show, end, outDir, reports, Clock.systemUTC());

        run.poll();
        return run.ticketDir();
    }

    /// A granted run whose unit ended, over the production wiring that seals by `clock`, before any poll: a test polls (`poll`), moves the clock and the host, and polls again (I-W1: the seal waits for the unit's snapshot of its own
    /// counters, so it takes more than one poll when the snapshot is late).
    static Sealing begin(Path root, Path state, Path hostRoot, String show, Consumer<WindowFixture> end, Consumer<Path> outDir, Consumer<Path> reports, Clock clock) throws IOException {
        var host = SealFixture.of(root, show);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), AgentSeams.production().findings(), clock);

        wiring.started(StartPathFixture.ID, host.windows().baseline().unwrap());
        Files.writeString(wiring.ticket(StartPathFixture.ID).resolve(BookPaths.ACCEPT),
                          BookStores.acceptText(AcceptRecord.acceptRecord(StartPathFixture.ID, 7, ProductionWiringFixture.B).withSpec(mutate())).unwrap());
        var out = wiring.state().resolve("out").resolve(ID);

        ReportFixture.text(out.resolve("runs").resolve("1").resolve("exit"), "0\n");
        ReportFixture.text(out.resolve("marker"), Instant.now().minus(Duration.ofMinutes(1)).getEpochSecond() + "000000000\n");
        outDir.accept(out);
        reports.accept(wiring.state().resolve("ws").resolve(ID));
        end.accept(host.windowHost());
        return new Sealing(state, hostRoot, host, clock, wiring, out);
    }

    /// One granted run on the production wiring, polled as often as the test says.
    static final class Sealing {
        private final Path state;
        private final Path hostRoot;
        private final SealFixture host;
        private final Clock clock;
        private final Path out;
        private ProductionWiringFixture wiring;
        private PollLoop loop;

        private Sealing(Path state, Path hostRoot, SealFixture host, Clock clock, ProductionWiringFixture wiring, Path out) {
            this.state = state;
            this.hostRoot = hostRoot;
            this.host = host;
            this.clock = clock;
            this.wiring = wiring;
            this.out = out;
            this.loop = looping(wiring);
        }

        private Runnable whenStopped = () -> {};

        /// What the unit's stop does before it returns (`ExecStopPost` runs inside it); kept over a `restart`.
        void whenStopped(Runnable during) {
            whenStopped = during;
            wiring.stop.during = during;
        }

        /// How many stops the production wiring issued (the settle's, then the release's).
        int stops() {
            return wiring.stop.stopped.size();
        }

        private PollLoop looping(ProductionWiringFixture over) {
            return over.loopSending(WiredFixture.quiet(hostRoot), new ArrayList<PollBody>(), Collections.nCopies(8, ProductionWiringFixture.running(List.of(StartPathFixture.ID))));
        }

        /// One poll of the loop: a pending seal writes nothing, a ready one seals.
        void poll() {
            loop.pollOnce().unwrap();
        }

        /// The agent stopped and started again over the same state and host: what the next poll knows is what is on disk.
        void restart() {
            wiring = new ProductionWiringFixture(state, host.runner(), host.root(), AgentSeams.production().findings(), clock);
            wiring.stop.during = whenStopped;
            loop = looping(wiring);
        }

        /// The `<out>/<id>` directory the unit writes into: a test lands the unit's copy of its `memory.events` here.
        Path outDir() {
            return out;
        }

        boolean sealed() {
            return Files.exists(ticketDir().resolve(BookPaths.SEALED));
        }

        Path ticketDir() {
            return wiring.ticket(StartPathFixture.ID);
        }

        /// The record the seal wrote, as the controller reads it.
        TicketRecord record() throws IOException {
            return BookStores.MAPPER.readString(Files.readString(ticketDir().resolve(BookPaths.SEALED)), TicketRecord.class).unwrap();
        }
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
