package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.pragmatica.temper.v2.agent.UploadFixture.ID;
import static org.assertj.core.api.Assertions.assertThat;

/// C-V233-R1 item 3: a `PUT` answered `409` because the poll has not yet stated the record's hash H is transient. The order that makes
/// it happen is PUT first, poll after: the first upload is answered `409`, the poll states H, the next upload is stored. The agent
/// neither raises `upload-refused` nor spends its attempts for that `409` (nothing it does before the next poll can change the answer),
/// and the buffer is kept for the retry the next poll cycle makes.
class UploadBeforeThePollTest {
    private static final byte[] SEALED = "{\"id\":\"t00000000001\"}".getBytes(StandardCharsets.UTF_8);

    @Test
    void aPutBeforeThePollIsAnswered409_isNotAlarmed_andIsStoredAfterThePoll(@TempDir Path dir) throws Exception {
        var fixture = UploadFixture.under(dir).sealedWith(SEALED).answers(409, 201);

        var before = fixture.uploader().upload(ID);

        assertThat(before.isFailure()).as("not stored yet").isTrue();
        assertThat(fixture.alarms).as("a transient 409 raises nothing").isEmpty();
        assertThat(fixture.puts).as("one PUT: no attempt is spent before the poll").hasSize(1);
        assertThat(fixture.sleeps).isEmpty();
        assertThat(fixture.buffer.uploaded(ID).unwrap()).isFalse();
        assertThat(fixture.has(ID, "record.json")).isTrue();

        var after = fixture.uploader().upload(ID);

        assertThat(after.isSuccess()).isTrue();
        assertThat(fixture.buffer.uploaded(ID).unwrap()).isTrue();
        assertThat(fixture.puts).hasSize(2);
    }
}
