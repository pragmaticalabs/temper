package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.RecordDigest;
import org.pragmatica.temper.v2.agent.adapter.SealedHashes;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.upload.RecordUploader;
import org.pragmatica.temper.v2.agent.upload.UploadError;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.UploadFixture.ID;

/// Package RP-A item 9, the agent's `PUT records/<id>` (design 1005, IB4): the record goes out as the file's own bytes; `201` and
/// `200` are the controller's storage; a refusal (`409` and every other one) keeps the buffer, raises `upload-refused` and is not
/// retried; only a failure to talk, `408`, `429` and `5xx` are retried.
class RecordUploaderTest {
    private static final byte[] SEALED = "{\"id\":\"t1\",\"host\":\"cloudbb-9\",\"epoch\":7}".getBytes(StandardCharsets.UTF_8);
    private static final int STORED = 201;

    private static UploadFixture sealed(Path dir) throws Exception {
        return UploadFixture.under(dir).sealedWith(UploadFixture.untidyRecord(SEALED));
    }

    @Test
    void theBytesPutAreTheFilesBytesAndTheirHashIsTheSealedHash(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(STORED);

        fixture.uploader().upload(ID).unwrap();

        var sent = fixture.puts.getFirst().record();
        assertThat(sent).isEqualTo(fixture.onDisk(ID, "record.json")).isNotEqualTo(SEALED);
        assertThat(RecordDigest.sha256(sent).unwrap()).isEqualTo(SealedHashes.sealedHashes(fixture.files).unwrap().getFirst().hash());
    }

    @ParameterizedTest
    @ValueSource(ints = {201, 200})
    void aStoredAnswerMarksTheTicketUploaded(int status, @TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(status);

        var uploaded = fixture.uploader().upload(ID);

        assertThat(uploaded.isSuccess()).isTrue();
        assertThat(fixture.buffer.uploaded(ID).unwrap()).isTrue();
        assertThat(fixture.puts).hasSize(1);
        assertThat(fixture.alarms).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {409, 400, 401, 404, 410, 413})
    void aRefusalKeepsTheBufferRaisesTheAlarmAndIsNeverRetried(int status, @TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(status);
        var before = fixture.onDisk(ID, "record.json");

        var refused = fixture.uploader().upload(ID);

        assertThat(FixtureCauses.of(refused)).isInstanceOf(UploadError.Refused.class);
        assertThat(fixture.puts).hasSize(1);
        assertThat(fixture.alarms).containsExactly(Alarm.UPLOAD_REFUSED);
        assertThat(fixture.buffer.uploaded(ID).unwrap()).isFalse();
        assertThat(fixture.onDisk(ID, "record.json")).isEqualTo(before);
        assertThat(fixture.sleeps).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {408, 429, 500, 502, 503})
    void aHealingStatusIsRetriedUntilTheRecordIsStored(int status, @TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(status, status, STORED);

        var uploaded = fixture.uploader().upload(ID);

        assertThat(uploaded.isSuccess()).isTrue();
        assertThat(fixture.puts).hasSize(3);
        assertThat(fixture.sleeps).hasSize(2);
        assertThat(fixture.buffer.uploaded(ID).unwrap()).isTrue();
        assertThat(fixture.alarms).isEmpty();
    }

    @Test
    void everyRetryPutsTheSameBytes(@TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(503, 503, STORED);

        fixture.uploader().upload(ID).unwrap();

        assertThat(fixture.puts).allSatisfy(put -> assertThat(put.record()).isEqualTo(fixture.onDisk(ID, "record.json")));
    }

    @Test
    void aStatusThatNeverHealsEndsUnreachableWithTheBufferKeptAndNoAlarm(@TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(503);

        var failed = fixture.uploader().upload(ID);

        assertThat(FixtureCauses.of(failed)).isInstanceOf(UploadError.Unreachable.class);
        assertThat(fixture.puts).hasSize(RecordUploader.ATTEMPTS);
        assertThat(fixture.buffer.uploaded(ID).unwrap()).isFalse();
        assertThat(fixture.has(ID, "record.json")).isTrue();
        assertThat(fixture.alarms).isEmpty();
    }

    @Test
    void aFailureToTalkIsRetried(@TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(UploadError.Unreachable.unreachable("t1", "connection refused"), STORED);

        var uploaded = fixture.uploader().upload(ID);

        assertThat(uploaded.isSuccess()).isTrue();
        assertThat(fixture.puts).hasSize(2);
    }

    @Test
    void aTransportFailureThatIsNotAFailureToTalkIsNotRetriedAndAlarms(@TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(UploadError.TooLarge.tooLarge("t1", "body", 17L << 20));

        var failed = fixture.uploader().upload(ID);

        assertThat(FixtureCauses.of(failed)).isInstanceOf(UploadError.TooLarge.class);
        assertThat(fixture.puts).hasSize(1);
        assertThat(fixture.alarms).containsExactly(Alarm.UPLOAD_REFUSED);
    }

    @Test
    void theArchiveFilesTravelWithTheRecord(@TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(STORED);
        fixture.file("log-tail.txt", "the last lines\n").file("reports.xml", "<testsuite/>");

        fixture.uploader().upload(ID).unwrap();

        assertThat(fixture.puts.getFirst().archive().logTail()).isEqualTo("the last lines\n");
        assertThat(fixture.puts.getFirst().archive().reports()).isEqualTo("<testsuite/>");
    }

    @Test
    void anArchiveThatIsNotThereIsAnEmptyArchive(@TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(STORED);

        fixture.uploader().upload(ID).unwrap();

        assertThat(fixture.puts.getFirst().archive().logTail()).isEmpty();
        assertThat(fixture.puts.getFirst().archive().reports()).isEmpty();
    }

    @Test
    void aLogTailOverTwoMiBIsNeverSentAndAlarms(@TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(STORED);
        fixture.file("log-tail.txt", "x".repeat((2 << 20) + 1));

        var failed = fixture.uploader().upload(ID);

        assertThat(FixtureCauses.of(failed)).isInstanceOf(UploadError.TooLarge.class);
        assertThat(fixture.puts).isEmpty();
        assertThat(fixture.alarms).containsExactly(Alarm.UPLOAD_REFUSED);
    }

    @Test
    void aLogTailOfExactlyTwoMiBIsSent(@TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(STORED);
        fixture.file("log-tail.txt", "x".repeat(2 << 20));

        fixture.uploader().upload(ID).unwrap();

        assertThat(fixture.puts).hasSize(1);
    }

    @Test
    void aTicketWithoutARecordIsNotUploadedAndRaisesNothing(@TempDir Path dir) throws Exception {
        var fixture = UploadFixture.under(dir).answers(STORED);
        fixture.file("accept.json", "{}");

        var failed = fixture.uploader().upload(ID);

        assertThat(FixtureCauses.of(failed)).isInstanceOf(UploadError.NoRecord.class);
        assertThat(fixture.puts).isEmpty();
        assertThat(fixture.alarms).isEmpty();
    }

    @Test
    void aTransportThatNeverAnswersAStoredStatusLeavesNothingMarked(@TempDir Path dir) throws Exception {
        var fixture = sealed(dir);

        var failed = fixture.uploader(fixture.transport()).upload(ID);

        assertThat(failed.isSuccess()).isFalse();
        assertThat(fixture.buffer.uploaded(ID).unwrap()).isFalse();
        assertThat(Result.success(1).isSuccess()).isTrue();
    }
}
