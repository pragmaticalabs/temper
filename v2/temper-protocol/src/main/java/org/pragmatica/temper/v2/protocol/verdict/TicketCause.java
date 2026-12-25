package org.pragmatica.temper.v2.protocol.verdict;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.wire.WireName;


/// VR9's `cause`: why a ticket is red or not finished. The infrastructure classes are `oom`, `docker-restart`, `orphaned`, `deps-transfer` (#538: a dependency download broken in transport),
/// `killed` and `disk`; `archive-failed` (C-378) names a ticket whose report archive failed twice, so it was sealed without one: the agent's own failure, never taken for an orphan; `bootstrap` is a failed `--bootstrap` pre-step (#379), a red run of the job's own setup and not of the product under test; `deps-unresolved` (#438) is a build or mutate control that ended on an unresolved dependency or plugin: the log cannot tell a missing host seed from a change naming an artifact that does not exist, so it is never called infra; `oom-jvm` (#484) is a run that exited non-zero with a JVM's own `OutOfMemoryError` in its build log and no kernel kill of its own: the JVM's heap or metaspace limit, not the run's memory limit (`oom-own`); `no-output` (#596) is a job that hung while no test ran and was ended for it, infrastructure and named apart from `orphaned`; `product` is the default of a red verdict nothing else explains.
public enum TicketCause implements WireName {
    HOST_SILENT("host-silent"),
    REFUSED("refused"),
    CANCELLED("cancelled"),
    EXPIRED("expired"),
    OOM("oom"),
    DOCKER_RESTART("docker-restart"),
    ORPHANED("orphaned"),
    ARCHIVE_FAILED("archive-failed"),
    KILLED("killed"),
    TIMEOUT("timeout"),
    OOM_OWN("oom-own"),
    OOM_JVM("oom-jvm"),
    DISK("disk"),
    BOOTSTRAP("bootstrap"),
    DOCKER_UNAVAILABLE("docker-unavailable"),
    DOCKER_PROBE_INFRA("docker-probe-infra"),
    DEPS_UNRESOLVED("deps-unresolved"),
    UNDECIDED("undecided"),
    DEPS_TRANSFER("deps-transfer"),
    NO_OUTPUT("no-output"),
    PRODUCT("product"),
    NONE("none");
    private static final Fn1<Cause, String> UNKNOWN = Causes.forOneValue("Unknown cause: %s");
    private final String text;
    TicketCause(String text) {
        this.text = text;
    }
    @Override
    public String text() {
        return text;
    }
    /// C-T538 and its addendum: `deps-transfer`, `docker-restart`, `orphaned` and `no-output` (#596, as `LOST(start-failed)` does) re-book once; `disk` once and only onto another host; `oom` once (O-1224): the run's own limit does not explain that kill, a neighbour or the host does, and `--mem` cannot help. MARKED GUESS: `oomd` and `standing-oom` too, not only `queue-oom` and `host-oom`. `oom-own` and `oom-jvm` never (the lane raises `--mem`); an own-limit kill of a run booked below what it asked is re-booked by the controller (`Rebooks`, temper#576).
    /// `killed` never re-books: its record cannot tell a platform kill (drain, reaper) from an operator's stop, so the split is #541.
    /// Every other cause is a result of the ticket itself or not a seal.
    public Rebook rebook() {
        return switch (this) {
            case DEPS_TRANSFER, DOCKER_RESTART, ORPHANED, NO_OUTPUT, OOM -> Rebook.ONCE;
            case DISK -> Rebook.OTHER_HOST;
            case HOST_SILENT, REFUSED, CANCELLED, EXPIRED, ARCHIVE_FAILED, KILLED, TIMEOUT, OOM_OWN, OOM_JVM, BOOTSTRAP, DOCKER_UNAVAILABLE, DOCKER_PROBE_INFRA, DEPS_UNRESOLVED, UNDECIDED, PRODUCT, NONE -> Rebook.NO;
        };
    }
    public static Result<TicketCause> ticketCause(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
}
