package org.pragmatica.temper.v2.temperd.agents;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// The contract between the controller's answer and the agent's handling of it (C-WP9-UNWIRED, C-V219 F1, C-V219-F3). The fields come
/// from the answer's own type (`AnswerBody`'s record components, the ones `PollTransaction.answer` builds), not from a list written here:
/// every component must be mapped below to what the agent does with it, and a component that is not mapped turns the test red, so a
/// field added to the answer cannot reach an agent whose stand-in fails on it unnoticed. A component the agent only meets with a pending
/// stand-in is PENDING here, and the agent's register (`pending-seams.tsv`, the one `NoUnwiredSeamsArchTest` pins) must name it, and name
/// nothing else. The register tags each stand-in: a component that only NEVER-SENT entries name (`acks[]`, `H_ctl_override`,
/// `desired_agent`, `alarms`: `HostExtras` fails the poll on a statement it cannot carry out) must be empty on the controller's real
/// answers, here and now: on the poll of a host that holds a running unit and on the first poll of a new host. The day the controller
/// can state one, this test is red, and the agent's stand-in for it is replaced first (or its tag moves to REQUIRED, which holds the U5
/// rehearsal back).
///
/// A component a REQUIRED entry names may be stated: the controller does state `offers[]`, `running[]` and `epoch`, which S-START carries out
/// (accept, start, grant, discard): the real register names none of them now, so they are CARRIED_OUT here (C-V219 N1 accepted PENDING for #219).
class AnswerLeavesTheAgentExtrasEmptyHttpTest extends AgentsTestBase {
    /// What the agent does with an answer component.
    enum Handling {
        /// A production handler carries the statement out (`PollLoop`, `Revocation`).
        CARRIED_OUT,
        /// The handler is a pending stand-in; the register names the component and tags the entry.
        PENDING
    }

    private static final Map<String, Handling> HANDLING = Map.ofEntries(Map.entry("answerSeq", Handling.CARRIED_OUT),
                                                                        Map.entry("epoch", Handling.CARRIED_OUT),
                                                                        Map.entry("offers", Handling.CARRIED_OUT),
                                                                        Map.entry("running", Handling.CARRIED_OUT),
                                                                        Map.entry("revoked", Handling.CARRIED_OUT),
                                                                        Map.entry("cancels", Handling.CARRIED_OUT),
                                                                        Map.entry("acks", Handling.CARRIED_OUT),
                                                                        Map.entry("overbookPercent", Handling.CARRIED_OUT),
                                                                        Map.entry("smallSlot", Handling.CARRIED_OUT),
                                                                        Map.entry("hCtlOverride", Handling.CARRIED_OUT),
                                                                        Map.entry("desiredAgent", Handling.PENDING),
                                                                        Map.entry("alarms", Handling.PENDING),
                                                                        Map.entry("repos", Handling.CARRIED_OUT));
    private static final String REGISTER = "/org/pragmatica/temper/v2/agent/pending-seams.tsv";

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

