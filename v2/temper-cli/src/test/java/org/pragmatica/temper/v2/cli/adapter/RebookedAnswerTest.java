package org.pragmatica.temper.v2.cli.adapter;

import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.cli.adapter.FakeController.Reply;

import static org.assertj.core.api.Assertions.assertThat;

/// #538, C-T538: a ticket the controller answered with its re-book's seal reads as one result: the wait names the re-book, `show --brief` names the original.
class RebookedAnswerTest {
    private static final String BODY = "{\"id\":\"t20000000000\",\"state\":\"SEALED\",\"original\":\"t10000000000\",\"rebooked_as\":\"t20000000000\"}";

    @Test
    void theClient_readsTheRebooksIdAsTheOneThatAnswered() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok(BODY))) {
            var reading = ControllerClient.controllerClient(controller.link(), "k", FakeController.READ).ticket("t10000000000").unwrap();

            assertThat(reading.rebookedAs().or("")).isEqualTo("t20000000000");
        }
    }

    @Test
    void aTicketThatWasNotRebooked_readsNoRebook() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok("{\"id\":\"t10000000000\",\"state\":\"WAITING\"}"))) {
            var reading = ControllerClient.controllerClient(controller.link(), "k", FakeController.READ).ticket("t10000000000").unwrap();

            assertThat(reading.rebookedAs().isPresent()).isFalse();
        }
    }

    @Test
    void briefPrintsTheOriginalId() {
        assertThat(BriefLine.brief(BODY).unwrap()).startsWith("t20000000000 (re-book of t10000000000) SEALED");
    }

    private static String failedBefore(int names, String rest) {
        return "{\"id\":\"t20000000000\",\"state\":\"SEALED\",\"original\":\"t10000000000\"" + rest + ",\"failed_before\":["
               + IntStream.rangeClosed(1, names).mapToObj(n -> "\"org.example.ATest#m" + n + "\"").collect(Collectors.joining(",")) + "]}";
    }

    @Test
    void briefNamesTheTestsThatFailedInTheReplacedRun() {
        assertThat(BriefLine.brief(failedBefore(2, "")).unwrap()).endsWith(" | failed in the replaced run: ATest#m1, ATest#m2");
        assertThat(BriefLine.brief(failedBefore(5, "")).unwrap()).endsWith("ATest#m2, ATest#m3, +2 more");
        assertThat(BriefLine.brief(failedBefore(0, "")).unwrap()).doesNotContain("replaced run");
    }

    private static String failedBefore(String names, int total) {
        return "{\"id\":\"t20000000000\",\"state\":\"SEALED\",\"failed_before\":[" + names + "],\"failed_before_total\":" + total + "}";
    }

    @Test
    void briefKeepsTheMethod_whenThePackageIsLong() {
        var names = "\"org.pragmatica.temper.v2.temperd.agents.RebookOnInfraSealHttpTest#first\","
                    + "\"org.pragmatica.temper.v2.temperd.agents.RebookOnInfraSealHttpTest#second(java.lang.String)\"";

        assertThat(BriefLine.brief(failedBefore(names, 2)).unwrap())
            .endsWith(" | failed in the replaced run: RebookOnInfraSealHttpTest#first, RebookOnInfraSealHttpTest#second(java.lang.String)");
    }

    /// The record keeps the names of the first 50 failures and the number of all.
    @Test
    void briefCountsTheFailuresThatHaveNoName() {
        assertThat(BriefLine.brief(failedBefore("\"org.example.ATest#m1\"", 53)).unwrap()).endsWith("ATest#m1, +52 more");
    }

    /// The repeat's own rows matter more than the names of a run that counts for nothing.
    @Test
    void briefKeepsOnlyTheirNumber_whenTheLineIsFull() {
        var rows = IntStream.rangeClosed(10, 71).mapToObj(n -> "\"r" + n + "\":\"RED\"").collect(Collectors.joining(","));
        var line = BriefLine.brief(failedBefore(3, ",\"verdict\":\"PASSED\",\"record\":{\"mutate\":{\"rows\":{" + rows + "}}}")).unwrap();

        assertThat(line).contains("r10=RED").contains("r71=RED").endsWith(" | failed in the replaced run: 3 tests");
        assertThat(line.length()).isLessThanOrEqualTo(600);
    }
}
