package org.pragmatica.temper.v2.temperd.rows;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;

import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.controller.Fleet;
import org.pragmatica.temper.v2.controller.Host;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.HostState;
import org.pragmatica.temper.v2.controller.Overbook;
import org.pragmatica.temper.v2.controller.Report;
import org.pragmatica.temper.v2.controller.TunnelEvent;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.rows.RowsError.CorruptRow;


/// The `hosts` table as the slices read and write it: the one SELECT, the one row decode into the core's [Host] with the row's
/// `answer_seq` ([Stored]), the whole [Fleet] for the Tickets slice (a handful of rows; a `RUNNING` ticket's derived state, IB5
/// `HostSilence`, reads its lease's host) and the statements the Agents slice's poll writes. MARKED GUESSES (V001 does not fix
/// them): `state` is the [HostState] name, `tunnel` is [TunnelEvent] and `report` is [Report], each as the protocol's JSON
/// writes it, `answer_seq` (V003) is the count of answers given to the host. The poll writes `state`, `epoch`, `last_poll`,
/// `report`, `answer_seq` and `h_nominal` (which `Host.reported` moves once, from unset 0 to the first known headroom); `tunnel` belongs to another writer, so [#UPDATE] leaves it alone. The overbook pair
/// (V016) belongs to the admin act: the SELECT reads it, and neither [#UPDATE] nor [#INSERT] names it, so no poll can write it away. The small slot's switch
/// (V017) is the same: an absent value is off. So is the memory limit (V019): an absent one limits nothing.
public sealed interface HostRows {
    String TABLE = "hosts";

    String SELECT = "SELECT name, state, h_nominal, epoch, epoch IS NOT NULL AS epoch_set, last_poll, last_poll IS NOT NULL AS last_poll_set,"
                  + " tunnel::text AS tunnel, tunnel IS NOT NULL AS tunnel_set, report::text AS report, report IS NOT NULL AS report_set, answer_seq,"
                  + " overbook_percent, overbook_percent IS NOT NULL AS overbook_percent_set, overbook_jobs, overbook_jobs IS NOT NULL AS overbook_jobs_set,"
                  + " small_slot, small_slot IS NOT NULL AS small_slot_set,"
                  + " memory_limit, memory_limit IS NOT NULL AS memory_limit_set"
                  + " FROM hosts";

    String UPDATE = "UPDATE hosts SET state = ?, epoch = ?, last_poll = ?, report = ?::jsonb, answer_seq = ?, h_nominal = ? WHERE name = ?";

    String INSERT = "INSERT INTO hosts(name, state, h_nominal, answer_seq) VALUES (?, 'NEW', ?, 0) ON CONFLICT (name) DO NOTHING";

    Cause NOT_POLLED = Causes.cause("A host row is written by a poll that left no report and no last_poll");

    /// A host as stored: the core's row and the count of answers given to it.
    record Stored(Host host, long answerSeq) {
        public static Stored stored(Host host, long answerSeq) {
            return new Stored(host, answerSeq);
        }

        Stored withOverbook(Option<Overbook> pair) {
            return stored(host.withOverbook(pair), answerSeq);
        }

        Stored withSmallSlot(Option<Boolean> on) {
            return stored(host.withSmallSlot(on.or(false)),
                          answerSeq);
        }

        Stored withMemoryLimit(Option<Long> bytes) {
            return stored(host.withMemoryLimit(bytes), answerSeq);
        }
    }

    /// The columns of one row, before any is parsed.
    record Raw(String name,
               String state,
               long hNominal,
               Option<Long> epoch,
               Option<Instant> lastPoll,
               Option<String> tunnel,
               Option<String> report,
               long answerSeq) {
        public static Raw raw(String name,
                              String state,
                              long hNominal,
                              Option<Long> epoch,
                              Option<Instant> lastPoll,
                              Option<String> tunnel,
                              Option<String> report,
                              long answerSeq) {
            return new Raw(name, state, hNominal, epoch, lastPoll, tunnel, report, answerSeq);
        }

        Result<Stored> parsed() {
            return Result.all(HostName.hostName(name),
                              hostState(state),
                              Parsing.optionally(lastPoll, UtcInstant::utcInstant),
                              Parsing.optionally(tunnel, HostRows::tunnel),
                              Parsing.optionally(report, HostRows::report))
                         .map(this::assembled)
                         .mapError(cause -> CorruptRow.corruptRow(TABLE,
                                                                  name,
                                                                  cause.message()));
        }

        private Stored assembled(HostName hostName,
                                 HostState parsedState,
                                 Option<UtcInstant> polled,
                                 Option<TunnelEvent> event,
                                 Option<Report> last) {
            return Stored.stored(Host.host(hostName,
                                           parsedState,
                                           hNominal,
                                           epoch.filter(Verify.Is::positive),
                                           polled,
                                           event,
                                           last),
                                 answerSeq);
        }
    }

