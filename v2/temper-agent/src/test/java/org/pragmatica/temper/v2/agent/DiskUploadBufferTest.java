package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;

import org.pragmatica.temper.v2.agent.adapter.DiskUploadBuffer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.pragmatica.temper.v2.agent.UploadFixture.ID;
import static org.assertj.core.api.Assertions.assertThat;


/// The disk buffer of the record path: the `uploaded` mark is a file in the ticket directory, a removal is of one file and can be
/// repeated, and an absent ticket is `false` while a mark that cannot be read is a failure.
class DiskUploadBufferTest {
    @Test
    void aTicketWithoutTheMarkIsNotUploaded(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("t00000000001"));
        assertThat(DiskUploadBuffer.diskUploadBuffer(dir).uploaded(ID).unwrap()).isFalse();
    }

    @Test
    void aTicketThatIsNotThereIsNotUploaded(@TempDir Path dir) {
        assertThat(DiskUploadBuffer.diskUploadBuffer(dir).uploaded(ID).unwrap()).isFalse();
    }

    @Test
    void theMarkMakesTheTicketUploadedAndMarkingTwiceIsFine(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("t00000000001"));
        var buffer = DiskUploadBuffer.diskUploadBuffer(dir);

        buffer.markUploaded(ID).unwrap();
        buffer.markUploaded(ID).unwrap();
        assertThat(buffer.uploaded(ID).unwrap()).isTrue();
        assertThat(dir.resolve("t00000000001").resolve("uploaded")).isRegularFile();
    }

    @Test
    void markingATicketThatIsNotThereFailsAndCreatesNothing(@TempDir Path dir) {
        var marked = DiskUploadBuffer.diskUploadBuffer(dir).markUploaded(ID);

        assertThat(marked.isFailure()).isTrue();
        assertThat(dir.resolve("t00000000001")).doesNotExist();
    }

    @Test
    void aMarkThatCannotBeReadIsAFailureNotFalse(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("t00000000001").resolve("uploaded"));
        assertThat(DiskUploadBuffer.diskUploadBuffer(dir).uploaded(ID).isFailure()).isTrue();
    }

    @Test
    void removalDeletesTheNamedFileOnlyAndRepeats(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("t00000000001"));
        Files.writeString(dir.resolve("t00000000001").resolve("a.txt"),
                          "a");
        Files.writeString(dir.resolve("t00000000001").resolve("b.txt"),
                          "b");
        var buffer = DiskUploadBuffer.diskUploadBuffer(dir);

        buffer.remove(ID, "a.txt").unwrap();
        buffer.remove(ID, "a.txt").unwrap();
        assertThat(dir.resolve("t00000000001").resolve("a.txt")).doesNotExist();
        assertThat(dir.resolve("t00000000001").resolve("b.txt")).exists();
    }

    @Test
    void removalOfAFileOfATicketThatIsNotThereIsASuccess(@TempDir Path dir) {
        assertThat(DiskUploadBuffer.diskUploadBuffer(dir).remove(ID, "record.json").isSuccess()).isTrue();
    }
}
