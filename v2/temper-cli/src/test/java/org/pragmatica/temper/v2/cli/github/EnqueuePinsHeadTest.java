package org.pragmatica.temper.v2.cli.github;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.github.GhWorld.*;

/// Invariant (S7 WP2/WP3): the enqueue is pinned to the head that was read. The fake refuses when `expectedHeadOid` is not the current head and,
/// given NO oid, enqueues the current head: dropping the oid from the adapter therefore queues the moved head, and the first test goes red.
class EnqueuePinsHeadTest {
    @TempDir
    Path tmp;

    @Test
    void aPushAfterTheRead_isRefused_andNothingIsQueued() {
        var world = create(tmp).set("draft", "false").set("move_head_after", "1").set("move_head_to", H2);
        var github = world.github();

        var read = value(github.pull(7));
        var enqueue = github.enqueue(read.nodeId(), read.headOid());

        assertThat(read.headOid()).isEqualTo(H1);
        assertThat(enqueue.isFailure()).isTrue();
        assertThat(cause(enqueue)).isInstanceOf(GitHubError.CallFailed.class);
        assertThat(world.state().getProperty("queued_oid", "")).isEmpty();
    }

    @Test
    void control_theFakeCanQueue_theMovedHeadWhenPinnedToIt() {
        var world = create(tmp).set("draft", "false").set("move_head_after", "1").set("move_head_to", H2);
        var github = world.github();
        value(github.pull(7));

        var enqueue = github.enqueue(NODE, H2);

        assertThat(enqueue.isSuccess()).isTrue();
        assertThat(world.state().getProperty("queued_oid")).isEqualTo(H2);
    }

    @Test
    void theOidItIsGiven_isTheOidQueued() {
        var world = create(tmp).set("draft", "false");

        assertThat(world.github().enqueue(NODE, H1).isSuccess()).isTrue();
        assertThat(world.state().getProperty("queued_oid")).isEqualTo(H1);
        assertThat(world.calls()).contains("oid=" + H1);
    }

    @Test
    void aDraft_isRefusedForTheQueue_untilItIsMarkedReady() {
        var world = create(tmp);
        var github = world.github();

        assertThat(github.enqueue(NODE, H1).isFailure()).isTrue();
        assertThat(github.ready(NODE).isSuccess()).isTrue();
        assertThat(github.enqueue(NODE, H1).isSuccess()).isTrue();
        assertThat(value(github.pull(7)).draft()).isFalse();
    }
}
