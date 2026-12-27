package org.pragmatica.temper.v2.temperd.admin;

import org.pragmatica.aether.resource.db.Sql;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.aether.slice.annotation.Slice;
import org.pragmatica.lang.Promise;
import org.pragmatica.temper.v2.protocol.admin.AdminAct;


/// The Admin slice (design 11.1, role `admin`): the admin verbs over hosts (`drain`, `undrain`, `retire`, `readmit`), the enrolment code of a new builder, the admin
/// `cancel` of a ticket and the priority class of a lane (`prio`). Every call carries the Terra key's name and a `cause`
/// (`ours`, `product`, `service`); a call without a valid one is refused before any write, and a call that is accepted commits its
/// effect and exactly one `admin_acts` row in ONE transaction, so an effect never commits without its row (A1, L5). The
/// rules live in `temper-controller` ([org.pragmatica.temper.v2.controller.Host]'s transitions, `Ticket#retiredFrom`,
/// `Ticket#cancelledByRole`); this slice reads rows, calls the core and writes rows. Served routes: [AdminRoutes].
/// Not built here (MARKED GUESS, left): `agent deploy|upload` and `cutover start`, which need columns and semantics the design
/// does not fix (`desired_agent`, `cutover_started_at`).
@Slice
public interface Admin {
    /// The command of a host verb: which host, by which Terra key, for which cause (raw: the slice parses it, so the refusal is one).
    record HostCommand(String host, String key, String cause) {
        public static HostCommand hostCommand(String host, String key, String cause) {
            return new HostCommand(host, key, cause);
        }
    }

    /// The command of the admin cancel: which ticket, by which Terra key, for which cause.
    record CancelCommand(String id, String key, String cause) {
        public static CancelCommand cancelCommand(String id, String key, String cause) {
            return new CancelCommand(id, key, cause);
        }
    }

    /// The command of the lane priority: the lane, its new priority class as text (an integer, negative allowed), the key, the cause.
    record PrioCommand(String lane, String priority, String key, String cause) {
        public static PrioCommand prioCommand(String lane, String priority, String key, String cause) {
            return new PrioCommand(lane, priority, key, cause);
        }
    }

    /// The command of the booking mode (#576): the mode as text, the key, the cause.
    record BookingCommand(String mode, String key, String cause) {
        public static BookingCommand bookingCommand(String mode, String key, String cause) {
            return new BookingCommand(mode, key, cause);
        }
    }

    /// The command of a host's overbooking (O-1224): the host, the percent (or `off`) and the jobs as text, the key, the cause.
    record OverbookCommand(String host, String percent, String jobs, String key, String cause) {
        public static OverbookCommand overbookCommand(String host,
                                                      String percent,
                                                      String jobs,
                                                      String key,
                                                      String cause) {
            return new OverbookCommand(host, percent, jobs, key, cause);
        }
    }

    /// The command of a host's small slot switch (temper#624): the host, `on` or `off` as text, the key, the cause.
    record SmallSlotCommand(String host, String set, String key, String cause) {
        public static SmallSlotCommand smallSlotCommand(String host, String set, String key, String cause) {
            return new SmallSlotCommand(host, set, key, cause);
        }
    }

    /// The command of a host's memory limit: the host, whole GiB or `off` as text, the key, the cause.
    record MemoryLimitCommand(String host, String gib, String key, String cause) {
        public static MemoryLimitCommand memoryLimitCommand(String host, String gib, String key, String cause) {
            return new MemoryLimitCommand(host, gib, key, cause);
        }
    }

    /// The command of a listed repository: its name, the address a host fetches it from (a removal reads none), the key, the cause.
    record RepoCommand(String name, String url, String key, String cause) {
        public static RepoCommand repoCommand(String name, String url, String key, String cause) {
            return new RepoCommand(name, url, key, cause);
        }
    }

