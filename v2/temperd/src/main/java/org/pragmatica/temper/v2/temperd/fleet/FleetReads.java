package org.pragmatica.temper.v2.temperd.fleet;

import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.aether.resource.db.Sql;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.aether.slice.annotation.Slice;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.Alarm;
import org.pragmatica.temper.v2.controller.Alarms;
import org.pragmatica.temper.v2.controller.Fleet;
import org.pragmatica.temper.v2.controller.Host;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.HostSilence;
import org.pragmatica.temper.v2.controller.Overbook;
import org.pragmatica.temper.v2.controller.ReadClock;
import org.pragmatica.temper.v2.controller.Report;
import org.pragmatica.temper.v2.controller.SilenceCause;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TunnelEvent;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Repo;
import org.pragmatica.temper.v2.temperd.fault.FaultLog;
import org.pragmatica.temper.v2.temperd.rows.BookingModes;
import org.pragmatica.temper.v2.temperd.rows.ControllerClock;
import org.pragmatica.temper.v2.temperd.rows.HostRows;
import org.pragmatica.temper.v2.temperd.rows.RepoRows;
import org.pragmatica.temper.v2.temperd.rows.RowRead;
import org.pragmatica.temper.v2.temperd.rows.TicketRows;
import org.pragmatica.temper.v2.temperd.rows.UnreadableRows;


/// The read half of the Fleet slice (design 11.1: `GET /api/v1/hosts`, `GET /api/v1/alarms`, and `GET /api/v1/repos`). A slice reads rows and calls the
/// core: silence is `HostSilence`'s derivation (IB5) and the alarm list is `Alarms.list`, both computed on this read from the
/// rows and never stored. The host writes (tunnel, drain, retire, readmit) and the lane reads are other lanes' slices.
/// MARKED GUESSES: the slice is named `FleetReads` because the core's `Fleet` is the rows record; `side-by-side-overdue` reads
/// no `cutover_started_at` row and no terms list yet (no table holds them on this branch), so it never opens here; the two
/// reads of one alarm list are not one snapshot (read committed, as the Tickets slice's list).
@Slice
public interface FleetReads {
    /// One host as `GET /api/v1/hosts` serves it. `stale` is `STALE` (IB5): a live host silent past `T` of
    /// `max(last_poll, controller_started_at)`; `cause` is present exactly then (`tunnel-down` when the tunnel event is newer than
    /// the last poll, else `agent-silent`, §5.3).
    record HostServed(String name,
                      String state,
                      Option<Long> epoch,
                      Option<UtcInstant> lastPoll,
                      boolean stale,
                      Option<String> cause,
                      Option<String> tunnelEvent,
                      Option<UtcInstant> tunnelEventAt,
                      List<String> localAlarms,
                      Option<Integer> overbookPercent,
                      Option<Integer> overbookJobs,
                      Option<Boolean> smallSlot,
                      Option<List<SlotJob>> slotJobs,
                      Option<Long> memoryLimit) {
        public static HostServed hostServed(String name,
                                            String state,
                                            Option<Long> epoch,
                                            Option<UtcInstant> lastPoll,
                                            boolean stale,
                                            Option<String> cause,
                                            Option<String> tunnelEvent,
                                            Option<UtcInstant> tunnelEventAt,
                                            List<String> localAlarms,
                                            Option<Integer> overbookPercent,
                                            Option<Integer> overbookJobs,
                                            Option<Boolean> smallSlot,
                                            Option<List<SlotJob>> slotJobs,
                                            Option<Long> memoryLimit) {
            return new HostServed(name,
                                  state,
                                  epoch,
                                  lastPoll,
                                  stale,
                                  cause,
                                  tunnelEvent,
                                  tunnelEventAt,
                                  List.copyOf(localAlarms),
                                  overbookPercent,
                                  overbookJobs,
                                  smallSlot,
                                  slotJobs.map(List::copyOf),
                                  memoryLimit);
        }

        static HostServed served(Host host, ReadClock clock, List<Ticket> slotRunning) {
            return hostServed(host.name().text(),
                              host.state().name(),
                              host.epoch(),
                              host.lastPoll(),
                              HostSilence.stale(host, clock),
                              staleCause(host, clock),
                              host.tunnel().map(TunnelEvent::text),
                              host.tunnel().map(TunnelEvent::at),
                              host.report().map(Report::localAlarms).or(List.of()),
                              host.overbook().map(Overbook::percent),
                              host.overbook().map(Overbook::jobs),
                              switched(host),
                              jobsOn(host, clock, slotRunning),
                              host.memoryLimit());
        }

        private static Option<Boolean> switched(Host host) {
            return host.smallSlot()
                   ? Option.some(true)
                   : Option.none();
        }

        /// The jobs that run in the slot of `host`, whether or not its switch is still on; none when there is none.
        private static Option<List<SlotJob>> jobsOn(Host host, ReadClock clock, List<Ticket> slotRunning) {
            var jobs = slotRunning.stream()
                                  .filter(ticket -> runsOn(ticket,
                                                           host.name()))
                                  .map(ticket -> SlotJob.served(ticket, clock))
                                  .toList();

            return Option.some(jobs).filter(found -> !found.isEmpty());
        }

        private static boolean runsOn(Ticket ticket, HostName host) {
            return ticket.state() instanceof Running running && running.host()
                                                                       .equals(host);
        }

        private static Option<String> staleCause(Host host, ReadClock clock) {
            return HostSilence.stale(host, clock)
                   ? HostSilence.silence(host, clock).map(SilenceCause::text)
                   : Option.none();
        }
    }

