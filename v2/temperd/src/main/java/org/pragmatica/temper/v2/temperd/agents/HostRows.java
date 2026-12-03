package org.pragmatica.temper.v2.temperd.agents;

import java.util.Arrays;

import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.controller.Host;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.HostState;
import org.pragmatica.temper.v2.controller.Report;
import org.pragmatica.temper.v2.controller.TunnelEvent;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// The `hosts` table as the core's [Host], with the row's `answer_seq` (MARKED GUESS: V002's counter of answers given to the
/// host; the agent reads it as `answer_seq`). The poll writes `state`, `epoch`, `last_poll`, `report` and `answer_seq`; `tunnel`
/// and `h_nominal` belong to other writers, so the UPDATE leaves them alone.
record HostRows(Host host, long answerSeq) {
    static final String SELECT = "SELECT name, state, h_nominal, COALESCE(epoch, 0) AS epoch, COALESCE(" + TicketRows.utc("last_poll")
                               + ", '') AS last_poll, COALESCE(tunnel::text, '') AS tunnel,"
                               + " COALESCE(report::text, '') AS report, answer_seq FROM hosts";

    static final String UPDATE = "UPDATE hosts SET state = ?, epoch = ?, last_poll = ?, report = ?::jsonb, answer_seq = ?"
                               + " WHERE name = ?";

    static final String INSERT = "INSERT INTO hosts(name, state, h_nominal, answer_seq) VALUES (?, 'NEW', ?, 0)"
                               + " ON CONFLICT (name) DO NOTHING";

    private static final Fn1<Cause, String> UNKNOWN_HOST_STATE = Causes.forOneValue("A hosts row names a state the controller does not know: %s");

    private static final Cause NOT_POLLED = Causes.cause("A host row is written by a poll that left no report and no last_poll");

    static HostRows hostRows(Host host, long answerSeq) {
        return new HostRows(host, answerSeq);
    }

    static Result<HostRows> hostRows(RowAccessor row) {
        return Result.all(host(row),
                          row.getLong("answer_seq"))
                     .map(HostRows::hostRows);
    }

    /// The UPDATE parameters of the host this poll left: `answerSeq` is the one the answer carries.
    static Result<Object[]> update(Host host, long answerSeq) {
        return Result.all(host.report().toResult(NOT_POLLED).flatMap(report -> Wire.MAPPER.writeAsString(report)),
                          host.lastPoll().toResult(NOT_POLLED).map(UtcInstant::value))
                     .map((report, at) -> new Object[]{host.state()
                                                           .name(), host.epoch()
                                                                        .or(0L), at, report, answerSeq, host.name()
                                                                                                            .text()});
    }

    private static Result<Host> host(RowAccessor row) {
        return Result.all(row.getString("name").flatMap(HostName::hostName),
                          row.getString("state").flatMap(HostRows::state),
                          row.getLong("h_nominal"),
                          row.getLong("epoch").map(HostRows::epoch),
                          row.getString("last_poll").flatMap(HostRows::lastPoll),
                          row.getString("tunnel").flatMap(text -> Wire.optional(text, TunnelEvent.class)),
                          row.getString("report").flatMap(text -> Wire.optional(text, Report.class)))
                     .map(Host::host);
    }

    private static Result<HostState> state(String text) {
        return Option.from(Arrays.stream(HostState.values()).filter(state -> state.name()
                                                                                  .equals(text)).findFirst()).toResult(UNKNOWN_HOST_STATE.apply(text));
    }

    private static Option<Long> epoch(long stored) {
        return Option.option(stored).filter(Verify.Is::positive);
    }

    private static Result<Option<UtcInstant>> lastPoll(String text) {
        return Verify.Is.present(text)
               ? UtcInstant.utcInstant(text).map(Option::some)
               : Result.success(Option.none());
    }
}
