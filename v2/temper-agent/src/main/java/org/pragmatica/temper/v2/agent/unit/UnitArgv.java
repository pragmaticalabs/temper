package org.pragmatica.temper.v2.agent.unit;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;


/// The `systemd-run` argument vector of a job unit (design AD5, IB1 step 4), the one place it is written. This is the
/// red-first skeleton: it names the unit and runs the script and carries none of the confinement lines yet.
public record UnitArgv(String uid, String jobScript) {
    public UnitArgv(String uid, String jobScript) {
        this.uid = uid;
        this.jobScript = jobScript;
        Components.nonNull(this);
    }

    /// The argv builder of uid `<T>` (digits) and the absolute path of `job.sh`.
    public static Result<UnitArgv> unitArgv(String uid, String jobScript) {
        return Result.success(new UnitArgv(uid, jobScript));
    }

    /// The unit name of a ticket, as the book and `systemctl` spell it.
    public static String unitName(String ticket) {
        return "temper-job-" + ticket;
    }

    /// The `systemd-run` vector of the offer's unit.
    public Result<List<String>> start(Offer offer) {
        return Result.success(List.of("systemd-run",
                                      "--user",
                                      "--unit=" + unitName(offer.id().text()),
                                      jobScript));
    }
}
