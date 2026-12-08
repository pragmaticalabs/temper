package org.pragmatica.temper.v2.temperd.agents;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Accepted;

import static org.assertj.core.api.Assertions.assertThat;

/// C-QUEUE-CONVOY (v2), G-S4, the ruled invariant: a slot that frees is filled within 2 agent poll periods + 1 s, and the fill at 200 waiting
/// tickets is within 1 s of the fill at 1 (compared at the max and at the p90). The enforcer is O(1) work under any lock per acquisition and the oldest eligible ticket granted first.
/// The input is the one that breaks a poll that locks the whole queue: `CONTENDERS` other hosts poll at the same period throughout (each poll
/// of a convoyed controller waits for the others), while one scripted agent, in the production poll order (poll, read the answer, write the
/// accept, poll with `accepted[]`, read `running[]`), frees its one slot at a random phase of its period and is timed until its unit is
/// `running`. The period is [#PERIOD_MILLIS] (the cadence term of the bound is explicit; the production period is 5 s).
/// MARKED GUESS: the scripted agent stands for `PollLoop` (it does the same steps in the same order); an end-to-end run with the real agent settles it.
class SlotFillIndependentOfQueueLengthHttpTest extends AgentsTestBase {
    private static final long PERIOD_MILLIS = 200;
    private static final long ALLOWANCE_MILLIS = 1000;
    private static final int CONTENDERS = 8;
    private static final int WARMUP = 3;
    private static final int REPS = 15;
    private static final long WAIT_SECONDS = 30;

    @Test
    void slotFill_atTwoHundredWaiting_isWithinASecondOfSlotFillAtOne() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        IntStream.range(0, CONTENDERS).forEach(index -> insertHostQuietly(extraHost(index)));
        var running = new AtomicBoolean(true);
        var pool = Executors.newVirtualThreadPerTaskExecutor();

