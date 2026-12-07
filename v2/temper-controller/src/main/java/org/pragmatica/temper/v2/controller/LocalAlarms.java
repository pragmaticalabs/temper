package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.controller.ControllerError.LocalAlarmsOutOfBound;
import org.pragmatica.temper.v2.protocol.poll.PollBody;


/// C-V228-R2, the bound of an agent's `local_alarms[]` at poll intake. An alarm name is the agent's free string and the controller
/// writes it to the host's report row and, on every read of the alarms, to the journal, so the controller bounds it itself,
/// whatever the agent sends: at most [#COUNT_LIMIT] alarms, each at most [#WIDTH_LIMIT] characters. The agent's own cap of 16 lines
/// of 200 characters (its failure lines, besides the guard alarms) is inside both; it is not the enforcer. A poll over either bound is
/// refused whole (`400`, [LocalAlarmsOutOfBound]) and the caller stores nothing of it: a cut would answer a poll whose report is
/// not what the agent sent. MARKED GUESS: the count of 64 (16 failure lines and the guard and drift alarm names, with room).
public sealed interface LocalAlarms {
    long COUNT_LIMIT = 64;
    long WIDTH_LIMIT = 200;

    /// The poll itself when its alarms are inside both bounds.
    static Result<PollBody> bounded(PollBody poll) {
        return within(poll.localAlarms().size(),
                      "count",
                      COUNT_LIMIT).flatMap(_ -> within(widest(poll.localAlarms()),
                                                       "widest alarm in characters",
                                                       WIDTH_LIMIT))
                     .map(_ -> poll);
    }

    private static Result<Long> within(long found, String what, long limit) {
        return Verify.ensure(found,
                             Verify.Is::lessThanOrEqualTo,
                             limit,
                             size -> LocalAlarmsOutOfBound.localAlarmsOutOfBound(what, size, limit));
    }

    private static long widest(List<String> alarms) {
        return alarms.stream()
                     .mapToLong(String::length)
                     .max()
                     .orElse(0);
    }

    record unused() implements LocalAlarms {}
}
