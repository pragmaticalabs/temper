package org.pragmatica.temper.v2.agent.unit;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.ProbeOutcome;
import org.pragmatica.temper.v2.agent.book.ProbeStore;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The docker probe (#414, C-414-1): at the start of every ticket the agent STARTS AND REMOVES a container from `image`, on the job uid's rootless
/// socket, and records the outcome before the ticket's unit is started. `docker info` is not enough: #413 was a daemon that answered while its runtime
/// could not place a container (`unable to start unit docker-<id>.scope`, polkit asking for authentication), so only a started container proves the capability the
/// container ITs need. The probe never pulls (`--pull=never`; `ImagePuller` keeps the pinned images, C-414-2): a required image the host does not hold is `infra` (the probe is blind: the host is not proven bad, but PASSED needs a probe that passed, so it blocks too, under its own cause `docker-probe-infra`; the host-level alarm of that name is the puller's), any
/// other failure is `unavailable`. The seal reads the outcome (`ProbedFindings`): an `unavailable` or `infra` ticket never seals `PASSED`. The ticket still runs and its counts
/// stay readable; the host is not drained, it is alarmed (`TicketAlarm`, step `docker-unavailable` or `docker-probe-infra`, listed in every poll until it is evicted).
/// An outcome already recorded for the ticket (a restarted agent, a start retried by the next poll) is kept: the probe runs once per ticket. Out of scope: docker dying
/// after the probe, in the middle of the ticket.
public record DockerProbe(CommandRunner runner,
                          String uid,
                          List<PinnedImage> required,
                          PinnedImage image,
                          ProbeStore store,
                          Consumer<TicketAlarm> alarms) {
    static final int REASON_WIDTH = 240;

    public DockerProbe(CommandRunner runner,
                       String uid,
                       List<PinnedImage> required,
                       PinnedImage image,
                       ProbeStore store,
                       Consumer<TicketAlarm> alarms) {
        this.runner = runner;
        this.uid = uid;
        this.required = List.copyOf(required);
        this.image = image;
        this.store = store;
        this.alarms = alarms;
        Components.nonNull(this);
    }

    public static DockerProbe dockerProbe(CommandRunner runner,
                                          String uid,
                                          List<PinnedImage> required,
                                          PinnedImage image,
                                          ProbeStore store,
                                          Consumer<TicketAlarm> alarms) {
        return new DockerProbe(runner, uid, required, image, store, alarms);
    }

    /// Probes for the ticket unless an outcome is already recorded; a failure to record is the failure of the start (the next poll tries again).
    public Result<Unit> probe(TicketId id) {
        return store.find(id)
                    .flatMap(found -> found.isPresent()
                                      ? success(unit())
                                      : probed(id));
    }

    private Result<Unit> probed(TicketId id) {
        var outcome = outcome();

        return store.record(id, outcome)
                    .map(recorded -> alarmed(id, outcome));
    }

    private Unit alarmed(TicketId id, ProbeOutcome outcome) {
        return switch (outcome.kind()) {
            case UNAVAILABLE -> raised("docker-unavailable", id, outcome);
            case INFRA, PASSED -> unit();
        };
    }

    private Unit raised(String step, TicketId id, ProbeOutcome outcome) {
        alarms.accept(TicketAlarm.ofTicket(step,
                                           id,
                                           Causes.cause(outcome.reason())));

        return unit();
    }

    /// Both pinned images must be on the host (`image inspect` by digest: the probe never pulls, `ImagePuller` does); then the container is started with `--entrypoint true` (never a server) and removed.
    private ProbeOutcome outcome() {
        return required.stream()
                       .map(this::absent)
                       .flatMap(Optional::stream)
                       .findFirst()
                       .orElseGet(this::started);
    }

    private Optional<ProbeOutcome> absent(PinnedImage wanted) {
        return runner.run(docker("image",
                                 "inspect",
                                 wanted.reference()))
                     .fold(failure -> Optional.of(unavailable(failure.message())),
                           output -> output.exit() == 0
                                     ? Optional.<ProbeOutcome> empty()
                                     : Optional.of(ProbeOutcome.probeOutcome(ProbeOutcome.Kind.INFRA,
                                                                             "image absent: " + wanted.reference())));
    }

    private ProbeOutcome started() {
        return runner.run(docker("run",
                                 "--rm",
                                 "--pull=never",
                                 "--entrypoint",
                                 "true",
                                 image.reference()))
                     .fold(failure -> blind(failure.message()),
                           DockerProbe::read);
    }

    private List<String> docker(String... words) {
        return Stream.concat(Stream.of("docker", "-H", "unix:///run/user/" + uid + "/docker.sock"),
                             Stream.of(words))
                     .toList();
    }

    private static ProbeOutcome read(CommandOutput output) {
        return output.exit() == 0
               ? ProbeOutcome.passed()
               : unavailable(output.output());
    }

    /// A command that could not be run or ran past its deadline (the production runner kills it, `AgentMain.COMMAND_LIMIT`): the probe is blind, the host is not proven bad, and PASSED still needs a probe that
    /// passed, so it is `infra`: `LOST(docker-probe-infra)`, never `passed`.
    private static ProbeOutcome blind(String text) {
        return ProbeOutcome.probeOutcome(ProbeOutcome.Kind.INFRA, oneLine(text));
    }

    private static ProbeOutcome unavailable(String text) {
        return ProbeOutcome.probeOutcome(ProbeOutcome.Kind.UNAVAILABLE, oneLine(text));
    }

    /// The last `REASON_WIDTH` characters: a docker failure names its cause at the end (`... unable to start unit docker-<id>.scope ...: Interactive authentication required`).
    private static String oneLine(String text) {
        var squeezed = HostText.squeezed(text);

        return squeezed.length() > REASON_WIDTH
               ? String.valueOf(squeezed.toCharArray(), squeezed.length() - REASON_WIDTH, REASON_WIDTH)
               : squeezed;
    }
}
