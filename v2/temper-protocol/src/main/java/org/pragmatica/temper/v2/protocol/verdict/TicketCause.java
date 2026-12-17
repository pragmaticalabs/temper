package org.pragmatica.temper.v2.protocol.verdict;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.wire.WireName;


/// VR9's `cause`: why a ticket is red or not finished. The infrastructure classes are `oom`, `docker-restart`, `orphaned`,
/// `killed` and `disk`; `archive-failed` (C-378) names a ticket whose report archive failed twice, so it was sealed without one: the agent's own failure, never taken for an orphan; `bootstrap` is a failed `--bootstrap` pre-step (#379), a red run of the job's own setup and not of the product under test; `control-not-built`, `control-compile`, `control-failures` and `control-uncredited` (#457) name which leg of a mutate control was red (the build did not run, it did not compile, a testcase failed, or an expected class ran no testcase; the last is a spec cause), and `control-red` is a red control whose record names no leg (an agent from before #457); a red control is never `product`, since it says nothing of the product under test; `deps-unresolved` (#438) is a build or mutate control that ended on an unresolved dependency or plugin: the log cannot tell a missing host seed from a change naming an artifact that does not exist, so it is never called infra; `product` is the default of a red verdict nothing else explains.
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
    DISK("disk"),
    BOOTSTRAP("bootstrap"),
    DEPS_UNRESOLVED("deps-unresolved"),
    CONTROL_NOT_BUILT("control-not-built"),
    CONTROL_COMPILE("control-compile"),
    CONTROL_FAILURES("control-failures"),
    CONTROL_UNCREDITED("control-uncredited"),
    CONTROL_RED("control-red"),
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
    public static Result<TicketCause> ticketCause(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
}
