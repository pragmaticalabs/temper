package org.pragmatica.temper.v2.protocol.record;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.wire.WireName;


/// The reason of `LOST(reason)`: the kill windows AD5a attributes to something other than the run's own limit, the signal of
/// a stop no cancel asked for (C-V1), and the ways a ticket is orphaned (VR9 row 5). `start-failed` (C-POLL-ISOLATE-A): the agent never started the ticket's unit before its run deadline; MARKED GUESS: the spelling and the row. `host-unsealed` (#329, the controller's backstop): the row was still RUNNING past the run deadline plus the controller's grace, so the host that holds it never sealed it; written by the controller, never by an agent. `findings-absent` (C-SEAL-FINDINGS): the unit exited 0 and its findings were not read, so neither a pass nor a failure can be stated; MARKED GUESS: the spelling and the row. `archive-failed` (C-378): the ticket's archive failed twice (an error or an `Error` while it was built, counted durably per ticket), so the agent seals it without an archive instead of trying again; written by the agent, never by the controller. `no-output` (#596): the job hung (no log, no CPU, no file of its workspace moved) while provably no test ran, and `job.sh` ended it; derived by the rules from the cause the agent sealed, so the controller must know the word before an agent writes it.
public enum LostReason implements WireName {
    DOCKER_RESTART("docker-restart"),
    HOST_OOM("host-oom"),
    OOMD("oomd"),
    STANDING_OOM("standing-oom"),
    QUEUE_OOM("queue-oom"),
    SIGNAL("signal"),
    UNIT_VANISHED("unit-vanished"),
    AGENT_UNKNOWN("agent-unknown"),
    HOST_RETIRED("host-retired"),
    START_FAILED("start-failed"),
    FINDINGS_ABSENT("findings-absent"),
    HOST_UNSEALED("host-unsealed"),
    ARCHIVE_FAILED("archive-failed"),
    DOCKER_UNAVAILABLE("docker-unavailable"),
    DOCKER_PROBE_INFRA("docker-probe-infra"),
    NO_OUTPUT("no-output");
    private static final Fn1<Cause, String> UNKNOWN = Causes.forOneValue("Unknown lost reason: %s");
    private final String text;
    LostReason(String text) {
        this.text = text;
    }
    @Override
    public String text() {
        return text;
    }
    public static Result<LostReason> lostReason(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
}
