package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.Refusals;
import org.pragmatica.temper.v2.protocol.spec.JobKind;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.WiredFixture.PLENTY;

/// #550: every poll names the kinds this agent runs. The controller offers a kind that must be announced (`JobKind.announced`) only to an agent that named it, so a poll without the list is never offered a script.
class HostPollSourceNamesItsKindsTest {
    @Test
    void everyPollNamesEveryKindTheAgentRuns(@TempDir Path root) {
        var body = WiredFixture.source(WiredFixture.quiet(root), FakeTickets.empty(), PLENTY, Refusals.refusals(_ -> {}), new ArrayList<>()).snapshot(9).unwrap();

        assertThat(body.kinds()).isEqualTo(Option.some(Stream.of(JobKind.values()).map(JobKind::text).toList()));
        assertThat(body.kinds().or(List.of())).contains("script");
    }
}
