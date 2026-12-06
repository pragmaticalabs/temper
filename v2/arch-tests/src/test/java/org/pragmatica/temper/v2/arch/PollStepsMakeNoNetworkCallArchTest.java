package org.pragmatica.temper.v2.arch;

import java.util.Set;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V241-R1 item 1, the enforcer: the poll thread makes NO network call other than the poll itself (T = 60 s derives STALE, and a record upload takes ~183 s, a source fetch minutes). The units reachable from
/// `PollLoop.pollOnce` never include the record transport and its uploader, the source fetch, the source workspace or the git command: those run on the background worker, which a poll step only hands work to
/// (`AgentWiring.reachedOf`: the lambda a method submits to an executor is the worker's). Failure input: `PollStepReachTest` (a step that calls the upload transport is red).
@AnalyzeClasses(packages = "org.pragmatica.temper.v2.agent", importOptions = ImportOption.DoNotIncludeTests.class)
class PollStepsMakeNoNetworkCallArchTest {
    private static final Set<String> OFF_THE_POLL = Set.of("RecordTransport", "HttpRecordTransport", "RecordUploader", "SourceFetch", "HttpSourceFetch", "SourceWorkspace", "GitCommand");

    @ArchTest
    static void thePollStepsReachNoNetworkOrGitCall(JavaClasses classes) {
        assertThat(AgentWiring.reachedOf(classes, "org.pragmatica.temper.v2.agent.entry.PollLoop", "pollOnce", OFF_THE_POLL)).as("units the poll step reaches that belong on the worker").isEmpty();
    }
}
