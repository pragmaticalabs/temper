package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.ShapeKey;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Counts.PluginCount;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.assertj.core.api.Assertions.assertThat;

/// #538 (C-T538): a ticket that seals with an infrastructure cause is re-booked once, in the transaction of the seal; the classes the addendum names re-book,
/// `oom` (a kill that is not the run's own limit) too, `killed` never does, a re-book that seals infra again is final with the alarm, and a re-book with no host to go to waits and never makes one.
class RebookOnInfraSealHttpTest extends AgentsTestBase {
    private static final String ORIGINAL = "held00000000";

    private String sealedWith(String id, Exit exit, Option<Long> diskFreeEnd) {
        return sealedWith(id, exit, diskFreeEnd, Option.none());
    }

    private String sealedWith(String id, Exit exit, Option<Long> diskFreeEnd, Option<String> cause) {
        return sealedWith(id, exit, diskFreeEnd, cause, Counts.none());
    }

    private String withOneFailedTest(String id, Exit exit, Option<Long> diskFreeEnd) {
        return sealedWith(id, exit, diskFreeEnd, Option.none(), Counts.counts(PluginCount.pluginCount(3, 1), PluginCount.pluginCount(0, 0)));
    }

    private String sealedWith(String id, Exit exit, Option<Long> diskFreeEnd, Option<String> cause, Counts counts) {
        return sealedWith(id, exit, diskFreeEnd, cause, counts, WindowKills.NONE, WindowDeltas.quiet());
    }

    private String sealedWith(String id, Exit exit, Option<Long> diskFreeEnd, Option<String> cause, Counts counts, WindowKills window, WindowDeltas deltas) {
        return sealedWith(id, exit, diskFreeEnd, cause, counts, window, deltas, Summary.empty());
    }

    private String sealedWith(String id, Exit exit, Option<Long> diskFreeEnd, Option<String> cause, Counts counts, WindowKills window, WindowDeltas deltas, Summary summary) {
        var at = UtcInstant.fromWire("2026-12-03T10:00:00Z");
        var record = TicketRecord.ticketRecord(TicketId.fromWire(id), Option.none(), HOST_A, 1, "v1", at, Option.some(at), Option.some(at), Option.some(at),
                                               diskFreeEnd, exit, exit instanceof Exit.Exited exited ? Option.some(exited.rc()) : Option.none(), false, window,
                                               deltas, counts, ManifestResult.unspecified(), summary, Option.none(),
                                               Option.none(), Option.none(), cause, Option.none(), Option.none(), Option.none(), Option.none(),
                                               Option.none())
                                  .unwrap();
        var json = Wire.MAPPER.writeAsString(record).unwrap();
        var archive = archive();

        return json.substring(0, json.length() - 1) + ",\"archive\":{\"sha256\":\"" + sha256(archive) + "\",\"size\":" + archive.length + "}}";
    }

    private void upload(String id, String record) throws Exception {
        post(HOST_A, sealedPoll(1, id, hashOf(record)));
        assertThat(uploadRecord(keyOf(HOST_A), id, record).statusCode()).isEqualTo(201);
    }

    private void running(String id) throws Exception {
        insertTicket(id, "RUNNING", running(HOST_A, 1), 1);
    }

    private String rebooksOf(String id) throws Exception {
        return query("SELECT count(*) FROM tickets WHERE rebook_of = '" + id + "'");
    }

    private void shortHistory() throws Exception {
        var shape = ShapeKey.shapeKey(AgentsTestBase.spec()).text().replace("'", "''");

        sql("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state, state_detail, shape_key, run_seconds,"
            + " run_use, run_ended_at) VALUES ('past00000000', '{}'::jsonb, 5, now(), now(), 1, 'source', 0, 'PAST', '{}'::jsonb, '" + shape
            + "', 10, 1, now())");
    }

    private String smallMarkOfTheRebook() throws Exception {
        return query("SELECT coalesce(slot_small::text, 'none') FROM tickets WHERE rebook_of = '" + ORIGINAL + "'");
    }

