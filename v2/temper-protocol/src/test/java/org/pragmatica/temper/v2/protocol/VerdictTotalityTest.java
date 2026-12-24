package org.pragmatica.temper.v2.protocol;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;

/// Every AD5 exit x window x cancel_requested x testcase state has a first rule; none reaches the error (C-V1).
class VerdictTotalityTest {
    private static List<Exit> exits() {
        var exits = new ArrayList<Exit>();
        exits.add(Exit.Exited.exited(0));
        exits.add(Exit.Exited.exited(1));
        exits.add(Exit.Oom.oom());
        exits.add(Exit.Timeout.timeout());
        exits.add(Exit.Stopped.stopped("SIGKILL").unwrap());
        for (var reason : RefusalReason.values()) {
            exits.add(Exit.Refused.refused(reason));
        }
        for (var reason : LostReason.values()) {
            exits.add(Exit.Lost.lost(reason));
        }
        return exits;
    }

    private static Rec apply(Rec rec, Exit exit, int state) {
        var shaped = rec.exit(exit);
        shaped = exit instanceof Exit.Exited exited
                 ? shaped.exited(exited.rc())
                 : shaped.rc(state % 2 == 0 ? none() : some(0));
        return switch (state / 2) {
            case 0 -> shaped.testcases(0, 0);
            case 1 -> shaped.testcases(2, 0);
            case 2 -> shaped.testcases(2, 1);
            case 3 -> shaped.testcases(0, 0).manifest(Set.of("A"), Set.of());
            default -> shaped.testcases(1, 0).manifest(Set.of("A", "B"), Set.of("A"));
        };
    }

    @Test
    void everyCombination_matchesAFirstRule() {
        var checked = 0;
        for (var exit : exits()) {
            for (var window : WindowKills.values()) {
                for (var cancel : List.of(true, false)) {
                    for (var state = 0; state < 10; state++) {
                        var record = apply(Rec.rec().window(window).cancel(cancel), exit, state).build();

                        assertThat(VerdictRules.firstMatch(record).isPresent()).as(record.toString()).isTrue();
                        assertThat(VerdictRules.verdict(record).isSuccess()).as(record.toString()).isTrue();
                        checked++;
                    }
                }
            }
        }
        assertThat(checked).isEqualTo(exits().size() * WindowKills.values().length * 2 * 10);
    }

    @Test
    void ruleNumbers_areTwelveInOrder_rule12BeforeRule6_rule11BeforeRule9_rule10LastOfAll() {
        assertThat(VerdictRules.RULES.stream().map(VerdictRules.Rule::number).toList()).containsExactly(1, 2, 3, 4, 5, 12, 6, 7, 8, 11, 9, 10);
    }
}