    /// A job of the small slot (temper#624): `over` is stated once it has run for [#OVER]; nothing is killed for it.
    record SlotJob(String id, Option<UtcInstant> started, Option<Boolean> over) {
        public static final Duration OVER = Duration.ofMinutes(10);

        public static SlotJob slotJob(String id, Option<UtcInstant> started, Option<Boolean> over) {
            return new SlotJob(id, started, over);
        }

        static SlotJob served(Ticket ticket, ReadClock clock) {
            var started = ticket.state() instanceof Running running
                          ? running.since()
                          : Option.<UtcInstant> none();

            return slotJob(ticket.id().text(),
                           started,
                           overdue(started, clock));
        }

        private static Option<Boolean> overdue(Option<UtcInstant> started, ReadClock clock) {
            return started.map(since -> clock.pastBy(since, OVER))
                          .filter(over -> over);
        }
    }

    /// One open alarm as `GET /api/v1/alarms` serves it: `id` is the alarm's text (`host-stale(cloudbb-9)`), the one a push
    /// compares to find a new alarm.
    record AlarmServed(String id, String name, Option<String> subject) {
        public static AlarmServed alarmServed(String id, String name, Option<String> subject) {
            return new AlarmServed(id, name, subject);
        }

        static AlarmServed served(Alarm alarm) {
            return alarmServed(alarm.text(), alarm.name(), alarm.subject());
        }
    }

    Promise<List<HostServed>> hosts();
    Promise<List<AlarmServed>> alarms();
    /// The repositories a build may name.
    Promise<List<Repo>> repos();

    static FleetReads fleetReads(@Sql SqlConnector connector) {
        return new fleetReads(connector);
    }

    record fleetReads(SqlConnector connector) implements FleetReads {
        /// RP-B: the tickets with a refused upload that no stored record has closed (`upload-refused(<id>)`).
        private static final String REFUSED_UPLOADS = "SELECT r.id FROM upload_refusals r"
                                                    + " WHERE NOT EXISTS (SELECT 1 FROM records WHERE records.id = r.id) ORDER BY r.id";

        /// RP-B: the tickets a later `sealed[]` contradicted (`sealed-hash-conflict(<id>)`).
        private static final String CONFLICTED = "SELECT id FROM sealed_hash_conflicts ORDER BY id";

        /// Nothing changes a final seal, so its alarm would stay open for ever and hide the next one. No row tells when a lane is closed, so the alarm ends by time.
        private static final String SEALED_WITHIN_A_DAY = " AND (state_detail->>'at')::timestamptz > now() - interval '24 hours'";

        /// #538: the re-books that sealed with a re-bookable cause again (`rebook-exhausted(<original>,<id>)`), for 24 hours after the seal.
        private static final String EXHAUSTED = "SELECT rebook_of, id FROM tickets WHERE rebook_final AND rebook_of IS NOT NULL" + SEALED_WITHIN_A_DAY
                                              + " ORDER BY id";

        /// #538: the originals that sealed on a full disk with no other host (`rebook-no-host(<id>)`), for 24 hours after the seal.
        private static final String NO_HOST = "SELECT id FROM tickets WHERE rebook_final AND rebook_of IS NULL" + SEALED_WITHIN_A_DAY
                                            + " ORDER BY id";

