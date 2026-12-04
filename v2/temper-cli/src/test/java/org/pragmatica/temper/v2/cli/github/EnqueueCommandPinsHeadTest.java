package org.pragmatica.temper.v2.cli.github;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.cli.gate.EnqueueCommand;
import org.pragmatica.temper.v2.protocol.accept.AcceptVerdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.github.GhWorld.*;
import static org.pragmatica.temper.v2.cli.github.Gates.PR;
import static org.pragmatica.temper.v2.cli.github.Gates.row;

/// `temper enqueue` (LEVEL A, S7 WP3): after a GO the enqueue is pinned to the sha asked, a push after the last read is refused by GitHub
/// and queues nothing, a draft is readied only after a GO (G5), and a NO writes nothing.
class EnqueueCommandPinsHeadTest {
    @TempDir
    Path tmp;

    private GhWorld green() {
        return create(tmp).runs(H1, "build completed success " + T0 + " " + T0, "test completed success " + T0 + " " + T0);
    }

    private static FixedAccepts accepted() {
        return FixedAccepts.holding(row(PR, H1, AcceptVerdict.ACCEPT));
    }

    @Test
    void control_noPush_queuesTheSha_exit0() {
        var world = green().set("draft", "false");

        var answer = EnqueueCommand.run(PR, H1, BASE, world.github(), accepted());

        assertThat(answer.code()).isEqualTo(0);
        assertThat(world.state().getProperty("queued_oid", "")).isEqualTo(H1);
    }

    @Test
    void aPushAfterTheGateReads_isRefused_nothingQueued_exitNotZero() {
        var world = green().set("draft", "false").set("move_head_after", "1").set("move_head_to", H2);

        var answer = EnqueueCommand.run(PR, H1, BASE, world.github(), accepted());

        assertThat(answer.code()).isNotEqualTo(0);
        assertThat(answer.out() + answer.err()).contains("enqueue refused");
        assertThat(world.state().getProperty("queued_oid", "")).isEmpty();
    }

    @Test
    void aDraftWithAGo_isReadied_thenQueued() {
        var world = green();

        var answer = EnqueueCommand.run(PR, H1, BASE, world.github(), accepted());

        assertThat(answer.code()).isEqualTo(0);
        assertThat(world.state().getProperty("draft")).isEqualTo("false");
        assertThat(world.state().getProperty("queued_oid", "")).isEqualTo(H1);
    }

    @Test
    void aDraftWithANo_staysADraft_nothingQueued() {
        var world = green();

        var answer = EnqueueCommand.run(PR, H1, BASE, world.github(), FixedAccepts.empty());

        assertThat(answer.code()).isEqualTo(40);
        assertThat(world.state().getProperty("draft")).isEqualTo("true");
        assertThat(world.state().getProperty("queued_oid", "")).isEmpty();
    }

    @Test
    void theHeadIsAlreadyMoved_theArgumentShaIsGated_noEnqueue() {
        var world = green().set("draft", "false").set("head", H2);

        var answer = EnqueueCommand.run(PR, H1, BASE, world.github(), accepted());

        assertThat(answer.code()).isEqualTo(40);
        assertThat(answer.out() + answer.err()).contains("head-moved");
        assertThat(world.state().getProperty("queued_oid", "")).isEmpty();
    }
}
