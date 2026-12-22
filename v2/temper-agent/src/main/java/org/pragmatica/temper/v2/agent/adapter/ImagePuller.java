package org.pragmatica.temper.v2.agent.adapter;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.guard.ImageGate;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.agent.unit.PinnedImage;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// Keeps the pinned images on the host (#414, C-414-2), never on a ticket's path: a ticket that starts while an image is absent is not held (its probe reads the absence and seals
/// `LOST(docker-probe-infra)`); the pull happens here, in the background, retried with backoff until it succeeds. The host-level alarm `docker-probe-infra` is up from the first failed attempt
/// until an attempt finds every image present (`attempt`), and then the check goes on at the slow period, so an image pruned later is pulled again (and the alarm is up while it is absent).
/// An attempt inspects each image by digest, pulls the absent ones by digest, and tags the digest with the name the ITs use.
public record ImagePuller(CommandRunner runner,
                          String uid,
                          List<PinnedImage> images,
                          Consumer<TicketAlarm> raise,
                          Consumer<String> clear,
                          ImageGate gate) {
    public static final String STEP = "docker-probe-infra";
    static final Duration FIRST = Duration.ofSeconds(30);
    static final Duration SLOW = Duration.ofMinutes(10);

    public ImagePuller(CommandRunner runner,
                       String uid,
                       List<PinnedImage> images,
                       Consumer<TicketAlarm> raise,
                       Consumer<String> clear,
                       ImageGate gate) {
        this.runner = runner;
        this.uid = uid;
        this.images = List.copyOf(images);
        this.raise = raise;
        this.clear = clear;
        this.gate = gate;
        Components.nonNull(this);
    }

    public static ImagePuller imagePuller(CommandRunner runner,
                                          String uid,
                                          List<PinnedImage> images,
                                          Consumer<TicketAlarm> raise,
                                          Consumer<String> clear) {
        return new ImagePuller(runner, uid, images, raise, clear, ImageGate.unguarded());
    }

    public static ImagePuller imagePuller(CommandRunner runner,
                                          String uid,
                                          List<PinnedImage> images,
                                          Consumer<TicketAlarm> raise,
                                          Consumer<String> clear,
                                          ImageGate gate) {
        return new ImagePuller(runner, uid, images, raise, clear, gate);
    }

    /// The wait after `failures` failed attempts in a row: 30 s doubling to 10 min; after a success, the slow period.
    public static Duration delay(int failures) {
        var doubled = FIRST.multipliedBy(1L << Math.min(Math.max(failures - 1, 0), 10));

        return failures <= 0 || doubled.compareTo(SLOW) > 0
               ? SLOW
               : doubled;
    }

    /// One pass over the images; the alarm is raised on the first one that cannot be made present, and cleared when all are.
    public boolean attempt() {
        return images.stream()
                     .map(this::ensured)
                     .filter(Result::isFailure)
                     .findFirst()
                     .map(this::alarmed)
                     .orElseGet(this::cleared);
    }

    private boolean alarmed(Result<Unit> failed) {
        return failed.fold(this::raised, done -> false);
    }

    private boolean raised(Cause cause) {
        raise.accept(TicketAlarm.ticketAlarm(STEP, Option.none(), cause));
        gate.absent();

        return false;
    }

    private boolean cleared() {
        clear.accept(STEP);
        gate.present();

        return true;
    }

    private Result<Unit> ensured(PinnedImage image) {
        return docker("image", "inspect", image.reference()).flatMap(inspected -> inspected.exit() == 0
                                                                                  ? success(unit())
                                                                                  : pulled(image));
    }

    private Result<Unit> pulled(PinnedImage image) {
        return docker("pull", image.reference()).flatMap(output -> output.exit() == 0
                                                                   ? docker("tag", image.reference(), image.tagged()).flatMap(tagged -> accepted(image,
                                                                                                                                                 tagged.exit(),
                                                                                                                                                 tagged.output()))
                                                                   : failed(image, output.output()));
    }

    private Result<Unit> accepted(PinnedImage image, int exit, String output) {
        return exit == 0
               ? success(unit())
               : failed(image, output);
    }

    private Result<Unit> failed(PinnedImage image, String output) {
        return Causes.cause("cannot pull " + image.reference() + ": " + HostText.squeezed(output)).result();
    }

    private Result<CommandOutput> docker(String... words) {
        var command = new ArrayList<String>(List.of("docker", "-H", "unix:///run/user/" + uid + "/docker.sock"));

        command.addAll(List.of(words));

        return runner.run(command);
    }

    /// The background loop: an attempt now, the next after `delay`; one thread, never blocking a ticket.
    public Unit start(ScheduledExecutorService executor) {
        executor.schedule(() -> round(executor, 0), 0, TimeUnit.SECONDS);

        return unit();
    }

    private void round(ScheduledExecutorService executor, int failures) {
        var next = attempt()
                   ? 0
                   : failures + 1;

        executor.schedule(() -> round(executor, next), delay(next).toSeconds(), TimeUnit.SECONDS);
    }
}
