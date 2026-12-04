package org.pragmatica.temper.v2.temperd.tunnel;

import org.pragmatica.aether.resource.db.Sql;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.aether.slice.annotation.Slice;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.ReadClock;
import org.pragmatica.temper.v2.controller.TunnelEvent;
import org.pragmatica.temper.v2.controller.TunnelEvent.Posting;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.rows.ControllerClock;
import org.pragmatica.temper.v2.temperd.tunnel.TunnelError.BadRequest;
import org.pragmatica.temper.v2.temperd.tunnel.TunnelError.NoSuchHost;


/// The Tunnel slice (design 5.3, 11.1, role `tunnel`): the tunnel unit on bigboy posts `starting` from its `ExecStartPre=` and
/// `down(<$SERVICE_RESULT>)` from its `ExecStopPost=`; the slice stores the event and its time in the host's `tunnel` column and
/// nothing else. Nothing posts `up` and nothing stores it: the core's `HostSilence` derives "up" from the order of this event and the
/// host's last poll (the only proof that the forward works end to end is a poll arriving through it). One transaction: the `hosts`
/// row locked `FOR UPDATE` (the lock every host writer takes first), the time read after the lock (one clock per write), the column
/// written. A post that is no event, or names no host, writes nothing. Served routes: [TunnelRoutes].
@Slice
public interface Tunnel {
    /// The command of a tunnel post: which host, and the body as it arrived (raw: the slice parses it, so the refusal is one).
    record TunnelPost(String host, String event) {
        public static TunnelPost tunnelPost(String host, String event) {
            return new TunnelPost(host, event);
        }
    }

    /// The answer of an accepted post: the event as stored and its time.
    record Posted(String host, String event, String at) {
        public static Posted posted(String host, TunnelEvent event) {
            return new Posted(host,
                              event.text(),
                              event.at().text());
        }
    }

    /// Stores the event as the host's `tunnel_event` with the controller's time.
    Promise<Posted> post(TunnelPost command);

    /// The slice over Postgres.
    record tunnel(SqlConnector connector) implements Tunnel {
        static final String LOCKED = "SELECT name FROM hosts WHERE name = ? FOR UPDATE";
        static final String UPDATE = "UPDATE hosts SET tunnel = ?::jsonb WHERE name = ?";

        @Override
        public Promise<Posted> post(TunnelPost command) {
            return Result.all(HostName.hostName(command.host()).mapError(failure -> BadRequest.badRequest("host",
                                                                                                          failure.message())),
                              Posting.posting(command.event()))
                         .async()
                         .flatMap((name, posting) -> connector.transactional(transaction -> stored(transaction,
                                                                                                   name,
                                                                                                   posting)));
        }

        private static Promise<Posted> stored(SqlConnector transaction, HostName name, Posting posting) {
            return transaction.queryOptional(LOCKED,
                                             row -> row.getString("name"),
                                             name.text())
                              .flatMap(found -> found.async(NoSuchHost.noSuchHost(name.text())))
                              .flatMap(_ -> now())
                              .map(posting::at)
                              .flatMap(event -> written(transaction, name, event));
        }

        /// The one instant of the post, read after the host row's lock: the event's time.
        private static Promise<UtcInstant> now() {
            return ControllerClock.read()
                                  .map(ReadClock::now)
                                  .async();
        }

        private static Promise<Posted> written(SqlConnector transaction, HostName name, TunnelEvent event) {
            return ProtocolJson.mapper()
                               .writeAsString(event)
                               .async()
                               .flatMap(json -> transaction.update(UPDATE,
                                                                   json,
                                                                   name.text()))
                               .map(_ -> Posted.posted(name.text(),
                                                       event));
        }
    }

    static Tunnel tunnel(@Sql SqlConnector connector) {
        return new tunnel(connector);
    }
}