    /// temper#624: a re-book computes its forecast as a submit does.
    @Test
    void aLostRun_isRebookedWithItsForecast() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);
        shortHistory();

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.none()));

        assertThat(smallMarkOfTheRebook()).isEqualTo("true");
    }

    /// temper#624: a job that was killed for memory is never small.
    @Test
    void aMemoryKill_isNeverRebookedAsSmall() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);
        shortHistory();

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Oom.oom(), Option.none()));

        assertThat(smallMarkOfTheRebook()).isEqualTo("false");
    }

    /// temper#624: a kill for the host's memory is a memory kill too.
    @Test
    void aHostMemoryKill_isNeverRebookedAsSmall() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);
        shortHistory();

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Lost.lost(LostReason.HOST_OOM), Option.none()));

        assertThat(smallMarkOfTheRebook()).isEqualTo("false");
    }

    /// temper#624: so is a JVM that ran out of heap below the asked memory.
    @Test
    void aHeapErrorBelowAsked_isNeverRebookedAsSmall() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);
        shortHistory();

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Exited.exited(1), Option.none(), Option.some("oom-jvm; java.lang.OutOfMemoryError")));

        assertThat(smallMarkOfTheRebook()).isEqualTo("false");
    }

    /// #553: the replacement of a job with a parent lane is still that lane's job.
    @Test
    void rebook_keepsTheParentLane() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);
        sql("UPDATE tickets SET lane = 'prove-x', parent = 'lane-x' WHERE id = '" + ORIGINAL + "'");

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.none()));

        assertThat(rebooksOf(ORIGINAL)).isEqualTo("1");
        assertThat(query("SELECT coalesce(parent, 'none') FROM tickets WHERE rebook_of = '" + ORIGINAL + "'")).isEqualTo("lane-x");
    }

    @Test
    void orphaned_rebooksOnce_linkedBothWays_withTheSameSpecAndLane() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);
        sql("UPDATE tickets SET lane = 'lane-x' WHERE id = '" + ORIGINAL + "'");

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.none()));

        assertThat(rebooksOf(ORIGINAL)).isEqualTo("1");
        var booked = query("SELECT rebooked_as FROM tickets WHERE id = '" + ORIGINAL + "'");
        assertThat(booked).isNotEmpty();
        assertThat(query("SELECT state || '/' || lane || '/' || rebook_avoid || '/' || rebook_hard FROM tickets WHERE id = '" + booked + "'"))
                .isEqualTo("WAITING/lane-x/" + HOST_A + "/false");
        assertThat(query("SELECT ((SELECT spec FROM tickets WHERE id = '" + booked + "') = (SELECT spec FROM tickets WHERE id = '" + ORIGINAL + "'))::text")).isEqualTo("true");
    }

    @Test
    void anUploadRepeated_stillMakesOneRebook() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);
        var record = sealedWith(ORIGINAL, Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.none());

        upload(ORIGINAL, record);
        uploadRecord(keyOf(HOST_A), ORIGINAL, record);
        var late = uploadLater(keyOf(HOST_A), ORIGINAL, envelope(record));
        late.join();

        assertThat(rebooksOf(ORIGINAL)).isEqualTo("1");
    }

    @Test
    void disk_withNoOtherHost_sealsFinal_alarmsRebookNoHost_makesNoSecondTicketAndNoHost() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Exited.exited(1), Option.some(0L)));

        assertThat(rebooksOf(ORIGINAL)).isEqualTo("0");
        assertThat(query("SELECT count(*) FROM tickets")).as("no second ticket").isEqualTo("1");
        assertThat(query("SELECT rebook_final::text FROM tickets WHERE id = '" + ORIGINAL + "'")).as("final: the seal stands").isEqualTo("true");
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).contains("rebook-no-host").contains(ORIGINAL).doesNotContain("budget-exceeds-fleet");
        assertThat(query("SELECT count(*) FROM hosts")).as("a re-book never creates a host").isEqualTo("1");
    }

    /// temper#565: the second ticket would wait for a host that cannot build it until its deadline.
    @Test
    void disk_whenTheOtherHostHasNoMirrorOfTheRepository_sealsFinal_andAlarms() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        sql("UPDATE hosts SET last_poll = now(), report = '{\"h\":100,\"free\":100,\"local_alarms\":[],\"revoked_held\":[],"
            + "\"mirrors\":[\"owner/unrelated\"]}'::jsonb WHERE name = '" + HOST_B + "'");
        running(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Exited.exited(1), Option.some(0L)));

        assertThat(rebooksOf(ORIGINAL)).isEqualTo("0");
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).contains("rebook-no-host").contains(ORIGINAL);
    }

    @Test
    void disk_withAnotherActiveHost_rebooksWithTheHostExcluded() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        running(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Exited.exited(1), Option.some(0L)));

        var booked = query("SELECT rebooked_as FROM tickets WHERE id = '" + ORIGINAL + "'");
        assertThat(query("SELECT rebook_hard || '/' || rebook_avoid FROM tickets WHERE id = '" + booked + "'")).isEqualTo("true/" + HOST_A);
    }

    private void assertStandsAlone(String verdict, String cause) throws Exception {
        assertThat(query("SELECT count(*) FROM tickets")).as("no second ticket").isEqualTo("1");
        assertThat(query("SELECT count(*) FROM tickets WHERE rebooked_as IS NOT NULL OR rebook_final")).as("neither replaced nor final").isEqualTo("0");
        assertThat(get(SUBMIT_KEY, "/api/v1/tickets").body()).contains("\"id\":\"" + ORIGINAL + "\"").contains("\"verdict\":\"" + verdict + "\"").contains("\"cause\":\"" + cause + "\"");
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).doesNotContain("rebook-");
    }

    /// #553: the disk was full and a test failed; the red stays the lane's one result.
    @Test
    void disk_withAFailedTest_andAnotherActiveHost_neverRebooks_andTheOriginalStaysListedAsFailed() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        running(ORIGINAL);

        upload(ORIGINAL, withOneFailedTest(ORIGINAL, Exit.Exited.exited(1), Option.some(0L)));

        assertStandsAlone("FAILED(tests)", "disk");
    }

    @Test
    void disk_withAFailedTest_andNoOtherHost_raisesNoRebookNoHostAlarm() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);

        upload(ORIGINAL, withOneFailedTest(ORIGINAL, Exit.Exited.exited(1), Option.some(0L)));

        assertStandsAlone("FAILED(tests)", "disk");
    }

    @Test
    void dockerRestart_withAFailedTest_neverRebooks_andTheOriginalStaysListed() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        running(ORIGINAL);

        upload(ORIGINAL, withOneFailedTest(ORIGINAL, Exit.Lost.lost(LostReason.DOCKER_RESTART), Option.none()));

        assertStandsAlone("LOST(docker-restart)", "docker-restart");
    }

    @Test
    void aRebookThatFailsATestOnAFullDisk_isNotFinal_andRaisesNoRebookAlarm() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);
        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.none()));
        var booked = query("SELECT rebooked_as FROM tickets WHERE id = '" + ORIGINAL + "'");
        sql("UPDATE tickets SET state = 'RUNNING', state_detail = '" + running(HOST_A, 1) + "'::jsonb, last_seq = 1 WHERE id = '" + booked + "'");

        upload(booked, withOneFailedTest(booked, Exit.Exited.exited(1), Option.some(0L)));

        assertThat(query("SELECT count(*) FROM tickets")).isEqualTo("2");
        assertThat(query("SELECT rebook_final::text FROM tickets WHERE id = '" + booked + "'")).isEqualTo("false");
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).doesNotContain("rebook-");
    }

    /// temper#576: the job was booked at 1 byte of the default 4 GiB it asked, so its own kill books it again once, at what it asked.
    @Test
    void anOwnMemoryKill_belowAsked_rebooksOnce_atTheAskedBudget() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Exited.exited(1), Option.none(), Option.some("oom-jvm; java.lang.OutOfMemoryError")));

        var booked = query("SELECT rebooked_as FROM tickets WHERE id = '" + ORIGINAL + "'");
        assertThat(query("SELECT budget::text FROM tickets WHERE id = '" + booked + "'")).isEqualTo(String.valueOf(4L << 30));
        assertThat(query("SELECT budget::text FROM tickets WHERE id = '" + ORIGINAL + "'")).isEqualTo("1");
    }

    /// temper#576: with a failed test beside the heap error, the lane's list shows the repeat alone, so `prove` never reads the replaced run's red.
    @Test
    void aFailedTestOutOfHeap_belowAsked_isListedAsItsRepeatAlone() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);
        var counts = Counts.counts(PluginCount.pluginCount(3, 1), PluginCount.pluginCount(0, 0));

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Exited.exited(1), Option.none(), Option.some("oom-jvm; java.lang.OutOfMemoryError"), counts));

        var booked = query("SELECT rebooked_as FROM tickets WHERE id = '" + ORIGINAL + "'");
        assertThat(booked).isNotEmpty();
        assertThat(get(SUBMIT_KEY, "/api/v1/tickets").body()).contains("\"id\":\"" + booked + "\"").contains("\"original\":\"" + ORIGINAL + "\"")
                                                             .doesNotContain("\"id\":\"" + ORIGINAL + "\"");
    }

    private void runningScript(String id) throws Exception {
        running(id);
        sql("UPDATE tickets SET spec = spec || '{\"kind\":\"script\",\"args\":[\"ops/check.sh\"],\"tests\":[],\"its\":[],\"mem_gi_b\":1,\"repeat\":1,\"run_deadline_seconds\":600}'::jsonb WHERE id = '" + id + "'");
    }

    /// #550: a script counts no testcases, so its exit is the result a later green must not stand for.
    @Test
    void disk_onAScriptThatExitedNonZero_neverRebooks_andTheOriginalStaysListedAsFailed() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        runningScript(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Exited.exited(1), Option.some(0L)));

        assertStandsAlone("FAILED(rc)", "disk");
    }

    @Test
    void disk_onAScriptThatNeverStarted_rebooks() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        sql("UPDATE hosts SET last_poll = now(), report = '{\"h\":100,\"free\":100,\"local_alarms\":[],\"revoked_held\":[],"
            + "\"kinds\":[\"script\"]}'::jsonb WHERE name = '" + HOST_B + "'");
        runningScript(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Exited.exited(4), Option.some(0L), Option.some("script-not-started")));

        assertThat(rebooksOf(ORIGINAL)).isEqualTo("1");
    }

    @Test
    void dockerRestart_rebooksOnce() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Lost.lost(LostReason.DOCKER_RESTART), Option.none()));

        assertThat(rebooksOf(ORIGINAL)).isEqualTo("1");
    }

    @Test
    void hostOom_rebooksOnce() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Lost.lost(LostReason.HOST_OOM), Option.none()));

        assertThat(rebooksOf(ORIGINAL)).isEqualTo("1");
    }

    /// O-1224, overbooking: `temper.slice` hit its limit and the kernel killed a process of this run (`oom_kill` 1 and `oom` 0 in its own cgroup): lost, never failed, and booked again although a test failed around the kill.
    @Test
    void aKillForTheNeighboursMemory_sealsLostQueueOom_andRebooksOnce_alsoWithAFailedTest() throws Exception {
        var deltas = WindowDeltas.windowDeltas(1, List.of(), 1, 0, 1, 0, 0, false, false);
        var counts = Counts.counts(PluginCount.pluginCount(3, 1), PluginCount.pluginCount(0, 0));
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Exited.exited(1), Option.none(), Option.none(), counts, WindowKills.QUEUE_OOM, deltas));

        assertThat(rebooksOf(ORIGINAL)).isEqualTo("1");
        assertThat(query("SELECT state_detail::text FROM tickets WHERE id = '" + ORIGINAL + "'")).contains("LOST(queue-oom)");
    }

    @Test
    void killed_neverRebooks_issue541() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Lost.lost(LostReason.SIGNAL), Option.none()));

        assertThat(rebooksOf(ORIGINAL)).isEqualTo("0");
    }

    @Test
    void aProductRed_neverRebooks() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Exited.exited(1), Option.some(1L << 40)));

        assertThat(rebooksOf(ORIGINAL)).isEqualTo("0");
    }

    @Test
    void aSecondInfraSeal_isFinal_noThirdTicket_andAlarmsNamingBoth() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);
        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.none()));
        var booked = query("SELECT rebooked_as FROM tickets WHERE id = '" + ORIGINAL + "'");
        sql("UPDATE tickets SET state = 'RUNNING', state_detail = '" + running(HOST_A, 1) + "'::jsonb, last_seq = 1 WHERE id = '" + booked + "'");

        upload(booked, sealedWith(booked, Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.none()));

        assertThat(query("SELECT count(*) FROM tickets")).isEqualTo("2");
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).contains("rebook-exhausted(" + ORIGINAL + "," + booked + ")");
    }

    @Test
    void aTicketTheControllerSealsAsAgentUnknown_isRebookedOnce() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);

        post(HOST_A, new PollBody(1, "v1", "terms", 100, 100, 0, 0, 0, Partitions.partitions(0, 0, 0), List.of(), List.of(), List.of(),
                                  List.of(TicketId.fromWire(ORIGINAL)), List.of(), List.of()));

        assertThat(query("SELECT state FROM tickets WHERE id = '" + ORIGINAL + "'")).startsWith("SEALED");
        assertThat(rebooksOf(ORIGINAL)).isEqualTo("1");
    }

    private void uploaded(String id, String record) throws Exception {
        post(HOST_A, sealedPoll(1, id, hashOf(record)));
    }

    @Test
    void aTrueConcurrentDoubleUpload_makesExactlyOneRebook() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);
        var record = sealedWith(ORIGINAL, Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.none());
        var start = new java.util.concurrent.CountDownLatch(1);
        uploaded(ORIGINAL, record);

        var first = java.util.concurrent.CompletableFuture.supplyAsync(() -> afterStart(start, record));
        var second = java.util.concurrent.CompletableFuture.supplyAsync(() -> afterStart(start, record));
        start.countDown();
        first.join();
        second.join();

        assertThat(rebooksOf(ORIGINAL)).isEqualTo("1");
        assertThat(query("SELECT count(*) FROM tickets WHERE rebooked_as IS NOT NULL")).isEqualTo("1");
    }

    private Object afterStart(java.util.concurrent.CountDownLatch start, String record) {
        try {
            start.await();
            return uploadRecord(keyOf(HOST_A), ORIGINAL, record);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void depsUnresolvedThroughAnUpload_neverRebooks() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Exited.exited(1), Option.some(1L << 40), Option.some("deps-unresolved; Could not resolve dependencies")));

        assertThat(rebooksOf(ORIGINAL)).isEqualTo("0");
    }

    @Test
    void depsTransferThroughAnUpload_rebooksExactlyOnce() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Exited.exited(1), Option.some(1L << 40), Option.some("deps-transfer; Could not transfer artifact")));

        assertThat(rebooksOf(ORIGINAL)).isEqualTo("1");
    }

    @Test
    void aLaneSeesOneResult_showFollowsTheRebookWithTheOriginalAttached_andListHidesTheReplacedOriginal() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);
        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.none()));
        var booked = query("SELECT rebooked_as FROM tickets WHERE id = '" + ORIGINAL + "'");

        var shown = get(SUBMIT_KEY, "/api/v1/tickets/" + ORIGINAL).body();
        var listed = get(SUBMIT_KEY, "/api/v1/tickets").body();

        assertThat(shown).contains("\"id\":\"" + booked + "\"").contains("\"original\":\"" + ORIGINAL + "\"").contains("\"rebooked_as\":\"" + booked + "\"");
        assertThat(listed).contains("\"id\":\"" + booked + "\"").doesNotContain("\"id\":\"" + ORIGINAL + "\"");
        assertThat(get(SUBMIT_KEY, "/api/v1/tickets/" + booked).body()).contains("\"original\":\"" + ORIGINAL + "\"");
    }

    private void runningWithACancel(String id) throws Exception {
        running(id);
        sql("UPDATE tickets SET state_detail = state_detail || '{\"cancel_requested\":true}'::jsonb WHERE id = '" + id + "'");
    }

    private void assertNotRebooked(String verdict) throws Exception {
        assertThat(query("SELECT count(*) FROM tickets")).as("no second ticket").isEqualTo("1");
        assertThat(query("SELECT count(*) FROM tickets WHERE rebooked_as IS NOT NULL OR rebook_final")).as("neither replaced nor final").isEqualTo("0");
        assertThat(get(SUBMIT_KEY, "/api/v1/tickets").body()).contains("\"verdict\":\"" + verdict + "\"");
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).doesNotContain("rebook-");
    }

    /// #563: the row holds the cancel before the agent hears of it; a unit lost in between is sealed by a record that names no cancel.
    @Test
    void aUnitLostBeforeTheAgentHeardOfTheCancel_sealsCancelled_andIsNotRebooked() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        runningWithACancel(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.none()));

        assertNotRebooked("CANCELLED");
    }

    @Test
    void aDockerRestartBeforeTheAgentHeardOfTheCancel_sealsCancelled_andIsNotRebooked() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        runningWithACancel(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Lost.lost(LostReason.DOCKER_RESTART), Option.none()));

        assertNotRebooked("CANCELLED");
    }

    /// #563: the run finished red on a full disk before the stop arrived; it keeps that verdict and is still not booked again.
    @Test
    void aRunThatFinishedRedBeforeTheStop_keepsItsVerdict_andIsNotRebooked() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        runningWithACancel(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Exited.exited(1), Option.some(0L)));

        assertNotRebooked("FAILED(rc)");
    }

    /// The killed run counts for nothing, but the lane still sees which tests failed in it, on the original's id and on the repeat's own.
    @Test
    void theRepeatOfAKilledRun_showsTheTestsThatFailedInIt() throws Exception {
        var deltas = WindowDeltas.windowDeltas(1, List.of(), 1, 0, 1, 0, 0, false, false);
        var counts = Counts.counts(PluginCount.pluginCount(3, 1), PluginCount.pluginCount(0, 0));
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Exited.exited(1), Option.none(), Option.none(), counts, WindowKills.QUEUE_OOM, deltas,
                                    Summary.summary(List.of("org.example.FirstTest#fails"), "")));

        var booked = query("SELECT rebooked_as FROM tickets WHERE id = '" + ORIGINAL + "'");
        assertThat(get(SUBMIT_KEY, "/api/v1/tickets/" + ORIGINAL).body()).contains("\"failed_before\":[\"org.example.FirstTest#fails\"]");
        assertThat(get(SUBMIT_KEY, "/api/v1/tickets/" + booked).body()).contains("\"failed_before\":[\"org.example.FirstTest#fails\"]");
    }

    /// The record names the first 50 failures; the number is of all.
    @Test
    void theRepeatOfAKilledRun_countsTheFailuresBeyondTheNames() throws Exception {
        var deltas = WindowDeltas.windowDeltas(1, List.of(), 1, 0, 1, 0, 0, false, false);
        var counts = Counts.counts(PluginCount.pluginCount(60, 53), PluginCount.pluginCount(0, 0));
        var failed = IntStream.range(0, 53).mapToObj(n -> "org.example.FirstTest#fails" + n).toList();
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);

        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Exited.exited(1), Option.none(), Option.none(), counts, WindowKills.QUEUE_OOM, deltas, Summary.summary(failed, "")));

        assertThat(get(SUBMIT_KEY, "/api/v1/tickets/" + ORIGINAL).body()).contains("FirstTest#fails49\"],\"failed_before_total\":53");
    }

    private void sealedAgo(String id, String interval) throws Exception {
        sql("UPDATE tickets SET state_detail = state_detail || jsonb_build_object('at', to_char(now() AT TIME ZONE 'UTC' - interval '" + interval
            + "', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"')) WHERE id = '" + id + "'");
    }

    /// Nothing can change a final seal, so its alarm ends by itself.
    @Test
    void theAlarmOfAFinalRepeat_endsADayAfterItsSeal() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);
        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.none()));
        var booked = query("SELECT rebooked_as FROM tickets WHERE id = '" + ORIGINAL + "'");
        sql("UPDATE tickets SET state = 'RUNNING', state_detail = '" + running(HOST_A, 1) + "'::jsonb, last_seq = 1 WHERE id = '" + booked + "'");
        upload(booked, sealedWith(booked, Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.none()));

        sealedAgo(booked, "23 hours");
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).contains("rebook-exhausted(" + ORIGINAL + "," + booked + ")");
        sealedAgo(booked, "25 hours");
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).doesNotContain("rebook-exhausted");
    }

    @Test
    void theAlarmOfAnOriginalWithNoOtherHost_endsADayAfterItsSeal() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        running(ORIGINAL);
        upload(ORIGINAL, sealedWith(ORIGINAL, Exit.Exited.exited(1), Option.some(0L)));

        sealedAgo(ORIGINAL, "23 hours");
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).contains("rebook-no-host");
        sealedAgo(ORIGINAL, "25 hours");
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).doesNotContain("rebook-no-host");
    }
}
