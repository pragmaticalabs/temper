package org.pragmatica.temper.v2.protocol.record;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.wire.WireName;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;


/// The kill attribution of one run's window, computed by the agent by AD5a's table (the counter deltas it read are the
/// record's `WindowDeltas`). `lostReason()` is VR1 rule 3's set: the explanations that leave the run's own limit out, each
/// of which turns a run that would not pass into `LOST`. `none`, `own` and `other` leave the run's own outcome. `unreadable` is a window whose own counters could not be read at the seal (the run's cgroup is gone): no explanation is claimed, and a run that exited by itself keeps its own outcome.
public enum WindowKills implements WireName {
    NONE("none"),
    OWN("own"),
    OTHER("other"),
    DOCKER_RESTART("docker-restart"),
    HOST_OOM("host-oom"),
    OOMD("oomd"),
    STANDING_OOM("standing-oom"),
    QUEUE_OOM("queue-oom"),
    UNREADABLE("unreadable");
    private static final Fn1<Cause, String> UNKNOWN = Causes.forOneValue("Unknown window value: %s");
    private final String text;
    WindowKills(String text) {
        this.text = text;
    }
    @Override
    public String text() {
        return text;
    }
    public static Result<WindowKills> windowKills(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
    /// The `LOST` reason this window explains; `none` for the windows that leave the run's own outcome.
    public Option<LostReason> lostReason() {
        return switch (this) {
            case DOCKER_RESTART -> some(LostReason.DOCKER_RESTART);
            case HOST_OOM -> some(LostReason.HOST_OOM);
            case OOMD -> some(LostReason.OOMD);
            case STANDING_OOM -> some(LostReason.STANDING_OOM);
            case QUEUE_OOM -> some(LostReason.QUEUE_OOM);
            case NONE, OWN, OTHER, UNREADABLE -> none();
        };
    }
}