        try (var client = HttpClient.newHttpClient()) {
            IntStream.range(0, CONTENDERS).forEach(index -> pool.submit(() -> contend(client, extraHost(index), running)));
            var agent = new Agent(client, pool, running);

            var atOne = measure(agent, 1, 0);
            var atTwoHundred = measure(agent, 200, 1);
            var summary = "slot-fill millis at N=1: " + atOne + " ; at N=200: " + atTwoHundred;

            System.out.println("SLOTFILL " + summary);
            assertThat(max(atOne)).as("N=1, bound 2 periods + 1 s; " + summary).isLessThanOrEqualTo(2 * PERIOD_MILLIS + ALLOWANCE_MILLIS);
            assertThat(max(atTwoHundred)).as("N=200, bound 2 periods + 1 s; " + summary).isLessThanOrEqualTo(2 * PERIOD_MILLIS + ALLOWANCE_MILLIS);
            assertThat(max(atTwoHundred) - max(atOne)).as("N=200 within 1 s of N=1 (max); " + summary).isLessThanOrEqualTo(ALLOWANCE_MILLIS);
            assertThat(p90(atTwoHundred) - p90(atOne)).as("N=200 within 1 s of N=1 (p90); " + summary).isLessThanOrEqualTo(ALLOWANCE_MILLIS);
        } finally {
            running.set(false);
            pool.shutdown();
            pool.awaitTermination(30, TimeUnit.SECONDS);
        }
    }

    /// `REPS` timed fills (after `WARMUP` unrecorded ones) with `depth` tickets waiting at each release; each fill must start the oldest of them.
    private List<Long> measure(Agent agent, int depth, int batch) throws Exception {
        var fills = new ArrayList<Long>();

        for (var rep = 0; rep < WARMUP + REPS; rep++) {
            var first = (batch * 100 + rep) * 1000 + 1;
            sql("DELETE FROM tickets");
            insertWaitingFrom(first, depth);
            var fill = agent.fill(idOf(first));

            if (rep >= WARMUP) {
                fills.add(fill);
            }
        }
        return fills;
    }

    private void insertHostQuietly(String name) {
        try {
            insertHost(name, "ACTIVE", 1);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private void insertWaitingFrom(int first, int count) throws Exception {
        sql("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state, state_detail)"
            + " SELECT 'w' || lpad((" + first + " + g - 1)::text, 11, '0'), '" + Wire.MAPPER.writeAsString(spec()).unwrap() + "'::jsonb, 5,"
            + " now() - ((" + count + " - g + 1) * interval '1 second'), now() + interval '1 hour', 1, 'source-sha256', 0, 'WAITING', '{}'::jsonb"
            + " FROM generate_series(1, " + count + ") g");
    }

    private static String idOf(int index) {
        return String.format("w%011d", index);
    }

    private static long max(List<Long> values) {
        return Collections.max(values);
    }

    /// The statistic the comparison keeps is the tail, not the median: a lock that holds the queue (the old width) moved the median by 771 ms, inside the
    /// allowance, and the tail by 1.3 s (C-V277-R1).
    private static long p90(List<Long> values) {
        return values.stream().sorted().toList().get((int) Math.ceil(values.size() * 0.9) - 1);
    }

    /// A host that polls with no free slot at every period: it takes no offer, it only contends for the controller's locks.
    private void contend(HttpClient client, String host, AtomicBoolean running) {
        while (running.get()) {
            send(client, host, pollFree(1, 0, List.of()));
            sleep(PERIOD_MILLIS);
        }
    }

    private AnswerBody send(HttpClient client, String host, PollBody body) {
        try {
            var request = HttpRequest.newBuilder(URI.create(controller() + "/agent/v1/poll"))
                                     .header("X-API-Key", keyOf(host))
                                     .header("Content-Type", "application/json")
                                     .timeout(Duration.ofSeconds(WAIT_SECONDS))
                                     .POST(HttpRequest.BodyPublishers.ofString(Wire.MAPPER.writeAsString(body).unwrap()))
                                     .build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).as("poll of %s", host).isEqualTo(200);
            return answer(response);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        } catch (java.io.IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /// The scripted agent of `host-a`: one slot, polls every period in `PollLoop`'s order. `fill(id)` frees the slot at a random phase of the
    /// period and returns the milliseconds until the answer states the ticket `id` `running` (the unit starts in that apply).
    private final class Agent {
        private final HttpClient client;
        private volatile boolean slotFree;
        private volatile long startedAt;
        private volatile String expected = "";

        Agent(HttpClient client, ExecutorService pool, AtomicBoolean running) {
            this.client = client;
            pool.submit(() -> loop(running));
        }

        long fill(String oldest) {
            expected = oldest;
            startedAt = 0;
            sleep(ThreadLocalRandom.current().nextLong(PERIOD_MILLIS));
            var released = System.nanoTime();

            slotFree = true;
            var limit = released + Duration.ofSeconds(WAIT_SECONDS).toNanos();

            while (startedAt == 0 && System.nanoTime() < limit) {
                sleep(5);
            }
            assertThat(startedAt).as("the ticket %s never started", oldest).isNotZero();
            return (startedAt - released) / 1_000_000;
        }

        private void loop(AtomicBoolean running) {
            var accepts = new ArrayList<Accepted>();

            while (running.get()) {
                var free = slotFree;
                var answer = send(client, HOST_A, pollFree(1, free ? 1 : 0, List.copyOf(accepts)));
                var applied = System.nanoTime();

                accepts.clear();
                answer.offers().forEach(offer -> accepts.add(Accepted.accepted(offer.id(), offer.seq())));
                if (!accepts.isEmpty()) {
                    slotFree = false;
                }
                if (startedAt == 0 && answer.running().stream().anyMatch(id -> id.value().equals(expected))) {
                    startedAt = applied;
                }
                sleep(PERIOD_MILLIS);
            }
        }
    }
}
