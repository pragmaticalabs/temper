package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.pragmatica.temper.v2.agent.adapter.RecordDigest;
import org.pragmatica.temper.v2.agent.adapter.SealedHashes;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.upload.RecordUploader;
import org.pragmatica.temper.v2.agent.upload.UploadError;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.pragmatica.temper.v2.agent.UploadFixture.ID;
import static org.assertj.core.api.Assertions.assertThat;


/// Package RP-A item 9, the agent's `PUT records/<id>` (design 1005, IB4): the record goes out as the file's own bytes; `201` and
/// `200` are the controller's storage; a refusal (`409` and every other one) keeps the buffer, raises `upload-refused` and is not
/// retried; only a failure to talk, `408`, `429` and `5xx` are retried.
class RecordUploaderTest {
    private static final byte[] SEALED = "{\"id\":\"t00000000001\",\"host\":\"cloudbb-9\",\"epoch\":7}".getBytes(StandardCharsets.UTF_8);

    private static final int STORED = 201;

    private static UploadFixture sealed(Path dir) throws Exception {
        return UploadFixture.under(dir).sealedWith(UploadFixture.untidyRecord(SEALED));
    }

    @Test
    void theBytesPutAreTheFilesBytesAndTheirHashIsTheSealedHash(@TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(STORED);

        fixture.uploader().upload(ID).unwrap();
        var sent = fixture.puts.getFirst().record();

        assertThat(sent).isEqualTo(fixture.onDisk(ID, "record.json")).isNotEqualTo(SEALED);
        assertThat(RecordDigest.sha256(sent).unwrap()).isEqualTo(SealedHashes.sealedHashes(fixture.files)
                                                                             .unwrap()
                                                                             .getFirst()
                                                                             .hash());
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
    @ValueSource(ints = {400, 401, 403, 404, 410, 413})
    void aRefusalKeepsTheBufferRaisesTheAlarmAndIsNeverRetried(int status, @TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(status);
        var before = fixture.onDisk(ID, "record.json");
        var refused = fixture.uploader().upload(ID);

        assertThat(FixtureCauses.of(refused)).isInstanceOf(UploadError.Refused.class);
        assertThat(fixture.puts).hasSize(1);
        assertThat(fixture.alarms).containsExactly(Alarm.UPLOAD_REFUSED);
        assertThat(fixture.buffer.uploaded(ID).unwrap()).isFalse();
        assertThat(fixture.onDisk(ID, "record.json")).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(ints = {408, 429, 500, 502, 503})
    void aHealingStatusIsOneAttemptPerCall_andTheNextCallStoresTheRecord(int status, @TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(status, STORED);
        var first = fixture.uploader().upload(ID);

        assertThat(FixtureCauses.of(first)).as("one bounded attempt, no retry inside the call").isInstanceOf(UploadError.Unreachable.class);
        assertThat(fixture.puts).hasSize(1);
        assertThat(fixture.buffer.uploaded(ID).unwrap()).isFalse();
        assertThat(fixture.uploader().upload(ID).isSuccess()).as("the next poll's call").isTrue();
        assertThat(fixture.puts).hasSize(2);
        assertThat(fixture.buffer.uploaded(ID).unwrap()).isTrue();
        assertThat(fixture.alarms).isEmpty();
    }

    /// C-V241-R1 ruling: an upload is ONE bounded attempt of at most 30 s, so a hung upload delays the next one on the upload worker by at most that bound.
    @Test
    void theTransportBoundOfOneAttemptIsAtMostThirtySeconds() {
        assertThat(org.pragmatica.temper.v2.agent.adapter.HttpRecordTransport.TIMEOUT).isLessThanOrEqualTo(java.time.Duration.ofSeconds(30));
    }

    @Test
    void everyCallPutsTheSameBytes(@TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(503, STORED);

        fixture.uploader().upload(ID);
        fixture.uploader().upload(ID).unwrap();
        assertThat(fixture.puts).hasSize(2).allSatisfy(put -> assertThat(put.record()).isEqualTo(fixture.onDisk(ID, "record.json")));
    }

    @Test
    void aStatusThatNeverHealsEndsUnreachableWithTheBufferKeptAndNoAlarm(@TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(503);
        var failed = fixture.uploader().upload(ID);

        assertThat(FixtureCauses.of(failed)).isInstanceOf(UploadError.Unreachable.class);
        assertThat(fixture.puts).as("one attempt").hasSize(1);
        assertThat(fixture.buffer.uploaded(ID).unwrap()).isFalse();
        assertThat(fixture.has(ID, "record.json")).isTrue();
        assertThat(fixture.alarms).isEmpty();
    }

    @Test
    void aFailureToTalkIsOneAttemptPerCall(@TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(UploadError.Unreachable.unreachable("t00000000001", "connection refused"), STORED);

        assertThat(fixture.uploader().upload(ID).isFailure()).isTrue();
        assertThat(fixture.puts).hasSize(1);
        assertThat(fixture.uploader().upload(ID).isSuccess()).isTrue();
        assertThat(fixture.puts).hasSize(2);
    }

    @Test
    void aTransportFailureThatIsNotAFailureToTalkIsNotRetriedAndAlarms(@TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(UploadError.TooLarge.tooLarge("t00000000001", "body", 17L << 20));
        var failed = fixture.uploader().upload(ID);

        assertThat(FixtureCauses.of(failed)).isInstanceOf(UploadError.TooLarge.class);
        assertThat(fixture.puts).hasSize(1);
        assertThat(fixture.alarms).containsExactly(Alarm.UPLOAD_REFUSED);
    }

    @Test
    void theArchiveTravelsWithTheRecordAsTheFilesOwnBytes(@TempDir Path dir) throws Exception {
        var fixture = sealed(dir).answers(STORED);

        fixture.uploader().upload(ID).unwrap();

        assertThat(fixture.puts.getFirst().archive()).isEqualTo(fixture.onDisk(ID, "archive.tar")).isEqualTo(UploadFixture.ARCHIVE);
    }

    @Test
    void aSealedTicketWithoutItsArchiveIsNotUploadedAndRaisesNothing(@TempDir Path dir) throws Exception {
        var fixture = UploadFixture.under(dir).answers(STORED).file(ID, "record.json", SEALED);

        var failed = fixture.uploader().upload(ID);

        assertThat(FixtureCauses.of(failed)).isInstanceOf(UploadError.NoArchive.class);
        assertThat(fixture.puts).isEmpty();
        assertThat(fixture.alarms).isEmpty();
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
}
