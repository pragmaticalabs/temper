package org.pragmatica.temper.v2.temperd.tickets;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// VR8 under concurrency (design-v2-r13.md:1143: a dedup hits only an `INGESTED` `PASSED` record or a running ticket that is not
/// host-silent), real PostgreSQL, one burst of submits of one key. Against a `PASSED` target every submit answers `dedup-of` that
/// one id and the burst writes no row. With no target the key hits nothing (a `WAITING` ticket is not a target, as
/// `DedupIsLoudHttpTest` pins for two sequential submits), so every submit of the burst is a new ticket with its own id: no lock is
/// needed to keep that, and none is taken.
class ConcurrentSubmitsOfOneKeyHttpTest extends SubmitTestBase {
    private static final int BURST = 6;

    @Test
    void burst_againstAPassedTarget_allAnswerDedupOfTheOneTicketAndWriteNoRow() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        var first = idOf(submit(raw(4)));

        passed(first);

        var answers = burst();

        assertThat(answers).allSatisfy(answer -> assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200));
        assertThat(answers).allSatisfy(answer -> assertThat(isDedup(answer)).isTrue());
        assertThat(answers).allSatisfy(answer -> assertThat(idOf(answer)).isEqualTo(first));
        assertThat(tickets()).isEqualTo(1);
    }

    @Test
    void burst_withNoTarget_makesOneNewTicketPerSubmit() throws Exception {
        host("h1", "ACTIVE", 64, "now()");

        var answers = burst();

        assertThat(answers).allSatisfy(answer -> assertThat(isDedup(answer)).isFalse());
        assertThat(answers).extracting(SubmitTestBase::idOf).doesNotHaveDuplicates().hasSize(BURST);
        assertThat(tickets()).isEqualTo(BURST);
    }

    private List<HttpResponse<String>> burst() {
        var sent = IntStream.range(0, BURST).mapToObj(_ -> CompletableFuture.supplyAsync(this::submitUnchecked)).toList();

        return sent.stream().map(CompletableFuture::join).toList();
    }

    private HttpResponse<String> submitUnchecked() {
        try {
            return submit(raw(4));
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }
}
