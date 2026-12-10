package org.pragmatica.temper.v2.cli.adapter;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.cli.adapter.FakeController.Reply;

import static org.assertj.core.api.Assertions.assertThat;

/// L2 (C-V214D): a ticket id of `.`, `..` or outside the ticket-id charset is refused before any request is made, with a named
/// reason and exit 30 (usage; MARKED GUESS: the CLI's table has no code for a bad argument but 30). `show ..` never produces
/// the path `/api/v1/tickets/..`.
class UnsafeTicketIdIsRefusedTest {
    @TempDir
    Path dir;

    private static final List<String> UNSAFE = List.of(".", "..", "a/b", "a b", "a?b", "a#b", "a%2Fb", "-lead", ".lead");

    private boolean refusedWithNoRequest(List<String> args) throws Exception {
        try (var controller = FakeController.serving("/", _ -> Reply.ok("{}"))) {
            var answer = Main.run(args, ControllerFiles.environment(dir.resolve("home"), controller.url(), "k")::get);

            return answer.code() == 30 && answer.err().contains("not a ticket id") && controller.requests().isEmpty();
        }
    }

    @Test
    void show_refusesEveryUnsafeId_beforeAnyRequest() throws Exception {
        for (var id : UNSAFE) {
            assertThat(refusedWithNoRequest(List.of("show", id))).as("show " + id).isTrue();
        }
    }

    @Test
    void cancel_refusesEveryUnsafeId_beforeAnyRequest() throws Exception {
        for (var id : UNSAFE) {
            assertThat(refusedWithNoRequest(List.of("cancel", id, "--lane", "l"))).as("cancel " + id).isTrue();
        }
    }

    @Test
    void wait_refusesEveryUnsafeId_beforeAnyRequest() throws Exception {
        for (var id : UNSAFE) {
            assertThat(refusedWithNoRequest(List.of("wait", "ticket:" + id, "--deadline", "1", "--result", dir.resolve("r.json").toString()))).as("wait " + id).isTrue();
        }
    }

    @Test
    void aSafeId_isStillServed() throws Exception {
        try (var controller = FakeController.serving("/", _ -> Reply.ok("{\"id\":\"t10000000000\"}"))) {
            var answer = Main.run(List.of("show", "t10000000000"), ControllerFiles.environment(dir.resolve("home"), controller.url(), "k")::get);

            assertThat(answer.code()).isZero();
            assertThat(controller.requests()).containsExactly("/api/v1/tickets/t10000000000|k");
        }
    }
}