    static Promise<Fleet> fleet(SqlConnector connector) {
        return connector.queryList(SELECT, HostRows::stored)
                        .map(HostRows::fleetOf);
    }

    /// The UPDATE parameters of the host a poll left: `answerSeq` is the one the answer carries. An `epoch` of none is stored as 0,
    /// which the decode reads back as none.
    static Result<Object[]> update(Host host, long answerSeq) {
        return Result.all(host.report()
                              .toResult(NOT_POLLED)
                              .flatMap(report -> ProtocolJson.mapper().writeAsString(report)),
                          host.lastPoll().toResult(NOT_POLLED).map(UtcInstant::value))
                     .map((report, at) -> new Object[]{host.state()
                                                           .name(), host.epoch()
                                                                        .or(0L), at, report, answerSeq, host.hNominal(), host.name()
                                                                                                                             .text()});
    }

    /// The row mapper of [#SELECT].
    static Result<Stored> stored(RowAccessor row) {
        return Result.all(row.getString("name"),
                          row.getString("state"),
                          row.getLong("h_nominal"),
                          Parsing.nullable(row, "epoch", Long.class),
                          instant(row),
                          Parsing.nullable(row, "tunnel", String.class),
                          Parsing.nullable(row, "report", String.class),
                          row.getLong("answer_seq"))
                     .map(Raw::raw)
                     .flatMap(Raw::parsed)
                     .flatMap(stored -> overbook(row, stored))
                     .flatMap(stored -> smallSlot(row, stored))
                     .flatMap(stored -> memoryLimit(row, stored));
    }

    private static Result<Stored> memoryLimit(RowAccessor row, Stored stored) {
        return Parsing.nullable(row, "memory_limit", Long.class).map(stored::withMemoryLimit);
    }

    private static Result<Stored> smallSlot(RowAccessor row, Stored stored) {
        return Parsing.nullable(row, "small_slot", Boolean.class).map(stored::withSmallSlot);
    }

    private static Result<Stored> overbook(RowAccessor row, Stored stored) {
        return Result.all(Parsing.nullable(row, "overbook_percent", Integer.class),
                          Parsing.nullable(row, "overbook_jobs", Integer.class))
                     .flatMap(HostRows::overbook)
                     .map(stored::withOverbook)
                     .mapError(cause -> CorruptRow.corruptRow(TABLE,
                                                              stored.host().name().text(),
                                                              cause.message()));
    }

    /// V016 keeps both or neither in the row.
    private static Result<Option<Overbook>> overbook(Option<Integer> percent, Option<Integer> jobs) {
        return Option.all(percent, jobs)
                     .map((share, count) -> Overbook.overbook(share, count).map(Option::some))
                     .or(Result.success(Option.none()));
    }

    private static Fleet fleetOf(List<Stored> rows) {
        return Fleet.fleet(rows.stream().map(Stored::host).toList());
    }

    private static Result<Option<Instant>> instant(RowAccessor row) {
        return Parsing.nullable(row, "last_poll", OffsetDateTime.class).map(found -> found.map(OffsetDateTime::toInstant));
    }

    private static Result<HostState> hostState(String text) {
        return Option.from(Arrays.stream(HostState.values())
                                 .filter(candidate -> candidate.name()
                                                               .equals(text))
                                 .findFirst()).toResult(CorruptRow.corruptRow(TABLE, text, "Unknown host state"));
    }

    private static Result<TunnelEvent> tunnel(String json) {
        return ProtocolJson.mapper().readString(json, TunnelEvent.class);
    }

    private static Result<Report> report(String json) {
        return ProtocolJson.mapper().readString(json, Report.class);
    }

    record unused() implements HostRows {}
}
