package org.pragmatica.temper.v2.controller;

import org.pragmatica.lang.Option;


/// The host side of a poll (§3.2): a `RETIRED` host's poll is answered `410` and carries no offers; any other is admitted, a
/// `NEW` host's with a new epoch the answer carries.
public sealed interface HostPoll {
    /// `410`: the epoch is retired.
    record Gone(Host host) implements HostPoll {
        public static Gone gone(Host host) {
            return new Gone(host);
        }
    }

    /// The poll goes on; `issued` is the epoch the answer carries when this poll issued one (first admission or readmit).
    record Admitted(Host host, Option<Long> issued) implements HostPoll {
        public static Admitted admitted(Host host, Option<Long> issued) {
            return new Admitted(host, issued);
        }
    }
}
