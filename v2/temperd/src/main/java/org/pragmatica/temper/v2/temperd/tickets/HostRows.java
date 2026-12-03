package org.pragmatica.temper.v2.temperd.tickets;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;

import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.Fleet;
import org.pragmatica.temper.v2.controller.Host;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.HostState;
import org.pragmatica.temper.v2.controller.Report;
import org.pragmatica.temper.v2.controller.TunnelEvent;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.tickets.TicketsError.CorruptRow;


/// The `hosts` table as the Tickets slice reads it: the whole [Fleet] (a handful of rows), because a `RUNNING` ticket's
/// derived state (IB5, `HostSilence`) reads its lease's host. MARKED GUESSES (V001 does not fix them): `state` is the
/// [HostState] name, `tunnel` is [TunnelEvent] and `report` is [Report], each as the protocol's JSON writes it. This slice
/// never writes a host.
public sealed interface HostRows {
    String TABLE = "hosts";

    String SELECT = "SELECT name, state, h_nominal, epoch, epoch IS NOT NULL AS epoch_set, last_poll, last_poll IS NOT NULL AS last_poll_set,"
                  + " tunnel::text AS tunnel, tunnel IS NOT NULL AS tunnel_set, report::text AS report, report IS NOT NULL AS report_set FROM hosts";

    /// The columns of one row, before any is parsed.
    record Raw(String name,
               String state,
               long hNominal,
               Option<Long> epoch,
               Option<Instant> lastPoll,
               Option<String> tunnel,
               Option<String> report) {
        public static Raw raw(String name,
                              String state,
                              long hNominal,
                              Option<Long> epoch,
                              Option<Instant> lastPoll,
                              Option<String> tunnel,
                              Option<String> report) {
            return new Raw(name, state, hNominal, epoch, lastPoll, tunnel, report);
        }

        Result<Host> parsed() {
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

        private Host assembled(HostName hostName,
                               HostState parsedState,
                               Option<UtcInstant> polled,
                               Option<TunnelEvent> event,
                               Option<Report> last) {
            return Host.host(hostName, parsedState, hNominal, epoch, polled, event, last);
        }
    }

    static Promise<Fleet> fleet(SqlConnector connector) {
        return connector.queryList(SELECT, HostRows::host)
                        .map(Fleet::fleet);
    }

    private static Result<Host> host(RowAccessor row) {
        return Result.all(row.getString("name"),
                          row.getString("state"),
                          row.getLong("h_nominal"),
                          Parsing.nullable(row, "epoch", Long.class),
                          instant(row),
                          Parsing.nullable(row, "tunnel", String.class),
                          Parsing.nullable(row, "report", String.class))
                     .map(Raw::raw)
                     .flatMap(Raw::parsed);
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
