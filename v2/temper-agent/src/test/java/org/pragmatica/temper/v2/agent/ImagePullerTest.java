package org.pragmatica.temper.v2.agent;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.Failures;
import org.pragmatica.temper.v2.agent.adapter.ImageGate;
import org.pragmatica.temper.v2.agent.adapter.ImagePuller;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.PinnedImage;

import static org.assertj.core.api.Assertions.assertThat;

/// #414 (C-414-2): the pinned images are kept in the background, never on a ticket's path. The first pull fails: the host-level alarm `docker-probe-infra` is up; a later pull succeeds:
/// the alarm clears. The images are pulled and tagged by their digests, and the retry backs off.
class ImagePullerTest {
    /// A host that holds nothing until `pullsThatFail` pulls have failed; then a pull makes the image present.
    private static final class Host implements CommandRunner {
        final List<String> verbs = new ArrayList<>();
        final AtomicInteger failuresLeft;
        private final List<String> present = new ArrayList<>();

        Host(int pullsThatFail) {
            failuresLeft = new AtomicInteger(pullsThatFail);
        }

        @Override
        public Result<CommandOutput> run(List<String> argv) {
            var verb = argv.get(3);
            var target = argv.getLast();

            verbs.add(verb + " " + target);
            return switch (verb) {
                case "image" -> Result.success(CommandOutput.commandOutput(present.contains(target) ? 0 : 1, "Error: No such image"));
                case "pull" -> failuresLeft.getAndDecrement() > 0
                               ? Result.success(CommandOutput.commandOutput(1, "Error: connection refused"))
                               : present(target);
                default -> Result.success(CommandOutput.commandOutput(0, ""));
            };
        }

        private Result<CommandOutput> present(String target) {
            present.add(target);
            return Result.success(CommandOutput.commandOutput(0, ""));
        }
    }

    @Test
    void aFailedPull_raisesTheAlarm_aLaterPullClearsIt_andTheImagesAreTagged() {
        var failures = Failures.failures();
        var host = new Host(1);
        var puller = ImagePuller.imagePuller(host, "1002", PinnedImage.REQUIRED, failures::record, failures::clear, ImageGate.unguarded());

        assertThat(puller.attempt()).as("first pull fails").isFalse();
        assertThat(failures.listed()).singleElement().asString().contains("docker-probe-infra").contains("cannot pull " + PinnedImage.POSTGRES.reference());

        assertThat(puller.attempt()).as("a later pull succeeds").isTrue();
        assertThat(failures.listed()).as("the alarm clears").isEmpty();
        assertThat(host.verbs).contains("pull " + PinnedImage.POSTGRES.reference(), "pull " + PinnedImage.RYUK.reference(), "tag " + PinnedImage.POSTGRES.tagged(), "tag " + PinnedImage.RYUK.tagged());
    }

    @Test
    void anImageAlreadyPresent_isNotPulledAgain() {
        var failures = Failures.failures();
        var host = new Host(0);
        var puller = ImagePuller.imagePuller(host, "1002", PinnedImage.REQUIRED, failures::record, failures::clear, ImageGate.unguarded());

        puller.attempt();
        host.verbs.clear();

        assertThat(puller.attempt()).isTrue();
        assertThat(host.verbs).noneMatch(verb -> verb.startsWith("pull"));
    }

    @Test
    void theRetryBacksOff_thirtySecondsDoubling_toTenMinutes_andChecksSlowAfterASuccess() {
        assertThat(ImagePuller.delay(1)).isEqualTo(Duration.ofSeconds(30));
        assertThat(ImagePuller.delay(2)).isEqualTo(Duration.ofSeconds(60));
        assertThat(ImagePuller.delay(5)).isEqualTo(Duration.ofSeconds(480));
        assertThat(ImagePuller.delay(6)).isEqualTo(Duration.ofMinutes(10));
        assertThat(ImagePuller.delay(0)).isEqualTo(Duration.ofMinutes(10));
    }
}