        /// The queue, and the `RUNNING` rows: `slot-unfilled` counts a host's jobs against its limit (O-1224).
        private static final String OPEN_TICKETS = TicketRows.SELECT_ROWS
                                                 + " WHERE t.state IN ('WAITING', 'OFFERED', 'RUNNING') ORDER BY t.id";

        private static final String SLOT_RUNNING = TicketRows.SELECT_ROWS
                                                 + " WHERE t.state = 'RUNNING' AND t.state_detail->>'slot' = 'true' ORDER BY t.id";

        @Override
        public Promise<List<HostServed>> hosts() {
            return Promise.all(ControllerClock.read().async(),
                               HostRows.fleet(connector),
                               connector.queryList(SLOT_RUNNING,
                                                   RowRead.reading(TicketRows::ticket)))
                          .map(fleetReads::hostsServed);
        }

        @Override
        public Promise<List<AlarmServed>> alarms() {
            return Promise.all(ControllerClock.read().async(),
                               HostRows.fleet(connector),
                               connector.queryList(OPEN_TICKETS,
                                                   RowRead.reading(TicketRows::ticket)),
                               connector.queryList(REFUSED_UPLOADS,
                                                   row -> row.getString("id")
                                                             .flatMap(TicketId::ticketId)),
                               connector.queryList(CONFLICTED,
                                                   row -> row.getString("id")
                                                             .flatMap(TicketId::ticketId)),
                               connector.queryList(EXHAUSTED,
                                                   row -> Result.all(row.getString("rebook_of")
                                                                        .flatMap(TicketId::ticketId),
                                                                     row.getString("id").flatMap(TicketId::ticketId))
                                                                .map(Alarms.RebookPair::rebookPair)),
                               connector.queryList(NO_HOST,
                                                   row -> row.getString("id")
                                                             .flatMap(TicketId::ticketId)))
                          .flatMap(this::alarmsServed);
        }

        @Override
        public Promise<List<Repo>> repos() {
            return RepoRows.list(connector);
        }

        /// An unreadable row is left out of the slot jobs; reading it raised its alarm.
        private static List<HostServed> hostsServed(ReadClock clock, Fleet fleet, List<RowRead<Ticket>> running) {
            var decoded = running.stream().flatMap(RowRead::decodedOnly).toList();

            return fleet.hosts()
                        .stream()
                        .map(host -> HostServed.served(host, clock, decoded))
                        .toList();
        }

        /// The unreadable ids are asked for after the open rows were read, which may have met one.
        private Promise<List<AlarmServed>> alarmsServed(ReadClock clock,
                                                        Fleet fleet,
                                                        List<RowRead<Ticket>> open,
                                                        List<TicketId> refused,
                                                        List<TicketId> conflicted,
                                                        List<Alarms.RebookPair> exhausted,
                                                        List<TicketId> stranded) {
            var decoded = open.stream().flatMap(RowRead::decodedOnly).toList();
            var raised = raised(clock, fleet, decoded, refused, conflicted, exhausted, stranded);

            return Promise.all(UnreadableRows.open(connector),
                               BookingModes.offCause(connector))
                          .map((unreadable, offCause) -> served(raised, unreadable, offCause));
        }

        private static List<AlarmServed> served(List<Alarm> raised, List<String> unreadable, Option<String> offCause) {
            return FaultLog.alarms(Stream.of(raised,
                                             Alarms.ticketUnreadable(unreadable),
                                             Alarms.bookingSwitchedOff(offCause))
                                         .flatMap(List::stream)
                                         .toList())
                           .stream()
                           .map(AlarmServed::served)
                           .toList();
        }

        private static List<Alarm> raised(ReadClock clock,
                                          Fleet fleet,
                                          List<Ticket> open,
                                          List<TicketId> refused,
                                          List<TicketId> conflicted,
                                          List<Alarms.RebookPair> exhausted,
                                          List<TicketId> stranded) {
            return Stream.concat(Alarms.list(open,
                                             fleet,
                                             Option.none(),
                                             List.of(),
                                             clock).stream(),
                                 Stream.concat(Alarms.uploadRefused(refused).stream(),
                                               Stream.concat(Alarms.sealedHashConflict(conflicted).stream(),
                                                             Stream.concat(Alarms.rebookExhausted(exhausted).stream(),
                                                                           Alarms.rebookNoHost(stranded).stream()))))
                         .toList();
        }
    }
}