    /// The answer of an accepted call: the row written to `admin_acts` and the outcome of the effect (the host's new state, the
    /// ticket's new state, the lane's new priority).
    record Acted(String at, String verb, String target, String key, String cause, String outcome) {
        public static Acted acted(AdminAct act, String outcome) {
            return new Acted(act.at().text(),
                             act.verb(),
                             act.target(),
                             act.key(),
                             act.cause().text(),
                             outcome);
        }
    }

    /// `ACTIVE -> DRAINING`: no offers but of tickets pinned to it.
    Promise<Acted> drain(HostCommand command);
    /// `DRAINING -> ACTIVE`.
    Promise<Acted> undrain(HostCommand command);
    /// `ACTIVE`/`DRAINING -> RETIRED`: the epoch is revoked, the host's `RUNNING` tickets seal `LOST(host-retired)`, its next poll
    /// answers `410`.
    Promise<Acted> retire(HostCommand command);
    /// `RETIRED -> NEW`: the host's key is deleted, so it needs a new code; its first poll after that issues a new epoch.
    Promise<Acted> readmit(HostCommand command);
    /// A one-time code, answered as the outcome, with which a machine becomes this host; only for a host with no epoch in use.
    Promise<Acted> enrolCode(HostCommand command);
    /// The cancel of a ticket by an admin key: the core's `Ticket#cancelledByRole`.
    Promise<Acted> cancel(CancelCommand command);
    /// Sets the priority class of a lane.
    Promise<Acted> prio(PrioCommand command);
    /// Sets what a submit books: `off`, `shadow` or `on` (#576).
    Promise<Acted> booking(BookingCommand command);
    /// Sets how far a host's bookings may pass its memory and how many jobs it then takes, or ends it (O-1224).
    Promise<Acted> overbook(OverbookCommand command);
    Promise<Acted> smallSlot(SmallSlotCommand command);
    /// Bounds the memory a host counts as its own for jobs, or ends the bound.
    Promise<Acted> memoryLimit(MemoryLimitCommand command);
    /// Lists a repository for every host to fetch, or gives a listed one a new address.
    Promise<Acted> addRepo(RepoCommand command);
    /// Ends the listing of a repository.
    Promise<Acted> removeRepo(RepoCommand command);

    /// The slice over Postgres: every operation is one transaction.
    record admin(SqlConnector connector) implements Admin {
        @Override
        public Promise<Acted> drain(HostCommand command) {
            return HostAct.drain(connector, command);
        }

        @Override
        public Promise<Acted> undrain(HostCommand command) {
            return HostAct.undrain(connector, command);
        }

        @Override
        public Promise<Acted> retire(HostCommand command) {
            return HostAct.retire(connector, command);
        }

        @Override
        public Promise<Acted> readmit(HostCommand command) {
            return HostAct.readmit(connector, command);
        }

        @Override
        public Promise<Acted> enrolCode(HostCommand command) {
            return EnrolCodeAct.enrolCode(connector, command);
        }

        @Override
        public Promise<Acted> cancel(CancelCommand command) {
            return CancelAct.cancel(connector, command);
        }

        @Override
        public Promise<Acted> prio(PrioCommand command) {
            return PrioAct.prio(connector, command);
        }

        @Override
        public Promise<Acted> booking(BookingCommand command) {
            return BookingAct.booking(connector, command);
        }

        @Override
        public Promise<Acted> overbook(OverbookCommand command) {
            return OverbookAct.overbook(connector, command);
        }

        @Override
        public Promise<Acted> smallSlot(SmallSlotCommand command) {
            return SmallSlotAct.smallSlot(connector, command);
        }

        @Override
        public Promise<Acted> memoryLimit(MemoryLimitCommand command) {
            return MemoryLimitAct.memoryLimit(connector, command);
        }

        @Override
        public Promise<Acted> addRepo(RepoCommand command) {
            return RepoAct.add(connector, command);
        }

        @Override
        public Promise<Acted> removeRepo(RepoCommand command) {
            return RepoAct.remove(connector, command);
        }
    }

    static Admin admin(@Sql SqlConnector connector) {
        return new admin(connector);
    }
}
