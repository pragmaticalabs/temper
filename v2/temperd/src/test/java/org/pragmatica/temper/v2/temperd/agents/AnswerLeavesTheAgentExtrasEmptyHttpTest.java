package org.pragmatica.temper.v2.temperd.agents;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;

import static org.assertj.core.api.Assertions.assertThat;

/// The contract between the controller's answer and the agent's handling of it (C-WP9-UNWIRED, C-V219 F1). The fields come from the
/// answer's own type (`AnswerBody`'s record components, the ones `PollTransaction.answer` builds), not from a list written here:
/// every component must be mapped below to what the agent does with it, and a component that is not mapped turns the test red, so
/// a field added to the answer cannot reach an agent whose stand-in fails on it unnoticed. A component mapped to a stand-in
/// (`acks[]`, `H_ctl_override`, `desired_agent`, `alarms`: `HostExtras` fails the poll on a statement it cannot carry out) must be
/// empty on the controller's real answer, here and now, on the poll of a host that holds a running unit. The day one of them is
/// stated, this test is red, and the agent's stand-in for it is replaced first.
///
/// `offers[]` and `running[]` are mapped to the job book's WP8 writes (`JobBookWriter.accept`, `.grant`), which still fail pending:
/// the controller does state them, and C-V219 N1 accepts that for #219 (no v2 agent is live before the rehearsal, whose first step
/// refuses a head that still has a pending stand-in, `NoUnwiredSeamsArchTest`). The set is pinned, so a third component that maps to
/// a pending write is a decision.
class AnswerLeavesTheAgentExtrasEmptyHttpTest extends AgentsTestBase {
    /// What the agent does with an answer component.
    enum Handling {
        /// A production handler carries the statement out (`PollLoop`, `Revocation`).
        CARRIED_OUT,
        /// The handler is the job book's WP8 write, a failing stand-in until WP8's job book lands (C-V219 N1).
        WP8_PENDING,
        /// `HostExtras`' fail-closed stand-in: the controller must never state it.
        STAND_IN
    }

    private static final Map<String, Handling> HANDLING = Map.of("answerSeq", Handling.CARRIED_OUT,
                                                                 "epoch", Handling.CARRIED_OUT,
                                                                 "offers", Handling.WP8_PENDING,
                                                                 "running", Handling.WP8_PENDING,
                                                                 "revoked", Handling.CARRIED_OUT,
                                                                 "cancels", Handling.CARRIED_OUT,
                                                                 "acks", Handling.STAND_IN,
                                                                 "hCtlOverride", Handling.STAND_IN,
                                                                 "desiredAgent", Handling.STAND_IN,
                                                                 "alarms", Handling.STAND_IN);

    /// A record with a component the table does not know: what the answer looks like the day a statement is added to it.
    private record AnswerWithAWindow(long answerSeq, List<String> window) {}

    /// The component names of `type` that `table` does not map, and the names of `table` that `type` no longer has.
    static List<String> unmapped(Class<? extends Record> type, Map<String, Handling> table) {
        var components = Stream.of(type.getRecordComponents()).map(component -> component.getName()).toList();

        return Stream.concat(components.stream().filter(name -> !table.containsKey(name)),
                             table.keySet().stream().filter(name -> !components.contains(name)))
                     .sorted()
                     .toList();
    }

    static boolean states(Object value) {
        return switch (value) {
            case Collection<?> collection -> !collection.isEmpty();
            case Option<?> option -> option.isPresent();
            default -> throw new IllegalStateException("a statement of type " + value.getClass() + " has no emptiness rule here");
        };
    }

    private static Object valueOf(AnswerBody stated, String name) throws ReflectiveOperationException {
        for (var component : AnswerBody.class.getRecordComponents()) {
            if (component.getName().equals(name)) {
                return invoke(component, stated);
            }
        }
        throw new IllegalStateException("AnswerBody has no component " + name);
    }

    private static Object invoke(RecordComponent component, AnswerBody stated) throws IllegalAccessException, InvocationTargetException {
        return component.getAccessor().invoke(stated);
    }

    @Test
    void everyComponentOfTheAnswer_isMappedToWhatTheAgentDoesWithIt() {
        assertThat(unmapped(AnswerBody.class, HANDLING)).as("components the table does not map (or maps and the answer no longer has)").isEmpty();
    }

    @Test
    void theDerivation_isRedOnAComponentTheTableDoesNotMap() {
        assertThat(unmapped(AnswerWithAWindow.class, HANDLING)).as("the control: a window statement, and the table's names the control lacks")
                                                               .contains("window", "acks", "alarms");
    }

    @Test
    void theComponentsThatMapToAPendingWrite_areExactlyOffersAndRunning() {
        var pending = HANDLING.entrySet().stream().filter(entry -> entry.getValue() == Handling.WP8_PENDING).map(Map.Entry::getKey).collect(Collectors.toSet());

        assertThat(pending).isEqualTo(Set.of("offers", "running"));
    }

    @Test
    void poll_thatHoldsARunningUnit_statesNoComponentThatMapsToAStandIn() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("running-held", "RUNNING", "{\"host\":\"" + HOST_A + "\",\"epoch\":1,\"cancel_requested\":false}", 1);

        var stated = answer(post(HOST_A, RevokedFromRowHttpTest.holding(1, "running-held")));

        assertThat(stated.running()).as("the poll is a real answer: it states the running id").hasSize(1);
        for (var entry : HANDLING.entrySet()) {
            if (entry.getValue() == Handling.STAND_IN) {
                assertThat(states(valueOf(stated, entry.getKey()))).as("%s[] maps to a fail-closed stand-in, so the controller leaves it empty", entry.getKey()).isFalse();
            }
        }
    }
}
