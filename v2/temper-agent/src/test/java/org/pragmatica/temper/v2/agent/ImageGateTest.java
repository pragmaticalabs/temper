package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.Failures;
import org.pragmatica.temper.v2.agent.adapter.ImageGate;
import org.pragmatica.temper.v2.agent.adapter.HostBook;
import org.pragmatica.temper.v2.agent.adapter.HostClock;
import org.pragmatica.temper.v2.agent.adapter.HostPollSource;
import org.pragmatica.temper.v2.agent.adapter.ImagePuller;
import org.pragmatica.temper.v2.agent.adapter.Refusals;
import org.pragmatica.temper.v2.agent.adapter.Overbooking;
import org.pragmatica.temper.v2.agent.adapter.Unknowns;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.PinnedImage;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Refused;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;

/// C-T513 condition 3 through the production wiring: a pinned probe image the host does not hold is a HOST fault. The puller raises ONE alarm (`docker-probe-infra`), the poll reports no
/// capacity, and an offer is refused `over-headroom` (host-level: the row returns to `WAITING`), so no ticket is accepted, probed or sealed `LOST(docker-probe-infra)`; the pull that
/// succeeds opens the gate and the next offer is accepted. A gate nobody closed (a seam without the puller) changes nothing.
class ImageGateTest {
    private static final Refused OVER_HEADROOM = Refused.refused(TicketId.fromWire("o00000000000"), "over-headroom");

    /// A host whose images are absent and whose pulls fail until `pullWorks` is set.
    private static final class Registry implements CommandRunner {
        final AtomicBoolean pullWorks = new AtomicBoolean(false);
        private final List<String> present = new ArrayList<>();

        @Override
        public Result<CommandOutput> run(List<String> argv) {
            var verb = argv.get(3);
            var target = argv.getLast();

            return switch (verb) {
                case "image" -> Result.success(CommandOutput.commandOutput(present.contains(target)
                                                                           ? 0
                                                                           : 1,
                                                                           "Error: No such image"));
                case "pull" -> pulled(target);
                default -> Result.success(CommandOutput.commandOutput(0, ""));
            };
        }

        private Result<CommandOutput> pulled(String target) {
            if (pullWorks.get()) {
                present.add(target);
            }
            return Result.success(CommandOutput.commandOutput(pullWorks.get()
                                                              ? 0
                                                              : 1,
                                                              "Error: connection refused"));
        }
    }

    private record Offered(List<Refused> refused, int accepted) {}

    private static Offered offer(Path root, ImageGate gate) {
        var writer = new WiredFixture.RecordingWriter();
        var refusals = Refusals.refusals(_ -> {});
        var disk = WiredFixture.PLENTY;
        var book = HostBook.hostBook(WiredFixture.quiet(root).files(),
                                     BookStores.jsonStore(FakeTickets.empty()),
                                     BookFixture.AGENT_CG,
                                     disk,
                                     WiredFixture.terms(),
                                     writer,
                                     refusals,
                                     Unknowns.unknowns(), Overbooking.overbooking(HostClock.system()),
                                     alarm -> {},
                                     gate);

        assertThat(book.accept(BookFixture.offer("o00000000000", GIB)).isSuccess()).isTrue();
        return new Offered(refusals.listed(), writer.accepted.size());
    }

    private static long freeReported(Path root, ImageGate gate) {
        var tickets = FakeTickets.empty();
        var source = HostPollSource.hostPollSource(WiredFixture.quiet(root).files(),
                                                   BookStores.jsonStore(tickets),
                                                   tickets,
                                                   BookFixture.AGENT_CG,
                                                   WiredFixture.PLENTY,
                                                   WiredFixture.terms(),
                                                   Refusals.refusals(_ -> {}),
                                                   Unknowns.unknowns(), Overbooking.overbooking(HostClock.system()),
                                                   Failures.failures(),
                                                   WiredFixture.quietRestarts(),
                                                   WiredFixture.quietDrift(),
                                                   alarm -> {},
                                                   gate,
                                                   WiredFixture.noMirrors());

        return source.snapshot(1).fold(cause -> -1L, body -> body.free());
    }

    @Test
    void aMissingImage_oneAlarm_noOfferAccepted_noCapacityReported_thenThePullOpensTheHost(@TempDir Path root) {
        var failures = Failures.failures();
        var registry = new Registry();
        var gate = ImageGate.pending();
        var puller = ImagePuller.imagePuller(registry, "1002", PinnedImage.REQUIRED, failures::record, failures::clear, gate);

        assertThat(offer(root, gate).accepted()).as("before the first pass of the puller").isZero();

        assertThat(puller.attempt()).isFalse();
        assertThat(puller.attempt()).isFalse();

        assertThat(failures.listed()).as("one host alarm, however many attempts").singleElement().asString().contains("docker-probe-infra");
        var refused = offer(root, gate);
        assertThat(refused.refused()).containsExactly(OVER_HEADROOM);
        assertThat(refused.accepted()).isZero();
        assertThat(freeReported(root, gate)).as("the poll offers no capacity").isZero();

        registry.pullWorks.set(true);
        assertThat(puller.attempt()).isTrue();

        assertThat(failures.listed()).isEmpty();
        var accepted = offer(root, gate);
        assertThat(accepted.refused()).isEmpty();
        assertThat(accepted.accepted()).isEqualTo(1);
        assertThat(freeReported(root, gate)).isPositive();
    }

    @Test
    void anImagePrunedLater_closesTheHostAgain(@TempDir Path root) {
        var registry = new Registry();
        var gate = ImageGate.pending();
        var failures = Failures.failures();
        var puller = ImagePuller.imagePuller(registry, "1002", PinnedImage.REQUIRED, failures::record, failures::clear, gate);

        registry.pullWorks.set(true);
        assertThat(puller.attempt()).isTrue();
        assertThat(offer(root, gate).accepted()).isEqualTo(1);

        registry.present.clear();
        registry.pullWorks.set(false);
        assertThat(puller.attempt()).isFalse();

        assertThat(offer(root, gate).refused()).containsExactly(OVER_HEADROOM);
    }

    @Test
    void anUnguardedHost_isNotGated(@TempDir Path root) {
        assertThat(offer(root, ImageGate.unguarded()).accepted()).isEqualTo(1);
    }
}
