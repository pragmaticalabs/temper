package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.pragmatica.lang.Option;

import org.junit.jupiter.api.Test;

import static org.pragmatica.temper.v2.controller.Fixtures.*;
import static org.assertj.core.api.Assertions.assertThat;


/// C-S2-ALARM-INTEG (CTO, 2026-12-03): an agent whose OOM-window read failed lists `window-unreadable` in `local_alarms[]`. The
/// host then shows the alarm AND is refused offers and reservation (no verdict can be trusted there), until a later poll no
/// longer lists it. Breaking input: the window alarm listed by a host that is still offered a ticket.
class UnreadableWindowRefusesCoreTest {
    private static Host reporting(Host host, List<String> alarms) {
        return Host.host(host.name(),
                         host.state(),
                         host.hNominal(),
                         host.epoch(),
                         host.lastPoll(),
                         host.tunnel(),
                         Option.some(Report.report(10, 10, alarms, List.of())));
    }

    private static Admission offersTo(Host polling) {
        return Admission.offers(List.of(waiting("t00000000001", 0, 2)),
                                Fleet.fleet(List.of(polling)),
                                polling.name(),
                                clock(0, 10));
    }

    @Test
    void aHostWithAnUnreadableWindow_opensTheAlarm() {
        var fleet = Fleet.fleet(List.of(reporting(active("h1", 10, 1, 0), List.of(Alarms.WINDOW_UNREADABLE))));

        assertThat(Alarms.list(List.of(),
                               fleet,
                               Option.none(),
                               List.of(),
                               clock(0, 10))).extracting(Alarm::text)
                  .containsExactly("window-unreadable(h1)");
    }

    @Test
    void aHostWithAnUnreadableWindow_isOfferedNothing() {
        var admission = offersTo(reporting(active("h1", 10, 1, 0), List.of(Alarms.WINDOW_UNREADABLE)));

        assertThat(admission.offers()).isEmpty();
        assertThat(admission.changed()).isEmpty();
    }

    @Test
    void aHostWithAnUnreadableWindow_isNeverReserved() {
        var unreadable = reporting(active("big", 20, 1, 0, 20, 20), List.of(Alarms.WINDOW_UNREADABLE));
        var polling = active("small", 4, 1, 0, 4, 1);
        var admission = Admission.offers(List.of(waiting("head00000000", 0, 10)),
                                         Fleet.fleet(List.of(unreadable, polling)),
                                         polling.name(),
                                         clock(0, 10));

        assertThat(admission.reservation()).isEqualTo(Option.none());
    }

    @Test
    void theNextPollWithoutTheAlarm_offersAgain() {
        assertThat(offersTo(reporting(active("h1", 10, 1, 0), List.of())).offers()).hasSize(1);
    }

    @Test
    void anotherLocalAlarm_doesNotRefuseOffers() {
        assertThat(offersTo(reporting(active("h1", 10, 1, 0), List.of("reserve-low"))).offers()).hasSize(1);
    }
}
