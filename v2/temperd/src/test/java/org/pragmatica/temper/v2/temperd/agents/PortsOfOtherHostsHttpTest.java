package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// temper#604: a poll of one host reads which fixed ports the jobs of the others hold. A wide job that needs them is then kept room for on the polling host, not on the
/// one that cannot start it. Breaking input: host-b runs a job with the ports, a wide one and a small one with the same ports wait, host-a polls.
class PortsOfOtherHostsHttpTest extends AgentsTestBase {
    private static final String FORGE = "-f aether/forge/forge-tests/pom.xml -Pwith-e2e verify";
    private static final String NODE = "-pl aether/node -am verify";
    private static final String JOB = "job000000001";
    private static final String SMALL = "small0000001";
    private static final String JOB_ROW = "SELECT xmin::text || state || state_detail::text FROM tickets WHERE id = '" + JOB + "'";

    @BeforeEach
    void twoHostsThatPolled() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        assertThat(post(HOST_B, pollFree(1, 50, List.of())).statusCode()).isEqualTo(200);
    }

    private static String specOf(String args) {
        var spec = Spec.parse(RawSpec.rawSpec("pragmaticalabs/pragmatica", SHA, "build", List.of(args.split(" ")), List.of(), List.of(), Option.none(), 1, false,
                                              List.of(), false, "host", Option.none()),
                              64L << 30)
                       .unwrap();

        return Wire.MAPPER.writeAsString(spec).unwrap();
    }

    private void insert(String id, String args, long budget, int priority, String state, String detail) throws Exception {
        insertTicket(id, state, detail, 1);
        sql("UPDATE tickets SET spec = '" + specOf(args) + "'::jsonb, budget = " + budget + ", priority = " + priority + " WHERE id = '" + id + "'");
    }

    private List<String> offeredWhileHostBRuns(String args) throws Exception {
        insert(JOB, args, 10, 0, "RUNNING", running(HOST_B, 1));
        insert("wide00000000", FORGE, 60, 5, "WAITING", "{}");
        insert(SMALL, FORGE, 10, 0, "WAITING", "{}");

        var before = query(JOB_ROW);
        var response = post(HOST_A, pollFree(1, 40, List.of()));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(query(JOB_ROW)).as("the row of the other host's job").isEqualTo(before);

        return answer(response).offers().stream().map(offer -> offer.id().value()).toList();
    }

    @Test
    void theOtherHostRunsNoSuchJob_theWideOneGoesThere_andTheSmallOneStartsHere() throws Exception {
        assertThat(offeredWhileHostBRuns(NODE)).containsExactly(SMALL);
    }

    @Test
    void theOtherHostHoldsThePorts_thisHostKeepsRoomForTheWideOne() throws Exception {
        assertThat(offeredWhileHostBRuns(FORGE)).isEmpty();
    }

    @Test
    void aPoll_doesNotWaitForTheRowOfAnotherHostsJob() throws Exception {
        insert(JOB, FORGE, 10, 0, "RUNNING", running(HOST_B, 1));

        try (var held = holdRows("SELECT id FROM tickets WHERE id = '" + JOB + "' FOR UPDATE")) {
            assertThat(postLater(HOST_A, pollFree(1, 40, List.of())).get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
            held.release();
        }
    }
}
