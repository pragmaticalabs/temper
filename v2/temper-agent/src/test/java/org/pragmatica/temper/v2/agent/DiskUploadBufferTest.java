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

    @Test
    void cleaningListsTheTicketsWithTheMarkAndWithoutTheArchive_only(@TempDir Path dir) throws Exception {
        var half = dir.resolve("t00000000001");
        var waiting = dir.resolve("t00000000002");
        var fresh = dir.resolve("t00000000003");

        Files.createDirectories(half);
        Files.createDirectories(waiting);
        Files.createDirectories(fresh);
        Files.write(half.resolve("uploaded"), new byte[0]);
        Files.write(waiting.resolve("uploaded"), new byte[0]);
        Files.write(waiting.resolve("archive.tar"), new byte[1]);
        Files.write(fresh.resolve("record.json"), new byte[1]);

        assertThat(DiskUploadBuffer.diskUploadBuffer(dir).cleaning().unwrap()).containsExactly(ID);
    }

    @Test
    void cleaningOfATicketsDirectoryThatIsNotThereIsEmpty(@TempDir Path dir) {
        assertThat(DiskUploadBuffer.diskUploadBuffer(dir.resolve("absent")).cleaning().unwrap()).isEmpty();
    }
}
