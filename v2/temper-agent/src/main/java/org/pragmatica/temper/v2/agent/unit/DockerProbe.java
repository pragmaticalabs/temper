package org.pragmatica.temper.v2.agent.unit;

import java.util.List;
import java.util.function.Consumer;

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
/// container ITs need. The probe never pulls (`--pull=never`): an image the host does not hold is `infra` (the probe is blind: the host is not proven bad, but PASSED needs a probe that passed, so it blocks too, under its own cause `docker-probe-infra`), any
/// other failure is `unavailable`. The seal reads the outcome (`ProbedFindings`): an `unavailable` or `infra` ticket never seals `PASSED`. The ticket still runs and its counts
/// stay readable; the host is not drained, it is alarmed (`TicketAlarm`, step `docker-unavailable` or `docker-probe-infra`, listed in every poll until it is evicted).
/// An outcome already recorded for the ticket (a restarted agent, a start retried by the next poll) is kept: the probe runs once per ticket. Out of scope: docker dying
/// after the probe, in the middle of the ticket.
public record DockerProbe(CommandRunner runner,
                          String uid,
                          String image,
                          ProbeStore store,
                          Consumer<TicketAlarm> alarms) {
    static final String MISSING_IMAGE = "Unable to find image";
    static final String NO_SUCH_IMAGE = "No such image";
    static final int REASON_WIDTH = 160;

    public DockerProbe(CommandRunner runner, String uid, String image, ProbeStore store, Consumer<TicketAlarm> alarms) {
        this.runner = runner;
        this.uid = uid;
        this.image = image;
        this.store = store;
        this.alarms = alarms;
        Components.nonNull(this);
    }

    public static DockerProbe dockerProbe(CommandRunner runner,
                                          String uid,
                                          String image,
                                          ProbeStore store,
                                          Consumer<TicketAlarm> alarms) {
        return new DockerProbe(runner, uid, image, store, alarms);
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
            case INFRA -> raised("docker-probe-infra", id, outcome);
            case PASSED -> unit();
        };
    }

    private Unit raised(String step, TicketId id, ProbeOutcome outcome) {
        alarms.accept(TicketAlarm.ofTicket(step,
                                           id,
                                           Causes.cause(outcome.reason())));

        return unit();
    }

    private ProbeOutcome outcome() {
        return runner.run(command())
                     .fold(failure -> unavailable(failure.message()),
                           DockerProbe::read);
    }

    private List<String> command() {
        return List.of("docker",
                       "-H",
                       "unix:///run/user/" + uid + "/docker.sock",
                       "run",
                       "--rm",
                       "--pull=never",
                       image,
                       "true");
    }

    private static ProbeOutcome read(CommandOutput output) {
        return output.exit() == 0
               ? ProbeOutcome.passed()
               : failed(output.output());
    }

    private static ProbeOutcome failed(String text) {
        return text.contains(MISSING_IMAGE) || text.contains(NO_SUCH_IMAGE)
               ? ProbeOutcome.probeOutcome(ProbeOutcome.Kind.INFRA, oneLine(text))
               : unavailable(text);
    }

    private static ProbeOutcome unavailable(String text) {
        return ProbeOutcome.probeOutcome(ProbeOutcome.Kind.UNAVAILABLE, oneLine(text));
    }

    private static String oneLine(String text) {
        var squeezed = HostText.squeezed(text);

        return squeezed.length() > REASON_WIDTH
               ? squeezed.substring(0, REASON_WIDTH)
               : squeezed;
    }
}
