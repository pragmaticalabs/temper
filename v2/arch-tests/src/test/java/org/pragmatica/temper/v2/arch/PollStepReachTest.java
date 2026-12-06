package org.pragmatica.temper.v2.arch;

import java.util.Set;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The enforcer of C-V241-R1 item 1, run on synthetic inputs (the live rule is `PollStepsMakeNoNetworkCallArchTest`): a poll step that calls the upload transport is red; one that hands the call to a worker
/// is not (the lambda it submits is the worker's); a direct call beside a handed one is still red. A rule that cannot go red on the first input proves nothing about the poll.
class PollStepReachTest {
    private static final Set<String> FORBIDDEN = Set.of("UploadTransport");

    private static java.util.List<String> reached(Class<?> step) {
        var classes = new ClassFileImporter().importClasses(step, PollStepFixtures.UploadTransport.class);

        return AgentWiring.reachedOf(classes, step.getName(), "pollOnce", FORBIDDEN);
    }

    @Test
    void aPollStepThatCallsTheUploadTransport_isRed_namingIt() {
        assertThat(reached(PollStepFixtures.CallsTheTransportItself.class)).containsExactly("UploadTransport#put(String)");
    }

    @Test
    void aPollStepThatHandsTheCallToAWorker_isNotRed() {
        assertThat(reached(PollStepFixtures.HandsTheTransportToAWorker.class)).isEmpty();
    }

    @Test
    void aPollStepThatHandsTheCallFromInsideALambda_isNotRed() {
        assertThat(reached(PollStepFixtures.HandsFromInsideALambda.class)).isEmpty();
    }

    @Test
    void aDirectCallBesideAHandedOne_isStillRed() {
        assertThat(reached(PollStepFixtures.HandsOneAndCallsOneItself.class)).containsExactly("UploadTransport#put(String)");
    }
}