    private static String registerText() throws IOException {
        try (var in = AnswerLeavesTheAgentExtrasEmptyHttpTest.class.getResourceAsStream(REGISTER)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /// The register's lines as `seam -> {tag, components}`.
    private static List<String[]> entries(String register) {
        return register.lines().filter(line -> !line.isBlank() && !line.startsWith("#")).map(line -> line.split("\t", -1)).toList();
    }

    /// The components a REQUIRED or a NEVER-SENT entry of `register` names (`tag` as written in the register).
    private static Set<String> namedBy(String register, String tag) {
        return entries(register).stream()
                                .filter(columns -> columns[1].equals(tag))
                                .flatMap(columns -> Stream.of(columns[2].split(",")))
                                .filter(name -> !name.equals("-"))
                                .collect(Collectors.toSet());
    }

    /// The components that only NEVER-SENT entries of `register` name: the ones the controller must leave empty.
    static Set<String> neverSent(String register) {
        var neverSent = new HashSet<>(namedBy(register, "NEVER-SENT"));

        neverSent.removeAll(namedBy(register, "REQUIRED"));
        return neverSent;
    }

    /// The components of `names` that `stated` states: what makes a NEVER-SENT entry wrong.
    static List<String> emitted(Set<String> names, AnswerBody stated) throws ReflectiveOperationException {
        var emitted = new ArrayList<String>();

        for (var name : names.stream().sorted().toList()) {
            if (states(valueOf(stated, name))) {
                emitted.add(name);
            }
        }
        return emitted;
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
    void theComponentsThatMapToAPendingStandIn_areExactlyTheOnesTheRegisterNames() throws Exception {
        var pending = HANDLING.entrySet().stream().filter(entry -> entry.getValue() == Handling.PENDING).map(Map.Entry::getKey).collect(Collectors.toSet());
        var register = registerText();
        var named = new HashSet<>(namedBy(register, "REQUIRED"));

        named.addAll(namedBy(register, "NEVER-SENT"));
        assertThat(pending).isEqualTo(named);
        assertThat(neverSent(register)).isEqualTo(Set.of("desiredAgent", "alarms"));
    }

    @Test
    void poll_thatHoldsARunningUnit_statesNoNeverSentComponent() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("runningheld0", "RUNNING", "{\"host\":\"" + HOST_A + "\",\"epoch\":1,\"cancel_requested\":false}", 1);

        var stated = answer(post(HOST_A, RevokedFromRowHttpTest.holding(1, "runningheld0")));

        assertThat(stated.running()).as("the poll is a real answer: it states the running id").hasSize(1);
        assertThat(emitted(neverSent(registerText()), stated)).as("the register's NEVER-SENT components").isEmpty();
    }

    @Test
    void firstPollOfANewHost_statesNoNeverSentComponent_andDoesStateTheEpoch() throws Exception {
        insertHost(HOST_A, "NEW", 0);

        var stated = answer(post(HOST_A, RevokedFromRowHttpTest.holding(0)));

        assertThat(stated.epoch()).as("the poll is a real answer: it issues the epoch").isEqualTo(Option.some(1L));
        assertThat(emitted(neverSent(registerText()), stated)).as("the register's NEVER-SENT components").isEmpty();
    }

    /// Instrument check (C-V219-F3): the test is red on a wrong tag. `discardOlderThan` retagged NEVER-SENT puts `epoch` among the
    /// components that must be empty, and the controller's real first answer states it; `HostExtras.unstated` retagged REQUIRED takes
    /// its components out of the set the test holds empty.
    @Test
    void aWrongTag_isRedAgainstTheControllersRealAnswer() throws Exception {
        insertHost(HOST_A, "NEW", 0);

        var stated = answer(post(HOST_A, RevokedFromRowHttpTest.holding(0)));
        var probe = registerText() + "Probe.wired\tREQUIRED\tepoch\t-\ta REQUIRED row naming a component the controller does state (S-START left no such row in the real register)\n";
        var retagged = probe.replace("Probe.wired\tREQUIRED", "Probe.wired\tNEVER-SENT");
        var unstatedRequired = registerText().replace("HostExtras.unstated\tNEVER-SENT", "HostExtras.unstated\tREQUIRED");

        assertThat(retagged).as("the retag took").isNotEqualTo(probe);
        assertThat(emitted(neverSent(retagged), stated)).containsExactly("epoch");
        assertThat(neverSent(unstatedRequired)).as("a REQUIRED tag leaves nothing held empty").isEmpty();
        assertThat(neverSent(registerText())).as("the real register holds the extras empty").isNotEmpty();
    }

    /// Instrument check: a NEVER-SENT component the answer states is found (the day the controller sends alarms). `acks` left the set when the agent
    /// carried them out (`AckHandler`, S-START-b part 2).
    @Test
    void aStatedNeverSentComponent_isFound() throws Exception {
        var stated = new AnswerBody(1, Option.none(), List.of(), List.of(), List.of(), List.of(), List.of(), Option.none(), Option.none(), List.of("an alarm"));

        assertThat(emitted(neverSent(registerText()), stated)).containsExactly("alarms");
    }
}
